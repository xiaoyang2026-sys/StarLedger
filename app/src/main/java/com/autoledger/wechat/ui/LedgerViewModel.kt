package com.autoledger.wechat.ui

import android.app.Application
import android.app.NotificationManager
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.room.withTransaction
import com.autoledger.wechat.data.*
import com.autoledger.wechat.parser.WeChatNotificationParser
import com.autoledger.wechat.service.WeChatPayAccessibilityService
import com.autoledger.wechat.service.IncomingPacketHints
import com.autoledger.wechat.service.LedgerNotificationHelper
import com.autoledger.wechat.widget.LedgerWidgetProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId
import java.util.UUID

data class EditorSession(val original: TransactionEntity?, val seed: TransactionEntity, val key: String = UUID.randomUUID().toString())
data class Feedback(val text: String, val undo: TransactionEntity? = null)
enum class LedgerFile { BACKUP, CSV, RESTORE, STATEMENT, PHOTO }
sealed interface Preview {
    data class Restore(val plan: RestorePlan) : Preview
    data class Bills(val preview: ImportPreview, val bookName: String) : Preview
}

private data class Selection(
    val id: Long,
    val month: YearMonth = YearMonth.now(),
    val today: LocalDate = LocalDate.now(),
    val zone: ZoneId = ZoneId.systemDefault()
)

@OptIn(ExperimentalCoroutinesApi::class)
class LedgerViewModel(private val app: Application) : AndroidViewModel(app) {
    private val db = LedgerDatabase.getInstance(app)
    private val dao = db.transactionDao()
    private val books = db.ledgerBookDao()
    private val writer = LedgerWriter(db)
    private val selection = MutableStateFlow(Selection(AppPrefs.getActiveLedgerId(app)))
    private val selectedId = selection.map { it.id }.distinctUntilChanged()
    private val messages = Channel<Feedback>(Channel.BUFFERED)
    val feedback = messages.receiveAsFlow()
    private val started = SharingStarted.WhileSubscribed(5000)

    var themeMode by mutableStateOf(AppPrefs.getThemeMode(app))
        private set
    var privacyLock by mutableStateOf(AppPrefs.isBiometricLockEnabled(app))
        private set
    var hidden by mutableStateOf(AppPrefs.hideAmounts(app))
        private set
    var automation by mutableStateOf(AppPrefs.automationEnabled(app))
        private set
    var packetReminder by mutableStateOf(AppPrefs.packetReminder(app))
        private set
    var sources by mutableStateOf(AppPrefs.sources(app))
        private set
    var editor by mutableStateOf<EditorSession?>(null)
        private set
    var saving by mutableStateOf(false)
        private set
    var fileBusy by mutableStateOf(false)
        private set
    var preview by mutableStateOf<Preview?>(null)
        private set

    val ledgers = books.observeAll().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val custom = db.categoryDao().observeAll().stateIn(viewModelScope, started, emptyList())
    val rules = selectedId.flatMapLatest { db.merchantRuleDao().observe(it) }
        .stateIn(viewModelScope, started, emptyList())
    val pending = selectedId.flatMapLatest { dao.pending(it) }
        .stateIn(viewModelScope, started, emptyList())
    val accounts = selectedId.flatMapLatest { id ->
        combine(db.accountDao().observe(id), db.accountDao().changes(id)) { saved, deltas ->
            Accounts.resolve(id, saved, deltas)
        }
    }.stateIn(viewModelScope, started, emptyList())

    val bills = selection.map { it.id to it.today }.distinctUntilChanged().flatMapLatest { (id, today) ->
        combine(db.subscriptionDao().observe(id), dao.observeBilled(id)) { rows, paid ->
            val periods = paid.toSet()
            rows.map { it.upcoming(today, periods) }
                .sortedWith(compareBy<UpcomingBill> { !it.subscription.enabled }.thenBy { it.daysAway })
        }
    }.stateIn(viewModelScope, started, emptyList())

    val report = selection.flatMapLatest { selected ->
        val id = selected.id
        val month = selected.month
        val start = month.startMillis(selected.zone)
        val end = month.plusMonths(1).startMillis(selected.zone)
        fun previous(n: Long) = month.minusMonths(n).startMillis(selected.zone)
        combine(
            ledgers.map { all -> all.find { it.id == id } }.filterNotNull().distinctUntilChanged(),
            dao.observeMonth(id, start, end),
            dao.observePast(id, previous(5), previous(4), previous(3), previous(2), previous(1), start),
            db.categoryBudgetDao().observeByLedger(id)
        ) { book, rows, past, limits ->
            MonthReport.build(book, month, selected.today, rows, past, limits, selected.zone)
        }
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, started, null)

