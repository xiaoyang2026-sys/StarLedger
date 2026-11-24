package com.autoledger.wechat.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.autoledger.wechat.data.AppPrefs
import com.autoledger.wechat.data.BackupManager
import com.autoledger.wechat.data.CategoryBudgetEntity
import com.autoledger.wechat.data.LedgerBookEntity
import com.autoledger.wechat.data.LedgerDatabase
import com.autoledger.wechat.data.MerchantRuleEntity
import com.autoledger.wechat.data.SubscriptionEntity
import com.autoledger.wechat.data.TransactionEntity
import com.autoledger.wechat.data.TransactionSource
import com.autoledger.wechat.data.TransactionType
import com.autoledger.wechat.service.WeChatNotificationListenerService
import com.autoledger.wechat.widget.LedgerWidgetProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

data class MonthKey(val year: Int, val month: Int) { // month: 1..12
    fun previous(): MonthKey = if (month == 1) MonthKey(year - 1, 12) else MonthKey(year, month - 1)
    fun next(): MonthKey = if (month == 12) MonthKey(year + 1, 1) else MonthKey(year, month + 1)
    fun label(): String = "${year}年${month}月"
    fun shortLabel(): String = "${month}月"

    fun minusMonths(n: Int): MonthKey {
        var cur = this
        repeat(n) { cur = cur.previous() }
        return cur
    }

    fun daysInMonth(): Int {
        val cal = Calendar.getInstance().apply {
            set(Calendar.YEAR, year)
            set(Calendar.MONTH, month - 1)
            set(Calendar.DAY_OF_MONTH, 1)
        }
        return cal.getActualMaximum(Calendar.DAY_OF_MONTH)
    }

    fun rangeMillis(): Pair<Long, Long> {
        val cal = Calendar.getInstance().apply {
            set(Calendar.YEAR, year)
            set(Calendar.MONTH, month - 1)
            set(Calendar.DAY_OF_MONTH, 1)
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val start = cal.timeInMillis
        cal.add(Calendar.MONTH, 1)
        val end = cal.timeInMillis
        return start to end
    }
}

data class CategoryStat(
    val category: String,
    val amount: Double,
    val ratio: Float,
    val count: Int,
    val subBudget: Double = 0.0
)

data class DailyExpensePoint(
    val dayOfMonth: Int,
    val amount: Double,
    val count: Int
)

data class MerchantRank(
    val merchant: String,
    val amount: Double,
    val count: Int
)

data class MonthTrendPoint(
    val month: MonthKey,
    val expense: Double,
    val income: Double
)

data class SubscriptionUiItem(
    val entity: SubscriptionEntity,
    val daysUntilDue: Int
)

data class MonthlyUiState(
    val activeLedger: LedgerBookEntity,
    val ledgers: List<LedgerBookEntity>,
    val month: MonthKey,
    val transactions: List<TransactionEntity>,
    val filteredTransactions: List<TransactionEntity>,
    val searchQuery: String,
    val totalExpense: Double, // net expense (EXPENSE - REFUND)
    val totalRefund: Double,
    val totalIncome: Double,
    val monthlyBudget: Double,
    val remainingBudget: Double,
    val remainingDaysInMonth: Int,
    val expenseStats: List<CategoryStat>,
    val dailyExpenses: List<DailyExpensePoint>,
    val topMerchants: List<MerchantRank>,
    val sixMonthTrend: List<MonthTrendPoint>,
    val categoryBudgets: Map<String, Double>
)

@OptIn(ExperimentalCoroutinesApi::class)
class LedgerViewModel(application: Application) : AndroidViewModel(application) {

    private val db = LedgerDatabase.getInstance(application)
    private val dao = db.transactionDao()
    private val bookDao = db.ledgerBookDao()
    private val ruleDao = db.merchantRuleDao()
    private val catBudgetDao = db.categoryBudgetDao()
    private val subDao = db.subscriptionDao()

    private val _selectedMonth = MutableStateFlow(currentMonthKey())
    val selectedMonth: StateFlow<MonthKey> = _selectedMonth.asStateFlow()

    private val _activeLedgerId = MutableStateFlow(AppPrefs.getActiveLedgerId(application))
    val activeLedgerId: StateFlow<Long> = _activeLedgerId.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _themeMode = MutableStateFlow(AppPrefs.getThemeMode(application))
    val themeMode: StateFlow<String> = _themeMode.asStateFlow()

