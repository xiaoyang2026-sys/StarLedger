package com.autoledger.wechat

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.autoledger.wechat.data.*
import com.autoledger.wechat.ui.startMillis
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
}
