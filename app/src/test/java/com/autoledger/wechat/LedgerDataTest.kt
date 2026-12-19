package com.autoledger.wechat

import com.autoledger.wechat.data.*
import com.autoledger.wechat.parser.PaymentParser
import com.autoledger.wechat.ui.*
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

class LedgerDataTest {
    private val book = LedgerBookEntity(1, "日常", budgetFen = 100000, uid = "first")
    private val date = LocalDate.of(2024, 2, 28)
    private val zone = ZoneId.of("Asia/Shanghai")
    private val expense = TransactionEntity(
        id = 1, amountFen = 3000, merchant = "地铁", category = "交通出行", timestamp = date.startMillis(zone)
    )

    @Test fun statementAndChartsUseExactNetAmountsRegardlessOfOrder() {
        val refunds = listOf(
            expense.copy(type = TransactionType.REFUND, amountFen = 1000),
            expense.copy(type = TransactionType.REIMBURSE, amountFen = 3250, category = "其他")
        )
        val other = listOf(
            expense, expense.copy(type = TransactionType.INCOME, amountFen = 9000),
            expense.copy(type = TransactionType.TRANSFER, amountFen = 1000000)
        )
        for (rows in listOf(refunds + other, other + refunds)) {
            val report = MonthReport.build(book, YearMonth.from(date), date, rows, emptyList(), emptyList(), zone)
            assertEquals(-1250L, report.totals.net)
            assertEquals(10250L, report.totals.balance)
            assertEquals(1000000L, report.totals.moved)
            assertEquals(50625L, report.dailyAllowance)
            assertEquals(-1250L, report.days.single().totals.net)
            assertEquals(1.0, report.categories.sumOf { it.ratio.toDouble() }, 0.001)
            assertEquals(-1250L, report.trend.last().expense)
        }
    }

    @Test fun endOfMonthSubscriptionIsClampedAndOneBillIsCountedPerCycle() {
        val sub = SubscriptionEntity(1, 1, "网费", 2000, 31)
        assertEquals(1L, sub.upcoming(date, emptySet()).daysAway)
        val billed = sub.upcoming(date, setOf(sub.period(YearMonth.from(date))))
        assertTrue(billed.recordedThisMonth)
        assertEquals(LocalDate.of(2024, 3, 31), billed.due)
        assertEquals(0L, sub.upcoming(LocalDate.of(2025, 2, 28), emptySet()).daysAway)
    }

    @Test fun backupRoundTripPreservesSubCentSensitiveValuesAccountsAndSource() {
        val archive = Archive(
            listOf(book), listOf(expense.copy(type = TransactionType.TRANSFER, amountFen = 1, toAccountId = "card", note = "a\nb")),
            rules = listOf(MerchantRuleEntity(1, TransactionType.EXPENSE, "地铁", "交通出行")),
            subscriptions = listOf(SubscriptionEntity(2, 1, "会员", 1099, 31)),
            categories = listOf(CustomCategory(TransactionType.INCOME, "奖金")),
            accounts = listOf(AccountEntity(1, "card", "工资卡", Accounts.BANK, -99))
        )
        val decoded = BackupCodec.decode(BackupCodec.encode(archive))
        assertEquals(archive, decoded)
        val plan = BackupManager.plan(archive, decoded)
        assertTrue(plan.newRows.isEmpty())
        assertEquals(1, plan.skipped)
    }

    @Test fun oldBackupsAreValidatedAndAnIdCollisionCannotOverwriteExistingRows() {
        val file = """{"version":2,"ledgerBooks":[{"id":1,"createdAt":123,"name":"旧账本","monthlyBudget":88.12}],
            "transactions":[{"id":1,"amount":12.34,"type":"EXPENSE","category":"餐饮","merchant":"晚饭",
            "source":"WECHAT_AUTO","timestamp":912345,"ledgerId":1}],"merchantRules":[],"categoryBudgets":[],
            "subscriptions":[],"customIncomeCategories":[],"customExpenseCategories":["餐饮"]}"""
        val fromOld = BackupCodec.decode(file)
        assertEquals(1234L, fromOld.transactions.single().amountFen)
        assertEquals(8812L, fromOld.books.single().budgetFen)
        val local = Archive(listOf(book), listOf(expense))
        val plan = BackupManager.plan(local, fromOld)
        assertNull(plan.targets[1L])
        assertEquals(1, plan.newRows.size)
        assertTrue(BackupManager.plan(fromOld, BackupCodec.decode(file)).newRows.isEmpty())
        for (bad in listOf(file.replace("12.34", "0.001"), file.replace("\"ledgerId\":1", "\"ledgerId\":4"),
            file.replace("\"version\":2", "\"version\":88"), file.replace("\"EXPENSE\"", "\"BAD\""))) {
            assertTrue(runCatching { BackupCodec.decode(bad) }.isFailure)
        }
    }

