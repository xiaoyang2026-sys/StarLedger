package com.autoledger.wechat

import com.autoledger.wechat.data.TransactionType
import com.autoledger.wechat.parser.WeChatNotificationParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PaymentRegressionTest {
    @Test fun choosesFinalPriceNotCouponOrderTotalOrBalance() {
        val examples = listOf(
            "已支付¥1234.56" to 123456L,
            "向山姆付款123456元" to 12345600L,
            "付款成功，订单金额￥1,350.00，优惠￥50.00，实付金额：￥1,300.00" to 130000L,
            "支付成功，已支付 １２．９０ 元，余额 2150.00元" to 1290L,
            "支付成功，收款方：春风咖啡，实付 42.80元" to 4280L,
            "扣款成功：¥10.50，手续费 ¥0.01" to 1050L
        )
        examples.forEach { (text, amount) ->
            val result = WeChatNotificationParser.parse("微信支付", text)
            assertEquals(text, amount, result?.amountFen)
            assertEquals(text, TransactionType.EXPENSE, result?.type)
        }
    }

    @Test fun ignoresChatsFailuresPendingPaymentsAndInvalidNumbers() {
        assertNull(WeChatNotificationParser.parse("张三", "微信支付：已支付¥128.00"))
        assertNull(WeChatNotificationParser.parse("群聊", "已支付80元"))
        listOf(
            "支付失败 ¥85.00", "请付款 3元", "待支付金额 10元", "本月将于15日自动扣费45元",
            "退款申请已受理¥8", "退款中 ¥20.00", "已支付¥123.456", "付款成功 0元",
            "余额¥199.00", "优惠券满30元减10元", "已支付 1,23.00元", "支付成功，优惠券¥10"
        ).forEach { assertNull(it, WeChatNotificationParser.parse("微信支付", it)) }
    }

    @Test fun refundWinsOverOriginalPriceAndReceiptIsNotIncome() {
        val refund = WeChatNotificationParser.parse("微信支付", "订单金额￥50，退款到账￥10")
        assertEquals(1000L, refund?.amountFen)
        assertEquals(TransactionType.REFUND, refund?.type)
        val income = WeChatNotificationParser.parse("微信", "微信收款助手：收款到账 1,000元，今日收款 2,500元")
        assertEquals(TransactionType.INCOME, income?.type)
        assertEquals(100000L, income?.amountFen)
    }
}
