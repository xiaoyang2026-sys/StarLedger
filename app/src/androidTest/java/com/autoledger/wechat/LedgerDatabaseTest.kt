package com.autoledger.wechat

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.autoledger.wechat.data.*
import com.autoledger.wechat.parser.WeChatReceipts
import java.time.LocalTime
import com.autoledger.wechat.ui.startMillis
import com.autoledger.wechat.ui.annualReport
import java.time.ZoneId
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.time.LocalDate
import java.time.YearMonth
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(AndroidJUnit4::class)
class LedgerDatabaseTest {
    private lateinit var db: LedgerDatabase
    private lateinit var writer: LedgerWriter
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private val today = LocalDate.now()

    @Before
    fun setup() {
        db = Room.inMemoryDatabaseBuilder(context, LedgerDatabase::class.java).build()
        writer = LedgerWriter(db)
        runBlocking { db.ledgerBookDao().insert(LedgerBookEntity(1, "默认账本")) }
    }

    private fun twoCards() = WeChatReceipts.parse(listOf(
        "12:16", "清风大学食堂", "使用零钱通支付", "¥12.50", "账单详情",
        "12:28", "清风大学食堂", "使用零钱通支付", "¥6.50", "账单详情", "我的账单", "支付服务", "优惠"
    ))

    private suspend fun twoNotices(): List<TransactionEntity> {
        val dao = db.transactionDao()
        val rows = twoCards().map { slip ->
            val row = slip.asRow(1, today, ZoneId.systemDefault())
            row.copy(timestamp = row.timestamp + 41_000L, source = TransactionSource.WECHAT_AUTO,
                category = "其他", accountId = Accounts.WECHAT, merchant = "微信支付",
                noticeId = "test-" + row.uid, screenMatched = false, note = "保留备注")
        }
        dao.insertAll(rows)
        return rows
    }

    @Test fun delayedCardsRepairBothOriginalRowsAndNeverChangeTotals() = runBlocking {
        val zone = ZoneId.systemDefault()
        val at = today.atTime(LocalTime.of(16, 44)).atZone(zone).toInstant().toEpochMilli()
        val dao = db.transactionDao()
        val old = twoNotices()
        val before = dao.totals(1, 0, Long.MAX_VALUE)
        val result = WeChatReconciliation.applyVisible(db, 1, twoCards(), at, zone)
        assertEquals(2, result.repaired)
        assertEquals(0, result.waiting)
        assertEquals(0, WeChatReconciliation.applyVisible(db, 1, twoCards(), at, zone).repaired)
        assertEquals(before, dao.totals(1, 0, Long.MAX_VALUE))
        val actual = dao.getAllOnce().sortedBy { it.timestamp }
        assertEquals(old.map { it.uid }, actual.map { it.uid })
        assertEquals(old.map { it.timestamp }, actual.map { it.timestamp })
        assertTrue(actual.all { it.merchant == "清风大学食堂" && it.category == "餐饮美食" &&
            it.note == "保留备注" && it.accountId == Accounts.LINGQIANTONG })
        assertEquals(-1900L, db.accountDao().netChange(1, Accounts.LINGQIANTONG))
        assertEquals(0L, db.accountDao().netChange(1, Accounts.WECHAT))
    }

    @Test fun screenshotSelectionCannotClobberManualCorrectionsOrInsertDuplicates() = runBlocking {
        val dao = db.transactionDao()
        twoNotices()
        val file = ReceiptPhoto(twoCards(), today).statement(1)
        val first = StatementImport.preview(db, file)
        assertEquals(2, first.repairs.size)
        assertEquals(0, first.ready.size)
        assertEquals(0, StatementImport.applySelection(db, first, file.rows.map { it.uid }.toSet()).repaired)
        val original = first.repairs[0].old
        writer.save(original.copy(merchant = "保留手工店名"), false)
        val applied = StatementImport.applySelection(db, first)
        assertEquals(1, applied.repaired)
        assertEquals(0, applied.added)
        assertEquals("保留手工店名", dao.getById(original.id)?.merchant)
        assertEquals(ImportCounts(0, 0), StatementImport.applySelection(db, first))
        assertEquals(2, dao.getAllOnce().size)
        assertEquals(1900L, dao.totals(1, 0, Long.MAX_VALUE).net)
    }