    @Test fun parsesQuotedChineseBillsAndDistinguishesRealRepeatPurchases() {
        val csv = "\uFEFF微信支付账单明细\r\n交易时间,交易类型,交易对方,商品,收/支,金额(元),支付方式,当前状态,交易单号\r\n" +
            "2024-02-28 00:00:00,商户消费,地铁,\"车票,第\"\"1\"\"次\",支出,¥30.00,零钱,支付成功,A1\r\n" +
            "2024-02-28 00:00:00,商户消费,地铁,车票2,支出,¥30.00,零钱,支付成功,A2\r\n" +
            "2024-02-28 00:00:00,商户消费,地铁,车票2,支出,¥30.00,零钱,支付成功,A2\r\n" +
            "2024-02-28 00:01:00,商户消费,奶茶,奶茶,支出,¥6.00,零钱,交易关闭,A3"
        val file = StatementImport.parse(StatementFile.read(csv.toByteArray()), 1, zone)
        assertEquals(1, file.ignored)
        assertEquals("车票,第\"1\"次", file.rows.first().note)
        val result = StatementImport.match(file, listOf(expense), emptySet())
        assertEquals(1, result.possible.size)
        assertEquals(1, result.duplicates)
        assertEquals(1, result.ready.size)
        val existing = file.rows.mapNotNull { it.externalId }.toSet()
        assertEquals(3, StatementImport.match(file, emptyList(), existing).duplicates)
        assertEquals("\"'=2+3\"", BackupManager.csvField("=2+3"))
    }

    @Test fun readsAlipayGb18030AndSeparateBankDebitCreditColumns() {
        val csv = "交易时间,交易分类,交易对方,商品说明,收/支,金额,收/付款方式,交易状态,交易订单号\n" +
            "2026/3/6 17:28:37,餐饮,小满,午饭,支出,19.82,信用卡,交易成功,abc"
        val row = StatementImport.parse(StatementFile.read(csv.toByteArray(charset("GB18030"))), 1).rows.single()
        assertEquals(1982L, row.amountFen)
        assertEquals(TransactionSource.ALIPAY_FILE, row.source)
        assertEquals(Accounts.CREDIT, row.accountId)
        val bank = "交易日期,摘要,收入金额,支出金额\n2026-03-06,工资,\"12,000.00\",0.00\n2026-03-07,水费,0,30"
        val totals = StatementImport.parse(StatementFile.csv(bank), 1).rows.totals()
        assertEquals(1197000L, totals.balance)
    }

    @Test fun otherPaymentSourcesRejectRemindersAndIgnoreBalance() {
        assertNull(PaymentParser.parse("银行", "您本期应还款 328元，最低还款32.8元", false))
        assertNull(PaymentParser.parse("银行", "支付验证码1234，消费200元", false))
        val debit = PaymentParser.parse("动账通知", "您尾号1234的储蓄卡支出人民币56.70元，余额9000元", false)
        assertEquals(5670L, debit?.amountFen)
        val alipay = PaymentParser.parse("支付宝", "你已成功付款 32.16 元", true)
        assertEquals(3216L, alipay?.amountFen)
        assertEquals(TransactionType.EXPENSE, alipay?.type)
    }

    @Test fun arbitraryDateSpansIncludeTheEntireLastDayAcrossClockChanges() {
        val day = LocalDate.of(2026, 3, 8)
        val ny = ZoneId.of("America/New_York")
        val filter = SearchFilter(span = DateSpan(day, day))
        assertEquals(day.startMillis(ny), filter.start(ny))
        assertEquals(day.plusDays(1).startMillis(ny), filter.end(ny))
        assertEquals(23L * 3600000, filter.end(ny) - filter.start(ny))
        assertTrue(runCatching { DateSpan(day, day.minusDays(1)) }.isFailure)
    }
}