    fun annual(bookId: Long, year: Int) = dao.annualReport(bookId, year).flowOn(Dispatchers.Default)

    private val filters = MutableStateFlow<SearchFilter?>(null)
    val search = filters.asStateFlow()
    val matches = combine(filters, selection) { filter, selected -> filter to selected }
        .flatMapLatest { (filter, selected) ->
            if (filter == null) return@flatMapLatest flowOf(null)
            val id = selected.id
            val zone = selected.zone
            val start = filter.start(zone)
            val end = filter.end(zone)
            val term = filter.term.trim()
            val amount = Money.parse(term) ?: -1L
            with(filter) {
                combine(
                    dao.search(id, start, end, type, source, category, merchant, account, review, term, amount, limit),
                    dao.searchTotals(id, start, end, type, source, category, merchant, account, review, term, amount)
                ) { rows, totals -> SearchResult(filter, rows.byDay(zone), totals) }
            }
        }.flowOn(Dispatchers.Default).stateIn(viewModelScope, started, null)

    init {
        runAction {
            val id = selection.value.id
            if (books.getById(id) == null && selection.value.id == id) selectBook(1L)
            val legacy = AppPrefs.legacyBudgetFen(app)
            if (legacy > 0) {
                db.withTransaction {
                    if (books.getById(1L)?.budgetFen == 0L) books.setBudget(1L, legacy)
                }
                AppPrefs.markBudgetMigrated(app)
            }
            widget()
        }
    }

    private fun widget() = LedgerWidgetProvider.requestUpdate(app)
    fun show(text: String) { messages.trySend(Feedback(text)) }