    @Test fun twoEqualPaymentsDoNotGetTheWrongName() = runBlocking {
        val dao = db.transactionDao()
        val first = twoNotices().first()
        dao.insert(first.copy(uid = "another", timestamp = first.timestamp + 1, noticeId = "second"))
        val receipt = ReceiptPhoto(twoCards().take(1), today)
        val dayEnd = today.plusDays(1).startMillis(ZoneId.systemDefault()) - 1
        assertEquals(0, WeChatReconciliation.applyVisible(db, 1, receipt.slips, dayEnd, ZoneId.systemDefault()).repaired)
        val preview = StatementImport.preview(db, receipt.statement(1))
        assertTrue(preview.repairs.isEmpty())
        assertEquals(1, preview.possible.size)
        assertEquals(0, StatementImport.save(db, preview))
        assertEquals(3, dao.getAllOnce().size)
    }

    @Test fun packetFromAnOldBillGoesToReviewOnlyOnce() = runBlocking {
        val dao = db.transactionDao()
        val zone = ZoneId.systemDefault()
        val date = today.minusDays(1)
        val detail = WeChatReceipts.parse(listOf("账单详情", "微信红包-发给好友", "-8.88", "当前状态",
            "已支付", "支付时间", "$date 09:50:05", "交易单号", "WX1234567890123"))
        assertEquals(1, detail.size)
        assertEquals(1, WeChatReconciliation.applyVisible(db, 1, detail, System.currentTimeMillis(), zone).waiting)
        assertEquals(0, WeChatReconciliation.applyVisible(db, 1, detail, System.currentTimeMillis(), zone).waiting)
        assertEquals(0L, dao.totals(1, 0, Long.MAX_VALUE).net)
        val waiting = dao.pending(1).first().single()
        writer.save(waiting, false)
        assertEquals(888L, dao.totals(1, 0, Long.MAX_VALUE).net)
        assertEquals(0, WeChatReconciliation.applyVisible(db, 1, detail, System.currentTimeMillis(), zone).waiting)
        assertEquals(1, dao.getAllOnce().size)
    }

    @Test fun bundledChineseModelReadsTwoSyntheticDarkPaymentCardsWithoutNetwork() {
        val bitmap = android.graphics.Bitmap.createBitmap(920, 1480, android.graphics.Bitmap.Config.ARGB_8888)
        try {
            val canvas = android.graphics.Canvas(bitmap)
            canvas.drawColor(0xff121212.toInt())
            val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
            fun line(value: String, x: Float, y: Float, size: Float) {
                paint.textSize = size
                paint.color = 0xffeeeeee.toInt()
                canvas.drawText(value, x, y, paint)
            }
            for (index in 0..1) {
                val top = index * 720f
                line(if (index == 0) "12:16" else "12:28", 400f, top + 75, 35f)
                line("清风大学食堂", 140f, top + 200, 45f)
                line("使用零钱通支付", 278f, top + 350, 38f)
                line(if (index == 0) "¥12.50" else "¥6.50", 357f, top + 495, 76f)
                line("账单详情", 365f, top + 620, 35f)
            }
            val result = ReceiptPhoto.recognize(bitmap)
            assertEquals(listOf(1250L, 650L), result.slips.map { it.amountFen })
            assertTrue(result.slips.all { it.merchant == "清风大学食堂" && it.account == Accounts.LINGQIANTONG })
        } finally { bitmap.recycle() }
    }

    @After
    fun close() { db.close() }

    @Test
    fun balanceIgnoresPendingAndTransferCountsBothSides() = runBlocking {
        val dao = db.transactionDao()
        val transfer = TransactionEntity(amountFen = 3500, accountId = Accounts.BANK,
            type = TransactionType.TRANSFER, toAccountId = Accounts.CREDIT)
        val income = TransactionEntity(amountFen = 10000, type = TransactionType.INCOME, accountId = Accounts.BANK)
        val expense = TransactionEntity(amountFen = 1245, accountId = Accounts.CREDIT)
        val pending = TransactionEntity(amountFen = 99999, pending = true, accountId = Accounts.BANK)
        dao.insertAll(listOf(transfer, income, expense, pending))
        val amount = dao.totals(1, 0, Long.MAX_VALUE)
        assertEquals(3, amount.count)
        assertEquals(8755, amount.balance)
        assertEquals(3500, amount.moved)
        val deltas = db.accountDao().changes(1).first().associate { it.account to it.delta }
        assertEquals(6500L, deltas[Accounts.BANK])
        assertEquals(2255L, deltas[Accounts.CREDIT])
        assertEquals(1, dao.pending(1).first().size)
        val rows = dao.search(1, 0, Long.MAX_VALUE, "", "", "", "", Accounts.CREDIT, false, "", -1, 10).first()
        assertEquals(2, rows.size)
    }

