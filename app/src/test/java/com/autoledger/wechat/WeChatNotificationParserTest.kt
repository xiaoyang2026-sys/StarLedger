package com.autoledger.wechat

import com.autoledger.wechat.data.TransactionType
import com.autoledger.wechat.parser.WeChatNotificationParser
import com.autoledger.wechat.service.WeChatPayAccessibilityService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class WeChatNotificationParserTest {

    @Test
    fun parsePaySuccessScreenMerchantAndAmount() {
        val screenTexts = listOf("支付成功", "瑞幸咖啡", "￥", "15.90", "完成")
        val info = WeChatPayAccessibilityService.parsePaySuccessTexts(screenTexts)
        assertNotNull(info)
        assertEquals("瑞幸咖啡", info!!.merchant)
        assertEquals(15.90, info.amount, 0.001)
    }

    @Test
    fun parseStandardWeChatPayExpense() {
        val result = WeChatNotificationParser.parse(
            title = "微信支付",
            content = "微信支付凭证：向瑞幸咖啡付款15.90元"
        )
        assertNotNull(result)
        assertEquals(15.90, result!!.amount, 0.001)
        assertEquals(TransactionType.EXPENSE, result.type)
        assertEquals("瑞幸咖啡", result.merchant)
        assertEquals("餐饮美食", result.category)
    }

    @Test
    fun parseSimpleWeChatPayAmount() {
        val result = WeChatNotificationParser.parse(
            title = "微信支付",
            content = "已支付¥28.50"
        )
        assertNotNull(result)
        assertEquals(28.50, result!!.amount, 0.001)
        assertEquals(TransactionType.EXPENSE, result.type)
        assertEquals("微信支付", result.merchant)
    }

    @Test
    fun parseWeChatIncomeNotification() {
        val result = WeChatNotificationParser.parse(
            title = "微信收款助手",
            content = "收款到账100.00元"
        )
        assertNotNull(result)
        assertEquals(100.00, result!!.amount, 0.001)
        assertEquals(TransactionType.INCOME, result.type)
        assertEquals("微信收款", result.category)
    }

    @Test
    fun ignoreOrdinaryChatMessage() {
        val result = WeChatNotificationParser.parse(
            title = "张三",
            content = "晚上一起吃火锅吧，人均80元"
        )
        assertNull(result)
    }
}
