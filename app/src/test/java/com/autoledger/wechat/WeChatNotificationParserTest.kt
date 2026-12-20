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
    fun parsePaySuccessScreenSkipsOrderAmountLabel() {
        val screenTexts = listOf("支付成功", "深圳市腾讯天游科技有限公司", "订单金额", "¥1.00", "使用零钱支付", "完成")
        val info = WeChatPayAccessibilityService.parsePaySuccessTexts(screenTexts)
        assertNotNull(info)
        assertEquals("深圳市腾讯天游科技有限公司", info!!.merchant)
        assertEquals(1.00, info.amount, 0.001)
    }

    @Test
    fun parseVoucherCardWithPayeeLabel() {
        val screenTexts = listOf("微信支付凭证", "使用零钱支付", "¥ 0.10", "收款方", "清风小铺", "交易状态", "支付成功，对方已收款")
        val info = WeChatPayAccessibilityService.parsePaySuccessTexts(screenTexts)
        assertNotNull(info)
        assertEquals("清风小铺", info!!.merchant)
        assertEquals(0.10, info.amount, 0.001)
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

    @Test
    fun parseWeChatRefundAsRefundOffset() {
        val result = WeChatNotificationParser.parse(
            title = "微信支付",
            content = "退款到账25.00元"
        )
        assertNotNull(result)
        assertEquals(TransactionType.REFUND, result!!.type)
        assertEquals(25.00, result.amount, 0.001)
    }

    @Test
    fun inferGameCategoryForHonorOfKings() {
        val cat = WeChatNotificationParser.inferCategory(
            type = TransactionType.EXPENSE,
            merchant = "王者荣耀点券 x 10",
            text = "王者荣耀点券 x 10"
        )
        assertEquals("娱乐休闲", cat)
    }

    @Test
    fun extractPrePayeeFromQrScanScreen() {
        val qrTexts = listOf("付款给", "麦田面包房", "付款金额", "¥", "添加付款备注")
        assertEquals("麦田面包房", WeChatPayAccessibilityService.parsePrePayeeTexts(qrTexts))

        val singleLineTexts = listOf("付款给 瑞幸咖啡", "金额", "添加付款备注")
        assertEquals("瑞幸咖啡", WeChatPayAccessibilityService.parsePrePayeeTexts(singleLineTexts))
    }
}