    @Test
    fun twoConcurrentChargesCreateOneSubscriptionRecordAndDeleteIsUndoable() = runBlocking {
        val definition = SubscriptionEntity(ledgerId = 1, name = "通勤卡", amountFen = 989, billingDay = 31)
        val sub = definition.copy(id = db.subscriptionDao().insert(definition))
        val attempts = List(4) { async { writer.recordBill(sub, YearMonth.from(today)) } }.awaitAll()
        assertEquals(1, attempts.count { it })
        val row = db.transactionDao().getAllOnce().single()
        assertNotNull(writer.remove(row))
        assertTrue(writer.undo(row))
        assertFalse(writer.undo(row))
        assertEquals(1, db.transactionDao().getAllOnce().size)
    }

    @Test
    fun repeatedBackupImportPreservesNewerLocalEditsAndSettings() = runBlocking {
        val importBook = LedgerBookEntity(1, "旅行", 600000)
        val account = AccountEntity(1, "fund", "旅行卡", Accounts.BANK, 10000)
        val row = TransactionEntity(id = 1, amountFen = 1200, accountId = "fund")
        val file = Archive(listOf(importBook), listOf(row), accounts = listOf(account))
        val source = BackupCodec.decode(BackupCodec.encode(file))
        assertEquals(1, BackupManager.restore(db, source).newRows.size)
        val current = db.transactionDao().getAllOnce().single()
        writer.save(current.copy(note = "本地备注"), false)
        assertEquals(0, BackupManager.restore(db, source).newRows.size)
        assertEquals("本地备注", db.transactionDao().getAllOnce().single().note)
        assertEquals("旅行", db.ledgerBookDao().getById(1)?.name)
        assertEquals(account, db.accountDao().getAllOnce().single())
        val conflicting = Archive(listOf(LedgerBookEntity(1, "旅行")), listOf(TransactionEntity(id = 1, amountFen = 40)))
        BackupManager.restore(db, conflicting)
        assertEquals(2, db.ledgerBookDao().getAllOnce().size)
        assertEquals(2, db.transactionDao().getAllOnce().map { it.ledgerId }.distinct().size)
    }

    @Test
    fun rejectedImportRollsBackPreviousWrites() = runBlocking {
        val file = Archive(
            listOf(LedgerBookEntity(1, "测试")),
            listOf(TransactionEntity(ledgerId = 1, amountFen = 1)),
            budgets = listOf(CategoryBudgetEntity(888, "交通出行", 3000))
        )
        assertTrue(runCatching { BackupManager.restore(db, file) }.isFailure)
        assertTrue(db.transactionDao().getAllOnce().isEmpty())
        assertEquals("默认账本", db.ledgerBookDao().getById(1)?.name)
    }

    @Test
    fun ledgerDeletionAlsoDeletesRulesBudgetsAndAccountsAndSubscriptions() = runBlocking {
        val book = LedgerBookEntity(2, "测试")
        db.ledgerBookDao().insert(book)
        db.transactionDao().insert(TransactionEntity(ledgerId = 2, amountFen = 1))
        db.categoryBudgetDao().upsert(CategoryBudgetEntity(2, "交通出行", 800))
        db.accountDao().save(AccountEntity(2, "a", "新卡", Accounts.BANK))
        db.merchantRuleDao().upsert(MerchantRuleEntity(2, TransactionType.EXPENSE, "商户", "其他"))
        db.subscriptionDao().insert(SubscriptionEntity(ledgerId = 2, name = "话费", amountFen = 10, billingDay = 10))
        db.ledgerBookDao().delete(book)
        assertTrue(db.transactionDao().getAllOnce().isEmpty())
        assertTrue(db.categoryBudgetDao().getAllOnce().isEmpty())
        assertTrue(db.accountDao().getAllOnce().isEmpty())
        assertTrue(db.merchantRuleDao().getAllOnce().isEmpty())
        assertTrue(db.subscriptionDao().getAllOnce().isEmpty())
    }

