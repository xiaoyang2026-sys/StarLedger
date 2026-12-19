package com.autoledger.wechat

import com.autoledger.wechat.data.Accounts
import com.autoledger.wechat.data.TransactionType
import com.autoledger.wechat.parser.QuickEntryParser
import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class QuickEntryTest {
    private val today = LocalDate.of(2026, 1, 1)

    @Test fun shortTextUsesOneAmountAndHonorsTheDateAndAccount() {
        val draft = QuickEntryParser.parse("昨天 买菜 38.50 微信", today)!!
        assertEquals(LocalDate.of(2025, 12, 31), draft.date)
        assertEquals(3850L, draft.tx.amountFen)
        assertEquals("买菜", draft.tx.merchant)
        assertEquals("餐饮美食", draft.tx.category)
        assertEquals(Accounts.WECHAT, draft.from)
        val payment = QuickEntryParser.parse("2026/1/1 收入 兼职 1280.68 银行卡", today)!!
        assertEquals(today, payment.date)
        assertEquals(128068L, payment.tx.amountFen)
        assertEquals(Accounts.BANK, payment.from)
        assertEquals(TransactionType.INCOME, payment.tx.type)
        assertEquals("兼职副业", payment.tx.category)
    }

    @Test fun notificationDraftUsesThePaymentAndNeverCopiesTheCardNumber() {
        val bank = QuickEntryParser.parse("您的尾号3300的储蓄卡在春风咖啡消费人民币27.85元，余额1,280.60元")!!
        assertEquals(Accounts.BANK, bank.from)
        assertEquals("春风咖啡", bank.tx.merchant)
        assertEquals(2785L, bank.tx.amountFen)
        assertTrue(bank.tx.note.isEmpty())
        val wx = QuickEntryParser.parse("微信支付：向瑞幸咖啡付款15.90元")!!
        assertEquals(1590L, wx.tx.amountFen)
        assertEquals(Accounts.WECHAT, wx.from)
        assertEquals("瑞幸咖啡", wx.tx.merchant)
    }

    @Test fun handlesReimbursementAndPrincipalWithoutMakingThemIncome() {
        assertEquals(TransactionType.REIMBURSE, QuickEntryParser.parse("报销 高铁 120.50 银行卡")?.tx?.type)
        val loan = QuickEntryParser.parse("借出 给小夏 1,234.50")!!
        assertEquals(123450L, loan.tx.amountFen)
        assertEquals(Accounts.RECEIVABLE, loan.to)
        assertEquals(TransactionType.TRANSFER, loan.tx.type)
    }

    @Test fun rejectsSecretsFailedPaymentsAndAmbiguousNumbers() {
        listOf("支付验证码 123456，消费13.20元", "收入100 支出50", "买东西 20美元",
            "消费失败 823.09", "当前余额 200.36 元", "2026-02-31 辅导课 400",
            "消费 19.999", "120.00", "还款提醒 本期应还600元", "银行卡尾号 3300").forEach {
            assertNull(it, QuickEntryParser.parse(it))
        }
    }
}
