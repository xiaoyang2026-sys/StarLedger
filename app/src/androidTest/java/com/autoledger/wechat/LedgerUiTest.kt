package com.autoledger.wechat

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.autoledger.wechat.data.*
import com.autoledger.wechat.ui.LedgerViewModel
import com.autoledger.wechat.ui.NET_EXPENSE_FILTER
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

/** Run on an isolated emulator. Each scenario is confined to its own throwaway ledger. */
@RunWith(AndroidJUnit4::class)
class LedgerUiTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()
    private lateinit var model: LedgerViewModel
    private lateinit var db: LedgerDatabase
    private val name = "测试" + UUID.randomUUID().toString().take(5)
    private var originalId = 1L
    private var bookId = 0L

    @Before
    fun setup() {
        val app = ui.activity.application
        db = LedgerDatabase.getInstance(app)
        originalId = AppPrefs.getActiveLedgerId(app)
        bookId = runBlocking { db.ledgerBookDao().insert(LedgerBookEntity(name = name)) }
        ui.runOnIdle {
            model = ViewModelProvider(ui.activity)[LedgerViewModel::class.java]
            model.selectBook(bookId)
        }
        awaitText(name)
    }

    @After
    fun cleanup() {
        if (::model.isInitialized) ui.runOnIdle { model.selectBook(originalId) }
        if (bookId > 1) runBlocking {
            db.ledgerBookDao().getById(bookId)?.takeIf { it.name == name }?.let { db.ledgerBookDao().delete(it) }
        }
    }

    private fun awaitText(value: String) {
        ui.waitUntil(15_000L) { ui.onAllNodesWithText(value).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun calculatorKeepsCursorAfterOperatorAndSavesExactFen() {
        ui.onNodeWithContentDescription("记一笔").performClick()
        awaitText("保存再记")
        val input = ui.onAllNodes(hasSetTextAction())[0]
        input.performClick().performTextInput("25")
        ui.onNodeWithContentDescription("金额计算器").performClick()
        ui.onNodeWithText("+").performClick()
        input.performTextInput("12.45")
        awaitText("= ¥37.45")
        ui.onNodeWithText("保存").performClick()
        ui.waitUntil(15_000L) { ui.onAllNodesWithText("保存").fetchSemanticsNodes().isEmpty() }
        awaitText("餐饮美食")
        val totals = runBlocking { db.transactionDao().totals(bookId, 0, Long.MAX_VALUE) }
        assertEquals(3745L, totals.net)
        assertEquals(1, totals.count)
    }

    @Test
    fun expenseDrillDownKeepsOffsetsButExcludesSameCategoryIncome() {
        val rows = listOf(TransactionType.EXPENSE to 12000L, TransactionType.REFUND to 2000L,
            TransactionType.REIMBURSE to 500L, TransactionType.INCOME to 900L)
        runBlocking {
            db.transactionDao().insertAll(rows.map { (type, amount) ->
                TransactionEntity(amountFen = amount, type = type, category = "用车", ledgerId = bookId, merchant = "测试商户")
            })
        }
        ui.onNodeWithText("统计").performClick()
        awaitText("分类构成")
        ui.waitUntil(15_000L) { ui.onAllNodesWithText("用车").fetchSemanticsNodes().size >= 2 }
        ui.onAllNodesWithText("用车").onLast().performScrollTo().performClick()
        awaitText("查账")
        ui.onNodeWithText("净支出").assertIsSelected()
        val result = runBlocking { model.matches.first { it?.filter?.type == NET_EXPENSE_FILTER }!! }
        assertEquals(3, result.totals.count)
        assertEquals(9500L, result.totals.net)
        assertEquals(0L, result.totals.income)
    }

    @Test
    fun transferSavesTwoLegsAndNoSpending() {
        ui.onNodeWithText("资产").performClick()
        awaitText("转账 / 还款")
        ui.onNodeWithText("转账 / 还款").performClick()
        awaitText("转出账户")
        ui.onNodeWithText("信用卡还款").performClick()
        ui.onAllNodes(hasSetTextAction())[0].performTextInput("345.67")
        ui.onNodeWithText("保存").performClick()
        ui.waitUntil(15_000L) { ui.onAllNodesWithText("保存").fetchSemanticsNodes().isEmpty() }
        val totals = runBlocking { db.transactionDao().totals(bookId, 0, Long.MAX_VALUE) }
        assertEquals(34567L, totals.moved)
        assertEquals(0L, totals.net)
        val changes = runBlocking { db.accountDao().changes(bookId).first().associate { it.account to it.delta } }
        assertEquals(-34567L, changes[Accounts.BANK])
        assertEquals(34567L, changes[Accounts.CREDIT])
    }
}