    private val _biometricLockEnabled = MutableStateFlow(AppPrefs.isBiometricLockEnabled(application))
    val biometricLockEnabled: StateFlow<Boolean> = _biometricLockEnabled.asStateFlow()

    private val _expenseCategories = MutableStateFlow(AppPrefs.getAllExpenseCategories(application))
    val expenseCategories: StateFlow<List<String>> = _expenseCategories.asStateFlow()

    private val _incomeCategories = MutableStateFlow(AppPrefs.getAllIncomeCategories(application))
    val incomeCategories: StateFlow<List<String>> = _incomeCategories.asStateFlow()

    private val _editingTransaction = MutableStateFlow<TransactionEntity?>(null)
    val editingTransaction: StateFlow<TransactionEntity?> = _editingTransaction.asStateFlow()

    private val _isCreatingNew = MutableStateFlow(false)
    val isCreatingNew: StateFlow<Boolean> = _isCreatingNew.asStateFlow()

    val ledgers: StateFlow<List<LedgerBookEntity>> = bookDao.observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), listOf(LedgerBookEntity(1L, "默认账本")))

    val merchantRules: StateFlow<List<MerchantRuleEntity>> = ruleDao.observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val subscriptions: StateFlow<List<SubscriptionUiItem>> = subDao.observeAll()
        .combine(MutableStateFlow(Unit)) { list, _ ->
            list.map { sub ->
                SubscriptionUiItem(sub, computeDaysUntilBilling(sub.billingDay))
            }.sortedBy { if (it.entity.enabled) it.daysUntilDue else 999 }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val sixMonthTransactionsFlow = combine(_activeLedgerId, _selectedMonth) { ledgerId, month ->
        ledgerId to month
    }.flatMapLatest { (ledgerId, month) ->
        val startMonth = month.minusMonths(5)
        val start = startMonth.rangeMillis().first
        val end = month.rangeMillis().second
        dao.observeByLedgerAndRange(ledgerId, start, end)
    }

    private val activeCategoryBudgetsFlow = _activeLedgerId.flatMapLatest { ledgerId ->
        catBudgetDao.observeByLedger(ledgerId)
    }

    init {
        viewModelScope.launch(Dispatchers.IO) {
            if (bookDao.getById(1L) == null) {
                bookDao.insert(LedgerBookEntity(id = 1L, name = "默认账本", monthlyBudget = 0.0))
            }
            val legacyBudget = AppPrefs.consumeLegacyBudget(getApplication())
            if (legacyBudget != null) {
                bookDao.getById(1L)?.let { defaultBook ->
                    if (defaultBook.monthlyBudget <= 0.0) {
                        bookDao.update(defaultBook.copy(monthlyBudget = legacyBudget))
                    }
                }
            }
            LedgerWidgetProvider.requestUpdate(getApplication())
        }
    }

    val monthlyState: StateFlow<MonthlyUiState> = combine(
        _selectedMonth,
        _activeLedgerId,
        ledgers,
        sixMonthTransactionsFlow,
        activeCategoryBudgetsFlow,
        _searchQuery
    ) { arr ->
        val monthKey = arr[0] as MonthKey
        val activeId = arr[1] as Long
        @Suppress("UNCHECKED_CAST")
        val allLedgers = arr[2] as List<LedgerBookEntity>
        @Suppress("UNCHECKED_CAST")
        val sixMonthTxs = arr[3] as List<TransactionEntity>
        @Suppress("UNCHECKED_CAST")
        val catBudgetList = arr[4] as List<CategoryBudgetEntity>
        val query = arr[5] as String

        val activeLedger = allLedgers.firstOrNull { it.id == activeId }
            ?: allLedgers.firstOrNull()
            ?: LedgerBookEntity(1L, "默认账本")

        val (monthStart, monthEnd) = monthKey.rangeMillis()
        val list = sixMonthTxs.filter { it.timestamp in monthStart until monthEnd }
        val budgetMap = catBudgetList.associate { it.category to it.limitAmount }

        val grossExpense = list.filter { it.type == TransactionType.EXPENSE }.sumOf { it.amount }
        val totalRefund = list.filter { it.type == TransactionType.REFUND }.sumOf { it.amount }
        val totalExpense = (grossExpense - totalRefund).coerceAtLeast(0.0)
        val totalIncome = list.filter { it.type == TransactionType.INCOME }.sumOf { it.amount }

        // Per-category net expense (EXPENSE - REFUND)
        val catNetMap = linkedMapOf<String, Pair<Double, Int>>()
        for (tx in list) {
            when (tx.type) {
                TransactionType.EXPENSE -> {
                    val (sum, cnt) = catNetMap[tx.category] ?: (0.0 to 0)
                    catNetMap[tx.category] = (sum + tx.amount) to (cnt + 1)
                }
                TransactionType.REFUND -> {
                    val (sum, cnt) = catNetMap[tx.category] ?: (0.0 to 0)
                    catNetMap[tx.category] = (sum - tx.amount) to cnt
                }
            }
        }
        val stats = catNetMap.entries
            .map { (cat, pair) ->
                val net = pair.first.coerceAtLeast(0.0)
                CategoryStat(
                    category = cat,
                    amount = net,
                    ratio = if (totalExpense > 0) (net / totalExpense).toFloat() else 0f,
                    count = pair.second,
                    subBudget = budgetMap[cat] ?: 0.0
                )
            }
            .filter { it.amount > 0.0 || it.subBudget > 0.0 }
            .sortedByDescending { it.amount }

        // Top 10 merchants ("吞金兽"排行榜)
        val merchantMap = linkedMapOf<String, Pair<Double, Int>>()
        for (tx in list) {
            when (tx.type) {
                TransactionType.EXPENSE -> {
                    val (sum, cnt) = merchantMap[tx.merchant] ?: (0.0 to 0)
                    merchantMap[tx.merchant] = (sum + tx.amount) to (cnt + 1)
                }
                TransactionType.REFUND -> {
                    val (sum, cnt) = merchantMap[tx.merchant] ?: (0.0 to 0)
                    merchantMap[tx.merchant] = (sum - tx.amount) to cnt
                }
            }
        }
        val topMerchants = merchantMap.entries
            .map { (m, pair) -> MerchantRank(m, pair.first.coerceAtLeast(0.0), pair.second) }
            .filter { it.amount > 0.0 }
            .sortedByDescending { it.amount }
            .take(10)

        // Daily expenses
        val daysCount = monthKey.daysInMonth()
        val cal = Calendar.getInstance()
        val dayBuckets = Array(daysCount + 1) { 0.0 to 0 }
        for (tx in list) {
            cal.timeInMillis = tx.timestamp
            val day = cal.get(Calendar.DAY_OF_MONTH)
            if (day in 1..daysCount) {
                val (prevSum, prevCnt) = dayBuckets[day]
                when (tx.type) {
                    TransactionType.EXPENSE -> dayBuckets[day] = (prevSum + tx.amount) to (prevCnt + 1)
                    TransactionType.REFUND -> dayBuckets[day] = (prevSum - tx.amount).coerceAtLeast(0.0) to prevCnt
                }
            }
        }
        val dailyExpenses = (1..daysCount).map { day ->
            DailyExpensePoint(day, dayBuckets[day].first.coerceAtLeast(0.0), dayBuckets[day].second)
        }

        // 6-Month trend
        val sixMonthTrend = (5 downTo 0).map { offset ->
            val mk = monthKey.minusMonths(offset)
            val (s, e) = mk.rangeMillis()
            val mList = sixMonthTxs.filter { it.timestamp in s until e }
            val mExp = (mList.filter { it.type == TransactionType.EXPENSE }.sumOf { it.amount } -
                mList.filter { it.type == TransactionType.REFUND }.sumOf { it.amount }).coerceAtLeast(0.0)
            val mInc = mList.filter { it.type == TransactionType.INCOME }.sumOf { it.amount }
            MonthTrendPoint(mk, mExp, mInc)
        }

        val q = query.trim().lowercase()
        val filtered = if (q.isEmpty()) {
            list
        } else {
            list.filter { tx ->
                tx.merchant.lowercase().contains(q) ||
                    tx.category.lowercase().contains(q) ||
                    tx.note.lowercase().contains(q)
            }
        }

        val nowCal = Calendar.getInstance()
        val isCurrentMonth = nowCal.get(Calendar.YEAR) == monthKey.year &&
            (nowCal.get(Calendar.MONTH) + 1) == monthKey.month
        val remainingDays = if (isCurrentMonth) {
            (daysCount - nowCal.get(Calendar.DAY_OF_MONTH) + 1).coerceAtLeast(1)
        } else {
            daysCount
        }

        MonthlyUiState(
            activeLedger = activeLedger,
            ledgers = allLedgers,
            month = monthKey,
            transactions = list,
            filteredTransactions = filtered,
            searchQuery = query,
            totalExpense = totalExpense,
            totalRefund = totalRefund,
            totalIncome = totalIncome,
            monthlyBudget = activeLedger.monthlyBudget,
            remainingBudget = activeLedger.monthlyBudget - totalExpense,
            remainingDaysInMonth = remainingDays,
            expenseStats = stats,
            dailyExpenses = dailyExpenses,
            topMerchants = topMerchants,
            sixMonthTrend = sixMonthTrend,
            categoryBudgets = budgetMap
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = MonthlyUiState(
            activeLedger = LedgerBookEntity(1L, "默认账本"),
            ledgers = listOf(LedgerBookEntity(1L, "默认账本")),
            month = currentMonthKey(),
            transactions = emptyList(),
            filteredTransactions = emptyList(),
            searchQuery = "",
            totalExpense = 0.0,
            totalRefund = 0.0,
            totalIncome = 0.0,
            monthlyBudget = 0.0,
            remainingBudget = 0.0,
            remainingDaysInMonth = 1,
            expenseStats = emptyList(),
            dailyExpenses = emptyList(),
            topMerchants = emptyList(),
            sixMonthTrend = emptyList(),
            categoryBudgets = emptyMap()
        )
    )

    fun selectLedger(ledgerId: Long) {
        AppPrefs.setActiveLedgerId(getApplication(), ledgerId)
        _activeLedgerId.value = ledgerId
        LedgerWidgetProvider.requestUpdate(getApplication())
    }

    fun createLedger(name: String, budget: Double = 0.0) {
        val clean = name.trim()
        if (clean.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            val id = bookDao.insert(LedgerBookEntity(name = clean, monthlyBudget = budget.coerceAtLeast(0.0)))
            AppPrefs.setActiveLedgerId(getApplication(), id)
            _activeLedgerId.value = id
            LedgerWidgetProvider.requestUpdate(getApplication())
        }
    }

    fun deleteLedger(book: LedgerBookEntity) {
        if (book.id == 1L) return
        viewModelScope.launch(Dispatchers.IO) {
            dao.deleteByLedger(book.id)
            bookDao.delete(book)
            if (_activeLedgerId.value == book.id) {
                AppPrefs.setActiveLedgerId(getApplication(), 1L)
                _activeLedgerId.value = 1L
            }
            LedgerWidgetProvider.requestUpdate(getApplication())
        }
    }

    fun setMonthlyBudget(amount: Double) {
        val safe = amount.coerceAtLeast(0.0)
        viewModelScope.launch(Dispatchers.IO) {
            val active = bookDao.getById(_activeLedgerId.value) ?: return@launch
            bookDao.update(active.copy(monthlyBudget = safe))
            LedgerWidgetProvider.requestUpdate(getApplication())
        }
    }

    fun setCategoryBudget(category: String, limitAmount: Double) {
        viewModelScope.launch(Dispatchers.IO) {
            val ledgerId = _activeLedgerId.value
            if (limitAmount <= 0.0) {
                catBudgetDao.delete(ledgerId, category)
            } else {
                catBudgetDao.upsert(CategoryBudgetEntity(ledgerId, category, limitAmount))
            }
        }
    }

    fun addCustomCategory(name: String, isIncome: Boolean) {
        val clean = name.trim()
        if (clean.isEmpty()) return
        val ctx = getApplication<Application>()
        if (isIncome) {
            val updated = AppPrefs.getCustomIncomeCategories(ctx) + clean
            AppPrefs.setCustomIncomeCategories(ctx, updated)
            _incomeCategories.value = AppPrefs.getAllIncomeCategories(ctx)
        } else {
            val updated = AppPrefs.getCustomExpenseCategories(ctx) + clean
            AppPrefs.setCustomExpenseCategories(ctx, updated)
            _expenseCategories.value = AppPrefs.getAllExpenseCategories(ctx)
        }
    }

    fun removeCustomCategory(name: String, isIncome: Boolean) {
        val ctx = getApplication<Application>()
        if (isIncome) {
            val updated = AppPrefs.getCustomIncomeCategories(ctx).filterNot { it == name }
            AppPrefs.setCustomIncomeCategories(ctx, updated)
            _incomeCategories.value = AppPrefs.getAllIncomeCategories(ctx)
        } else {
            val updated = AppPrefs.getCustomExpenseCategories(ctx).filterNot { it == name }
            AppPrefs.setCustomExpenseCategories(ctx, updated)
            _expenseCategories.value = AppPrefs.getAllExpenseCategories(ctx)
        }
    }

    fun setThemeMode(mode: String) {
        AppPrefs.setThemeMode(getApplication(), mode)
        _themeMode.value = mode
    }

    fun setBiometricLockEnabled(enabled: Boolean) {
        AppPrefs.setBiometricLockEnabled(getApplication(), enabled)
        _biometricLockEnabled.value = enabled
    }

    fun deleteMerchantRule(rule: MerchantRuleEntity) {
        viewModelScope.launch(Dispatchers.IO) {
            ruleDao.delete(rule)
        }
    }

    fun saveSubscription(name: String, amount: Double, billingDay: Int, category: String) {
        val clean = name.trim()
        if (clean.isEmpty() || amount <= 0.0) return
        viewModelScope.launch(Dispatchers.IO) {
            subDao.insert(
                SubscriptionEntity(
                    name = clean,
                    amount = amount,
                    billingDay = billingDay.coerceIn(1, 31),
                    category = category,
                    enabled = true
                )
            )
        }
    }

    fun deleteSubscription(sub: SubscriptionEntity) {
        viewModelScope.launch(Dispatchers.IO) {
            subDao.delete(sub)
        }
    }

    fun recordSubscriptionNow(sub: SubscriptionEntity, onDone: (String) -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            dao.insert(
                TransactionEntity(
                    amount = sub.amount,
                    type = TransactionType.EXPENSE,
                    category = sub.category,
                    merchant = sub.name,
                    note = "周期订阅扣费",
                    source = TransactionSource.SUBSCRIPTION,
                    timestamp = System.currentTimeMillis(),
                    ledgerId = _activeLedgerId.value
                )
            )
            LedgerWidgetProvider.requestUpdate(getApplication())
            onDone("已将「${sub.name}」¥${String.format(Locale.CHINA, "%.2f", sub.amount)} 记入当前账本")
        }
    }

    fun updateSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun previousMonth() {
        _selectedMonth.value = _selectedMonth.value.previous()
    }

    fun nextMonth() {
        _selectedMonth.value = _selectedMonth.value.next()
    }

    fun openCreateSheet() {
        _editingTransaction.value = null
        _isCreatingNew.value = true
    }

    fun openEditSheet(transaction: TransactionEntity) {
        _isCreatingNew.value = false
        _editingTransaction.value = transaction
    }

    fun openEditById(id: Long) {
        if (id <= 0L) return
        viewModelScope.launch(Dispatchers.IO) {
            val found = dao.getById(id) ?: return@launch
            val cal = Calendar.getInstance().apply { timeInMillis = found.timestamp }
            _activeLedgerId.value = found.ledgerId
            _selectedMonth.value = MonthKey(cal.get(Calendar.YEAR), cal.get(Calendar.MONTH) + 1)
            _isCreatingNew.value = false
            _editingTransaction.value = found
        }
    }

    fun dismissSheet() {
        _isCreatingNew.value = false
        _editingTransaction.value = null
    }

    fun saveTransaction(
        existing: TransactionEntity?,
        amount: Double,
        type: String,
        category: String,
        merchant: String,
        note: String
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            val cleanMerchant = merchant.trim().ifBlank {
                when (type) {
                    TransactionType.INCOME -> "手动收入"
                    TransactionType.REFUND -> "退款冲抵"
                    else -> "手动支出"
                }
            }
            if (existing == null) {
                dao.insert(
                    TransactionEntity(
                        amount = amount,
                        type = type,
                        category = category,
                        merchant = cleanMerchant,
                        note = note.trim(),
                        source = TransactionSource.MANUAL,
                        timestamp = System.currentTimeMillis(),
                        ledgerId = _activeLedgerId.value
                    )
                )
            } else {
                dao.update(
                    existing.copy(
                        amount = amount,
                        type = type,
                        category = category,
                        merchant = cleanMerchant,
                        note = note.trim()
                    )
                )
            }

            // Smart Merchant Memory Learning: remember merchant -> category for non-generic merchants
            val genericNames = setOf("微信支付", "微信收款", "微信退款", "手动支出", "手动收入", "退款冲抵", "订单金额")
            if (cleanMerchant !in genericNames && cleanMerchant.length >= 2) {
                ruleDao.upsert(MerchantRuleEntity(merchant = cleanMerchant, category = category))
            }

            LedgerWidgetProvider.requestUpdate(getApplication())
        }
        dismissSheet()
    }

    fun deleteTransaction(transaction: TransactionEntity) {
        viewModelScope.launch(Dispatchers.IO) {
            dao.delete(transaction)
            LedgerWidgetProvider.requestUpdate(getApplication())
        }
        dismissSheet()
    }

    fun simulateWeChatPayment(onResult: (String) -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            val samples = listOf(
                "微信支付" to "微信支付凭证：向瑞幸咖啡付款15.90元",
                "微信支付" to "微信支付凭证：向美团外卖付款32.50元",
                "微信支付" to "微信支付凭证：向滴滴出行付款24.00元",
                "微信收款助手" to "收款到账66.60元"
            )
            val (title, text) = samples.random()
            val saved = WeChatNotificationListenerService.processWeChatNotification(
                getApplication(),
                title,
                text
            )
            if (saved != null) {
                onResult("模拟入账成功：${saved.category} ¥${String.format(Locale.CHINA, "%.2f", saved.amount)}")
            } else {
                onResult("15秒内重复通知已自动去重，请稍后再试")
            }
        }
    }

    suspend fun buildCsvContent(): String {
        val all = dao.getAllOnce()
        val books = bookDao.getAllOnce().associateBy { it.id }
        val df = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA)
        val sb = StringBuilder()
        sb.append('\uFEFF')
        sb.appendLine("账本,时间,类型,分类,商户,金额,来源,备注")
        for (tx in all) {
            val bookName = books[tx.ledgerId]?.name ?: "默认账本"
            val timeStr = df.format(Date(tx.timestamp))
            val typeStr = when (tx.type) {
                TransactionType.INCOME -> "收入"
                TransactionType.REFUND -> "退款冲抵"
                else -> "支出"
            }
            val srcStr = when (tx.source) {
                TransactionSource.WECHAT_AUTO -> "微信自动"
                TransactionSource.SUBSCRIPTION -> "周期订阅"
                else -> "手动记账"
            }
            val amountStr = String.format(Locale.CHINA, "%.2f", tx.amount)
            sb.appendLine(
                listOf(bookName, timeStr, typeStr, tx.category, tx.merchant, amountStr, srcStr, tx.note)
                    .joinToString(",") { escapeCsv(it) }
            )
        }
        return sb.toString()
    }

    suspend fun buildJsonBackup(): String = BackupManager.exportJson(getApplication())

    suspend fun restoreJsonBackup(json: String): Int {
        val count = BackupManager.importJson(getApplication(), json)
        val ctx = getApplication<Application>()
        _expenseCategories.value = AppPrefs.getAllExpenseCategories(ctx)
        _incomeCategories.value = AppPrefs.getAllIncomeCategories(ctx)
        LedgerWidgetProvider.requestUpdate(ctx)
        return count
    }

    private fun escapeCsv(value: String): String {
        val escaped = value.replace("\"", "\"\"")
        return "\"$escaped\""
    }

    private fun computeDaysUntilBilling(billingDay: Int): Int {
        val today = Calendar.getInstance()
        val curDay = today.get(Calendar.DAY_OF_MONTH)
        val maxDayThisMonth = today.getActualMaximum(Calendar.DAY_OF_MONTH)
        val targetThisMonth = billingDay.coerceAtMost(maxDayThisMonth)
        return if (targetThisMonth >= curDay) {
            targetThisMonth - curDay
        } else {
            val nextMonth = (today.clone() as Calendar).apply {
                add(Calendar.MONTH, 1)
                set(Calendar.DAY_OF_MONTH, billingDay.coerceAtMost(getActualMaximum(Calendar.DAY_OF_MONTH)))
            }
            val diffMillis = nextMonth.timeInMillis - today.timeInMillis
            ((diffMillis + 86_399_999L) / 86_400_000L).toInt().coerceAtLeast(1)
        }
    }

    private fun currentMonthKey(): MonthKey {
        val cal = Calendar.getInstance()
        return MonthKey(cal.get(Calendar.YEAR), cal.get(Calendar.MONTH) + 1)
    }
}
