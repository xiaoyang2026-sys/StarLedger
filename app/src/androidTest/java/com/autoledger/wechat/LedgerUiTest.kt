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

    private fun openCalculator() {
        ui.onNodeWithContentDescription("记一笔").performClick()
        awaitText("保存再记")
        ui.onNodeWithContentDescription("金额计算器").performClick()
        awaitText("外币折算")
    }

    private fun saveEditor() {
        ui.onNodeWithText("保存").performClick()
        ui.waitUntil(15_000L) { ui.onAllNodesWithText("保存").fetchSemanticsNodes().isEmpty() }
    }

    @Test fun currencyConversionRetainsTheRateAndOnlyBooksFen() {
        openCalculator()
        ui.onNodeWithText("外币折算").performClick()
        awaitText("使用此金额")
        ui.onNodeWithText("原币金额").performTextReplacement("25.50")
        ui.onNodeWithText("1 USD 可兑换的人民币").performTextReplacement("7.125")
        awaitText("折合 ¥181.69")
        ui.onNodeWithText("使用此金额").performClick()
        awaitText("USD 25.50 × 7.125")
        saveEditor()
        val row = runBlocking { db.transactionDao().within(bookId, 0, Long.MAX_VALUE).single() }
        assertEquals(18169L, row.amountFen)
        assertEquals("USD 25.50 × 7.125", row.note)
    }

    @Test fun sharedDinnerSeparatesExpenseFromOutstandingAdvance() {
        openCalculator()
        ui.onAllNodes(hasSetTextAction())[0].performTextInput("100")
        ui.onNodeWithText("AA 分摊").performClick()
        awaitText("应用分摊")
        ui.onNodeWithText("总人数（含自己）").performTextReplacement("3")
        ui.onNode(isToggleable()).performClick()
        awaitText("我的支出 ¥33.34")
        ui.onNodeWithText("应用分摊").performClick()
        awaitText("AA 3 人 · 自付 ¥33.34 · 垫付 ¥66.66")
        saveEditor()
        val total = runBlocking { db.transactionDao().totals(bookId, 0, Long.MAX_VALUE) }
        assertEquals(2, total.count)
        assertEquals(3334L, total.net)
        assertEquals(6666L, total.moved)
    }

    @Test fun annualReportOpensTheWholeYearAndCanNarrowToSevenDays() {
        ui.onNodeWithText("统计").performClick()
        awaitText("年度报告")
        ui.onNodeWithText("年度报告").performClick()
        awaitText("查全年明细")
        ui.onNodeWithText("查全年明细").performClick()
        awaitText("查账")
        val dates = model.search.value!!.span!!
        assertEquals(1, dates.first.dayOfYear)
        assertEquals(12, dates.last.monthValue)
        assertEquals(31, dates.last.dayOfMonth)
        ui.onNodeWithText(" 至 ", substring = true).performClick()
        awaitText("近 7 天")
        ui.onNodeWithText("近 7 天").performClick()
        ui.onNodeWithText("应用日期").performClick()
        ui.waitUntil(10_000L) {
            val chosen = model.search.value?.span
            chosen != null && chosen.first.plusDays(6) == chosen.last
        }
    }

    @Test fun textEntryCreatesOnlyADraftUntilExplicitSave() {
        ui.onNodeWithContentDescription("记一笔").performClick()
        awaitText("文字记账")
        ui.onNodeWithText("文字记账").performClick()
        awaitText("填入账单")
        ui.onNodeWithTag("quick-entry-text").performTextInput("昨天 买菜 38.50 微信")
        awaitText("支出  ¥38.50")
        ui.onNodeWithText("填入账单").performClick()
        awaitText("买菜")
        val count = runBlocking { db.transactionDao().totals(bookId, 0, Long.MAX_VALUE).count }
        assertEquals(0, count)
        saveEditor()
        val row = runBlocking { db.transactionDao().within(bookId, 0, Long.MAX_VALUE).single() }
        assertEquals(3850L, row.amountFen)
        assertEquals("买菜", row.merchant)
        assertEquals(Accounts.WECHAT, row.accountId)
        assertEquals("", row.note)
    }

    @Test fun feeDialogCanPostInterestApartFromPrincipal() {
        ui.onNodeWithText("资产").performClick()
        awaitText("转账 / 还款")
        ui.onNodeWithText("转账 / 还款").performClick()
        awaitText("转出账户")
        ui.onNodeWithText("信用卡还款").performClick()
        ui.onAllNodes(hasSetTextAction())[0].performTextInput("500")
        ui.onNodeWithText("另记手续费或利息").performScrollTo().performClick()
        awaitText("转账附加费用")
        ui.onNodeWithText("利息").performClick()
        ui.onNodeWithText("费用金额（元）").performTextReplacement("5.15")
        ui.onNodeWithText("添加费用").performClick()
        awaitText("修改费用")
        saveEditor()
        val result = runBlocking { db.transactionDao().totals(bookId, 0, Long.MAX_VALUE) }
        assertEquals(2, result.count)
        assertEquals(515L, result.net)
        assertEquals(50000L, result.moved)
    }

    @Test fun calibrateBalanceAdjustsOpeningAndPreservesSpending() {
        val dao = db.transactionDao()
        runBlocking { dao.insert(TransactionEntity(amountFen = 3030, ledgerId = bookId, accountId = Accounts.CASH)) }
        ui.onNodeWithText("资产").performClick()
        awaitText("我的账户")
        ui.onNodeWithContentDescription("管理现金").performClick()
        awaitText("余额校准")
        ui.onNodeWithText("余额校准").performClick()
        ui.onNodeWithText("当前余额").performClick()
        ui.onNodeWithText("实际金额（元）").performTextReplacement("200")
        awaitText("期初将设为 ¥230.30")
        saveEditor()
        ui.waitUntil(10_000L) { ui.onAllNodesWithText("期初 ¥230.30").fetchSemanticsNodes().isNotEmpty() }
        val total = runBlocking { dao.totals(bookId, 0, Long.MAX_VALUE) }
        assertEquals(1, total.count)
        assertEquals(3030L, total.net)
    }
}
