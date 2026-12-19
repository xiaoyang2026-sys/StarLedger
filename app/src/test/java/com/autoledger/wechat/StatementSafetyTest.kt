package com.autoledger.wechat

import com.autoledger.wechat.data.*
import com.autoledger.wechat.parser.PaymentParser
import com.autoledger.wechat.parser.WeChatNotificationParser
import com.autoledger.wechat.service.AutoRecorder
import com.autoledger.wechat.service.Capture
import com.autoledger.wechat.service.CaptureKind
import com.autoledger.wechat.ui.totals
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

class StatementSafetyTest {
    private fun statement(csv: String) = StatementImport.parse(StatementFile.csv(csv.trimIndent()), 1, ZoneId.of("UTC"))

    @Test fun unknownUnsignedRowsAndOtherCurrenciesAreNeverTreatedAsIncome() {
        val file = statement("""
            交易日期,交易时间,摘要,币种,交易金额
            2026-10-05,08:12:33,水费,人民币,-123.45
            2026-10-05,08:13:00,工资,CNY,+8500.01
            2026-10-05,09:30:00,购汇,USD,+600
            2026-10-05,11:51:00,未知,RMB,800
        """)
        assertEquals(2, file.ignored)
        assertEquals(1, file.otherCurrency)
        assertEquals(1, file.unclearDirection)
        assertEquals(12345L, file.rows.totals().expense)
        assertEquals(850001L, file.rows.totals().income)
        assertEquals(Instant.parse("2026-10-05T08:12:33Z").toEpochMilli(), file.rows.first().timestamp)
    }

    @Test fun transfersAreNotSpendingEvenWhenTheSourceCallsThemADebit() {
        val file = statement("""
            交易时间,交易类型,收/支,金额(元),当前状态,交易单号
            2026/10/5,信用卡还款,支出,1888,支付成功,C001
            2026/10/5,零钱提现,收入,66.94,提现成功,C002
            2026/10/5,零钱充值,支出,12,充值成功,C003
            2026/10/5,手机话费充值,支出,100,支付成功,C004
            2026/10/5,转账,支出,10,已转账,C005
        """)
        assertEquals(196694L, file.rows.totals().moved)
        assertEquals(11000L, file.rows.totals().net)
        val transfers = file.rows.filter { it.type == TransactionType.TRANSFER }
        assertTrue(transfers.all { it.accountId != it.toAccountId && it.toAccountId != null && it.needsReview })
        assertEquals(Accounts.CREDIT, transfers[0].toAccountId)
        assertEquals(Accounts.BANK, transfers[1].toAccountId)
        assertEquals(Accounts.WECHAT, transfers[2].toAccountId)
    }

    @Test fun separateDebitAndCreditAmountsAcceptCompactDatesAndRejectConflicts() {
        val file = statement("""
            记账日期,摘要,贷方发生额,借方发生额
            20260105,发薪,101.23,0
            20260105,午饭,,20
            20260106,冲突,100,100
            20260229,错误日期,5,0
        """)
        assertEquals(2, file.ignored)
        assertEquals(8123L, file.rows.totals().balance)
    }

    @Test fun paymentMovementsWaitForTheOwnerAndRedPacketsRequireReceipt() {
        val tx = WeChatNotificationParser.parse("微信支付", "信用卡还款成功，金额 ¥2100.26")!!
        assertEquals(TransactionType.TRANSFER, tx.type)
        val pending = AutoRecorder.reconcile(1, Capture(tx, CaptureKind.NOTICE, 12345), emptyList())!!
        assertTrue(pending.pending)
        assertEquals(Accounts.CREDIT, pending.toAccountId)
        assertEquals(0L, listOf(pending).totals().net)
        assertNull(WeChatNotificationParser.parse("微信红包", "请领取你的红包 88元"))
        assertNull(WeChatNotificationParser.parse("好友", "已领取红包20元"))
        val packet = WeChatNotificationParser.parse("微信红包", "已领取红包 ¥8.88，已存入零钱")
        assertEquals(888L, packet?.amountFen)
        assertEquals(TransactionType.INCOME, packet?.type)
        assertEquals("转账红包", packet?.category)
    }

    @Test fun foreignNotificationsDoNotSilentlyConvertToYuan() {
        assertNull(PaymentParser.parse("动账通知", "您已支付 34.55 美元", false))
        assertNull(WeChatNotificationParser.parse("微信支付", "支付成功，实付金额 230 日元"))
        assertNull(PaymentParser.parse("支付宝", "支付成功 HKD 18.00，剩余 ¥800.00", true))
        assertEquals(905L, PaymentParser.parse("支付宝", "话费充值成功 9.05元", true)?.amountFen)
    }

    @Test fun bankExamplesDistinguishAmountFromBalanceAndRejectReminders() {
        val heading = "测试银行 · 动账通知"
        val payment = PaymentParser.parse(heading, "尾号3300的储蓄卡在春风咖啡消费人民币27.85元，余额1,280.60元", false)
        assertEquals(2785L, payment?.amountFen)
        assertEquals("春风咖啡", payment?.merchant)
        val payroll = PaymentParser.parse(heading, "您的借记卡工资入账 7200.56元，余额8,481.16元", false)
        assertEquals(720056L, payroll?.amountFen)
        assertEquals("工资奖金", payroll?.category)
        for (body in listOf("本期应还 810.00元，最低还款81元", "支付失败 235.00元", "账单日提醒，需还款6000元",
            "您的手机验证码是1234，消费222元", "Sensitive notification content hidden")) {
            assertNull(PaymentParser.parse(heading, body, false))
        }
    }
}