    private fun runAction(block: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                block()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                show("操作未完成，请重试")
            }
        }
    }

    fun refreshDate() {
        val today = LocalDate.now()
        selection.update {
            val month = if (it.month == YearMonth.from(it.today)) YearMonth.from(today) else it.month
            it.copy(today = today, month = month, zone = ZoneId.systemDefault())
        }
    }

    fun selectMonth(month: YearMonth) {
        if (month.year in 1970..9998) selection.update { it.copy(month = month) }
    }

    fun filter(value: SearchFilter?) { filters.value = value }

    fun selectBook(id: Long) {
        if (id != selection.value.id) {
            filters.value = null
            WeChatPayAccessibilityService.clearPending()
        }
        AppPrefs.setActiveLedgerId(app, id)
        selection.update { it.copy(id = id) }
        widget()
    }

    fun saveBook(book: LedgerBookEntity?, name: String, budget: Long) = runAction {
        val clean = name.trim()
        if (clean.isBlank() || budget !in 0..Money.MAX_FEN) return@runAction
        val target = db.withTransaction {
            if (books.getAllOnce().any { it.name == clean && it.id != book?.id }) return@withTransaction null
            if (book == null) books.insert(LedgerBookEntity(name = clean, budgetFen = budget)) else {
                books.rename(book.id, clean)
                books.setBudget(book.id, budget)
                book.id
            }
        }
        if (target == null) show("已有同名账本") else if (book == null) selectBook(target) else widget()
    }

    fun deleteBook(book: LedgerBookEntity) = runAction {
        if (book.id == 1L) return@runAction
        if (book.id == selection.value.id) selectBook(1)
        books.delete(book)
        show("已删除账本")
    }

    fun budget(book: Long, category: String?, amount: Long) = runAction {
        require(amount in 0..Money.MAX_FEN)
        if (category == null) {
            books.setBudget(book, amount)
            widget()
        } else if (amount == 0L) db.categoryBudgetDao().delete(book, category)
        else db.categoryBudgetDao().upsert(CategoryBudgetEntity(book, category, amount))
    }

    fun addCategory(direction: String, name: String) = runAction {
        if (name.isNotBlank()) db.categoryDao().insert(listOf(CustomCategory(direction, name.trim())))
    }

    fun removeCategory(category: CustomCategory) = runAction { db.categoryDao().delete(category) }
    fun forget(rule: MerchantRuleEntity) = runAction { db.merchantRuleDao().delete(rule) }
    fun saveAccount(account: AccountEntity, expectedChange: Long? = null) = runAction {
        if (!writer.saveAccount(account, expectedChange)) show("流水已有变动，请重新核对余额")
        else if (expectedChange != null) show("已校准期初余额，流水保持不变")
    }

    fun saveBill(bill: SubscriptionEntity) = runAction {
        require(bill.amountFen in 1..Money.MAX_FEN && bill.billingDay in 1..31 && bill.name.isNotBlank())
        if (bill.id == 0L) db.subscriptionDao().insert(bill) else db.subscriptionDao().update(bill)
    }

    fun deleteBill(bill: SubscriptionEntity) = runAction { db.subscriptionDao().delete(bill) }

    fun recordBill(bill: SubscriptionEntity) = runAction {
        val month = YearMonth.now()
        if (writer.recordBill(bill, month)) {
            widget()
            show("已记入 ${month.monthValue} 月账单")
        } else show("本期已记录或订阅已停用")
    }

    fun create(
        date: LocalDate? = null,
        template: TransactionEntity? = null,
        account: String = Accounts.CASH,
        transfer: Boolean = false,
        offset: Boolean = false
    ) {
        val selected = selection.value
        val day = date ?: selected.month.atDay(selected.today.dayOfMonth.coerceAtMost(selected.month.lengthOfMonth()))
        val stamp = day.atTime(LocalTime.now()).atZone(selected.zone).toInstant().toEpochMilli()
        val type = when {
            offset -> TransactionType.REFUND
            transfer -> TransactionType.TRANSFER
            else -> template?.type ?: TransactionType.EXPENSE
        }
        val seed = TransactionEntity(
            ledgerId = selected.id, amountFen = template?.amountFen ?: 0, type = type,
            category = template?.category ?: if (transfer) "账户互转" else WeChatNotificationParser.EXPENSE_CATEGORIES.first(),
            merchant = if (template?.merchant in WeChatNotificationParser.genericMerchants) "" else template?.merchant.orEmpty(),
            note = if (offset) "" else template?.note.orEmpty(), timestamp = stamp,
            accountId = template?.accountId ?: account,
            toAccountId = if (type == TransactionType.TRANSFER) {
                template?.toAccountId ?: if (account == Accounts.BANK) Accounts.WECHAT else Accounts.BANK
            } else null
        )
        editor = EditorSession(null, seed)
    }

    fun setIncomingReminder(enabled: Boolean) {
        packetReminder = enabled
        AppPrefs.setPacketReminder(app, enabled)
        if (!enabled) LedgerNotificationHelper.dismissPacketHint(app)
    }

    fun dismissIncoming() = IncomingPacketHints.clear(app)

    fun addReceivedPacket() {
        dismissIncoming()
        create(LocalDate.now(), TransactionEntity(
            type = TransactionType.INCOME, amountFen = 0, merchant = "微信红包", category = "转账红包", accountId = Accounts.WECHAT
        ))
    }

    fun addPacket() {
        WeChatPayAccessibilityService.dismissHint()
        create(LocalDate.now(), TransactionEntity(
            amountFen = 0, merchant = "微信红包", category = "转账红包", accountId = Accounts.WECHAT
        ))
    }

    fun edit(row: TransactionEntity) { editor = EditorSession(row, row) }

    fun openEditById(id: Long) = runAction {
        val row = dao.getById(id) ?: return@runAction show("这笔账单已移除")
        selectBook(row.ledgerId)
        selectMonth(YearMonth.from(row.timestamp.localDate()))
        edit(row)
    }

    fun dismissEditor() { if (!saving) editor = null }

    fun save(row: TransactionEntity, remember: Boolean, again: Boolean, companion: CompanionPosting? = null) {
        if (saving || editor?.seed?.uid != row.uid) return
        saving = true
        runAction {
            try {
                val saved = writer.save(row, remember, companion)
                if (saved.ledgerId == selection.value.id) selectMonth(YearMonth.from(saved.timestamp.localDate()))
                if (editor?.seed?.uid == row.uid) {
                    editor = null
                    if (again) create(saved.timestamp.localDate(), account = saved.accountId)
                }
                widget()
                app.getSystemService(NotificationManager::class.java).cancel(saved.id.toInt())
                if (!again) show(when {
                    companion is CompanionPosting.Advance -> "已分别记录个人支出和代垫款"
                    companion is CompanionPosting.Cost -> "已分别记录转账和费用"
                    row.id == 0L || row.pending -> "已记入账本"
                    else -> "账单已更新"
                })
            } finally {
                saving = false
            }
        }
    }

    fun delete(row: TransactionEntity) = runAction {
        val removed = writer.remove(row) ?: return@runAction
        if (editor?.original?.uid == row.uid) editor = null
        app.getSystemService(NotificationManager::class.java).cancel(row.id.toInt())
        widget()
        messages.send(Feedback(if (removed.pending) "已忽略此通知" else "已删除这笔账单", removed))
    }

    fun undo(row: TransactionEntity) = runAction {
        if (writer.undo(row)) widget() else show("原账本已删除或这笔记录已存在")
    }

    fun changeTheme(mode: String) {
        themeMode = mode
        AppPrefs.setThemeMode(app, mode)
    }

    fun setLock(enabled: Boolean) {
        privacyLock = enabled
        AppPrefs.setBiometricLockEnabled(app, enabled)
        if (enabled) app.getSystemService(NotificationManager::class.java).cancelAll()
        widget()
    }

    fun toggleHidden() {
        hidden = !hidden
        AppPrefs.setHideAmounts(app, hidden)
        if (hidden) app.getSystemService(NotificationManager::class.java).cancelAll()
        widget()
    }

    fun toggleAutomation(enabled: Boolean) {
        automation = enabled
        AppPrefs.setAutomationEnabled(app, enabled)
        if (!enabled) {
            WeChatPayAccessibilityService.clearPending()
            dismissIncoming()
        }
    }

    fun source(pkg: String, enabled: Boolean) {
        sources = if (enabled) sources + pkg else sources - pkg
        AppPrefs.setSources(app, sources)
        if (!enabled && pkg == "com.tencent.mm") dismissIncoming()
        if (!enabled) WeChatPayAccessibilityService.clearPending()
    }

    fun previewExample() {
        val tx = WeChatNotificationParser.parse("微信支付", "向瑞幸咖啡付款15.90元") ?: return
        val sample = TransactionEntity(
            ledgerId = selection.value.id, merchant = tx.merchant, amountFen = tx.amountFen,
            category = tx.category, accountId = Accounts.WECHAT, note = "模拟微信通知"
        )
        create(LocalDate.now(), sample)
    }

    private fun fileAction(block: suspend () -> Unit) {
        if (fileBusy) return
        fileBusy = true
        runAction {
            try {
                block()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (problem: StatementFormatException) {
                show(problem.message ?: "请检查账单格式")
            } catch (_: Exception) {
                show("文件处理失败，请检查格式、内容和存储权限")
            } finally {
                fileBusy = false
            }
        }
    }

    fun handleFile(uri: Uri, kind: LedgerFile, target: LedgerBookEntity) = fileAction {
        val result = withContext(Dispatchers.IO) {
            val resolver = app.contentResolver
            when (kind) {
                LedgerFile.CSV, LedgerFile.BACKUP -> {
                    requireNotNull(resolver.openOutputStream(uri, "wt")).bufferedWriter(Charsets.UTF_8).use { writer ->
                        if (kind == LedgerFile.CSV) BackupManager.exportCsv(db, writer)
                        else writer.write(BackupManager.exportJson(db))
                    }
                    null
                }
                LedgerFile.RESTORE -> {
                    val bytes = requireNotNull(resolver.openInputStream(uri)).use { it.readLedgerFile(48 * 1024 * 1024) }
                    val archive = BackupCodec.decode(bytes.toString(Charsets.UTF_8))
                    Preview.Restore(BackupManager.preview(db, archive))
                }
                LedgerFile.PHOTO -> {
                    val bytes = requireNotNull(resolver.openInputStream(uri)).use { it.readLedgerFile() }
                    val photo = ReceiptPhoto.read(bytes)
                    Preview.Bills(StatementImport.preview(db, photo.statement(target.id)), target.name)
                }
                LedgerFile.STATEMENT -> {
                    val bytes = requireNotNull(resolver.openInputStream(uri)).use { it.readLedgerFile() }
                    val file = StatementImport.parse(StatementFile.read(bytes), target.id)
                    Preview.Bills(StatementImport.preview(db, file), target.name)
                }
            }
        }
        if (result == null) show(if (kind == LedgerFile.CSV) "已导出全部账单" else "已保存全部账本备份")
        else preview = result
    }

    fun photoDay(date: LocalDate, time: LocalTime? = null) {
        val previous = preview as? Preview.Bills ?: return
        val file = previous.preview.file
        val current = file.photo ?: return
        val photo = current.copy(day = date, fallbackTime = time ?: current.fallbackTime)
        fileAction {
            val result = withContext(Dispatchers.IO) { StatementImport.preview(db, photo.statement(file.ledgerId)) }
            preview = Preview.Bills(result, previous.bookName)
        }
    }

    fun cancelPreview() { if (!fileBusy) preview = null }

    fun confirmImport(excluded: Set<String>, approved: Set<String>) {
        val data = preview ?: return
        fileAction {
            val count = withContext(Dispatchers.IO) {
                when (data) {
                    is Preview.Restore -> ImportCounts(BackupManager.restore(db, data.plan.archive).newRows.size, 0)
                    is Preview.Bills -> StatementImport.applySelection(db, data.preview, excluded, approved)
                }
            }
            if (data is Preview.Bills && data.preview.file.photo?.slips?.any { it.incoming } == true && count.added > 0) {
                dismissIncoming()
            }
            preview = null
            widget()
            show(if (count.repaired == 0) "导入完成，新增 ${count.added} 笔"
                else "已补全 ${count.repaired} 笔商户，新增 ${count.added} 笔")
        }
    }
}