    @Test
    fun excelSheetWithSharedStringsSparseColumnsAndSerialDates() = runBlocking {
        val content = ByteArrayOutputStream()
        ZipOutputStream(content).use { zip ->
            zip.putNextEntry(ZipEntry("xl/worksheets/sheet1.xml"))
            zip.write("""<worksheet><sheetData>
                <row><c r="A1" t="s"><v>0</v></c><c r="B1" t="s"><v>1</v></c><c r="D1" t="s"><v>2</v></c><c r="F1" t="s"><v>3</v></c></row>
                <row><c r="A2"><v>46000.5</v></c><c r="B2" t="inlineStr"><is><t>支出</t></is></c>
                <c r="D2"><v>1234.56</v></c><c r="F2" t="inlineStr"><is><t>支付成功</t></is></c></row>
                </sheetData></worksheet>""".toByteArray())
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("xl/sharedStrings.xml"))
            zip.write("""<sst><si><t>交易时间</t></si><si><t>收/支</t></si><si><t>金额(元)</t></si><si><t>当前状态</t></si></sst>""".toByteArray())
            zip.closeEntry()
        }
        val statement = StatementImport.parse(StatementFile.read(content.toByteArray()), 1)
        assertEquals(123456L, statement.rows.single().amountFen)
        val initial = StatementImport.preview(db, statement)
        assertEquals(1, StatementImport.save(db, initial))
        assertEquals(0, StatementImport.save(db, initial))
    }

    @Test
    fun monthAndHistoryUseTheSameRefundConvention() = runBlocking {
        val month = YearMonth.from(today)
        val dao = db.transactionDao()
        val expense = TransactionEntity(amountFen = 100, timestamp = month.minusMonths(1).startMillis())
        dao.insertAll(listOf(expense, expense.copy(uid = "refund", type = TransactionType.REFUND, amountFen = 101)))
        val history = dao.observePast(
            1, month.minusMonths(5).startMillis(), month.minusMonths(4).startMillis(), month.minusMonths(3).startMillis(),
            month.minusMonths(2).startMillis(), month.minusMonths(1).startMillis(), month.startMillis()
        ).first().single()
        assertEquals(4, history.position)
        assertEquals(-1L, history.expense)
    }

    @Test fun selectedRowsAreRecheckedAtCommitTime() = runBlocking {
        val automatic = TransactionEntity(amountFen = 1520, merchant = "面馆",
            source = TransactionSource.WECHAT_AUTO, timestamp = 100000L)
        val dao = db.transactionDao()
        dao.insert(automatic)
        val similar = TransactionEntity(amountFen = 1520, merchant = "面馆", timestamp = 100100L,
            source = TransactionSource.WECHAT_FILE, externalId = "wx:1")
        val late = similar.copy(uid = "second", amountFen = 7020, externalId = "wx:2")
        val omitted = similar.copy(uid = "third", amountFen = 3500, externalId = "wx:3")
        val wanted = similar.copy(uid = "fourth", amountFen = 4200, externalId = "wx:4")
        val file = Statement(1L, TransactionSource.WECHAT_FILE, listOf(similar, late, omitted, wanted), 0)
        val preview = StatementImport.preview(db, file)
        assertEquals(listOf(similar), preview.possible)
        assertEquals(3, preview.ready.size)
        dao.insert(automatic.copy(uid = "late", amountFen = late.amountFen))
        assertEquals(2, StatementImport.save(db, preview, setOf(omitted.uid), setOf(similar.uid)))
        assertEquals(setOf("wx:1", "wx:4"), dao.externalIds(1).toSet())
        assertEquals(0, StatementImport.save(db, preview, setOf(omitted.uid), setOf(similar.uid)))
    }

    @Test fun feesAndPrincipalCommitOrRollBackTogether() = runBlocking {
        val row = TransactionEntity(amountFen = 82000, accountId = Accounts.BANK, toAccountId = Accounts.LOAN,
            type = TransactionType.TRANSFER, merchant = "还本金", category = "偿还本金")
        val cost = CompanionPosting.Cost(1560, Accounts.BANK, true)
        val invalid = runCatching { writer.save(row, false, cost.copy(account = Accounts.CREDIT)) }
        assertTrue(invalid.isFailure)
        val dao = db.transactionDao()
        assertEquals(0, dao.totals(1, 0, Long.MAX_VALUE).count)
        writer.save(row, false, cost)
        val totals = dao.totals(1, 0, Long.MAX_VALUE)
        assertEquals(2, totals.count)
        assertEquals(1560L, totals.net)
        assertEquals(82000L, totals.moved)
        val balances = db.accountDao().changes(1).first().associate { it.account to it.delta }
        assertEquals(-83560L, balances[Accounts.BANK])
        assertEquals(82000L, balances[Accounts.LOAN])
        assertEquals("利息手续费", dao.findExternal(1, "cost:${row.uid}")?.category)
    }

    @Test fun aaAdvanceCanBeSettledWithoutCreatingIncome() = runBlocking {
        val split = EqualSplit.of(10000L, 3)!!
        val mine = TransactionEntity(amountFen = split.mine, accountId = Accounts.WECHAT, category = "餐饮美食")
        writer.save(mine, false, CompanionPosting.Advance(split))
        val dao = db.transactionDao()
        val before = db.accountDao().changes(1).first().associate { it.account to it.delta }
        assertEquals(-10000L, before[Accounts.WECHAT])
        assertEquals(6666L, before[Accounts.RECEIVABLE])
        writer.save(TransactionEntity(amountFen = split.others, type = TransactionType.TRANSFER,
            accountId = Accounts.RECEIVABLE, toAccountId = Accounts.WECHAT, category = "收回本金"), false)
        val after = db.accountDao().changes(1).first().associate { it.account to it.delta }
        assertEquals(-3334L, after[Accounts.WECHAT])
        assertEquals(0L, after[Accounts.RECEIVABLE])
        assertEquals(3334L, dao.totals(1, 0, Long.MAX_VALUE).net)
        assertEquals(0L, dao.totals(1, 0, Long.MAX_VALUE).income)
    }

    @Test fun annualTotalsUseTheSameLocalMonthBoundariesAsTheLedger() = runBlocking {
        val zone = ZoneId.of("Asia/Shanghai")
        fun at(day: String, offset: Long = 0) = LocalDate.parse(day).startMillis(zone) + offset
        val dao = db.transactionDao()
        val rows = listOf(
            TransactionEntity(amountFen = 1, timestamp = at("2024-01-01", -1)),
            TransactionEntity(amountFen = 208000, type = TransactionType.INCOME, timestamp = at("2024-01-01")),
            TransactionEntity(amountFen = 7654, timestamp = at("2024-03-01", -1)),
            TransactionEntity(amountFen = 100, type = TransactionType.REFUND, timestamp = at("2024-03-01")),
            TransactionEntity(amountFen = 4200, type = TransactionType.REIMBURSE, timestamp = at("2024-03-03")),
            TransactionEntity(amountFen = 10000, pending = true, timestamp = at("2024-03-12")),
            TransactionEntity(amountFen = 160000, type = TransactionType.TRANSFER, accountId = Accounts.BANK,
                toAccountId = Accounts.CREDIT, timestamp = at("2024-09-20")),
            TransactionEntity(amountFen = 3200, timestamp = at("2025-01-01", -1)),
            TransactionEntity(amountFen = 2222, timestamp = at("2025-01-01"))
        )
        dao.insertAll(rows)
        val report = dao.annualReport(1, 2024, zone).first()
        assertEquals(12, report.months.size)
        assertEquals(5, report.activeMonths)
        assertEquals(2, report.peak?.monthNumber)
        assertEquals(7654L, report.months[1].totals.net)
        assertEquals(-4300L, report.months[2].totals.net)
        assertEquals(0L, report.months[8].totals.net)
        assertEquals(160000L, report.months[8].totals.moved)
        assertEquals(3200L, report.months[11].totals.net)
        assertEquals(6, report.total.count)
        assertEquals(dao.totals(1, at("2024-01-01"), at("2025-01-01")), report.total)
    }

    @Test fun calibrationRejectsStaleTotalsAndSkipsUnconfirmedPayments() = runBlocking {
        val a = db.accountDao()
        val t = db.transactionDao()
        val account = AccountEntity(1, Accounts.BANK, "储蓄卡", Accounts.BANK, 75000)
        t.insertAll(listOf(
            TransactionEntity(amountFen = 25000, accountId = Accounts.BANK),
            TransactionEntity(amountFen = 60000, accountId = Accounts.BANK, pending = true),
            TransactionEntity(amountFen = 5000, accountId = Accounts.WECHAT, type = TransactionType.TRANSFER,
                toAccountId = Accounts.BANK)
        ))
        assertEquals(-20000L, a.netChange(1, Accounts.BANK))
        assertFalse(writer.saveAccount(account, expectedChange = -25000))
        assertTrue(a.getAllOnce().isEmpty())
        assertTrue(writer.saveAccount(account, expectedChange = -20000))
        val balances = Accounts.resolve(1, a.getAllOnce(), a.changes(1).first())
        assertEquals(55000L, balances.single { it.account.key == Accounts.BANK }.balance)
        assertEquals(25000L, t.totals(1, 0, Long.MAX_VALUE).net)
    }
}
