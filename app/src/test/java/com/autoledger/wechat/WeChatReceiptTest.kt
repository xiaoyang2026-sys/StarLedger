package com.autoledger.wechat

import com.autoledger.wechat.data.*
import com.autoledger.wechat.parser.*
import com.autoledger.wechat.service.*
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

class WeChatReceiptTest {
    private val chat = PacketBubbleState(1, false, 19, 3)
    private fun send(amount: Long? = 888, submit: Boolean = true) = RedPacketFlow().apply {
        chat(1, 10, chat, false)
        compose(1, 300, amount, false)
        if (submit) compose(1, 1000, null, true)
    }

    @Test fun noNotificationOrSuccessScreenNeeded() {
        val flow = send()
        // A brief return to the chat can precede the newly sent message.
        assertNull(flow.chat(1, 1800, chat, false))
        val updated = chat.copy(outgoing = 2, lastIsOutgoing = true)
        assertEquals(PacketResult(888, Accounts.WECHAT, true), flow.chat(1, 2050, updated, false))
        assertNull(flow.chat(1, 2600, updated, true))
        assertNull(flow.chat(1, 3000, updated, false))
    }

    @Test fun paymentSheetCanSupplyHiddenAmount() {
        val flow = send(null, false)
        flow.payment(1, 900, 1250, Accounts.LINGQIANTONG)
        val updated = chat.copy(outgoing = 2, lastIsOutgoing = true)
        assertEquals(PacketResult(1250, Accounts.LINGQIANTONG, true), flow.chat(1, 1700, updated, true))
        assertNull(flow.chat(1, 3500, updated, true))
    }

    @Test fun uncertainReturnNeverBecomesSpending() {
        val updated = chat.copy(outgoing = 2, lastIsOutgoing = true)
        assertNull(send(submit = false).chat(1, 2000, chat, true))
        assertNull(send().apply { clear() }.chat(1, 2000, updated, true))
        assertNull(send().chat(2, 2000, updated, true))
        assertNull(send().chat(1, 2000, updated.copy(chatId = 48), true))
        assertNull(send().chat(1, 301_000, updated, true))
        for (seen in listOf(chat, chat.copy(incoming = 4), chat.copy(lastIsOutgoing = true), updated.copy(incoming = 4))) {
            val result = send().chat(1, 2000, seen, true)
            assertEquals(false, result?.confirmed)
        }
        assertEquals(PacketResult(null, Accounts.WECHAT, false), send(null).chat(1, 2000, updated, true))
        val flow = send().apply { payment(1, 1500, 888, Accounts.WECHAT); compose(1, 2000, 888, false) }
        assertNull(flow.chat(1, 2200, chat, true))
    }

    @Test fun groupPacketUsesTotalAndRejectsOtherNumbers() {
        assertEquals(1000L, RedPacketPage.amount(listOf("发红包", "单个金额", "2.00", "元", "红包个数", "5", "个", "￥", "10.00", "塞钱进红包")))
        assertEquals(3600L, RedPacketPage.amount(listOf("总金额：36.00元", "红包个数", "8", "¥36.00")))
        assertEquals(888L, RedPacketPage.amount(listOf("总金额", "￥", "8.88", "元", "拼手气红包")))
        assertNull(RedPacketPage.amount(listOf("单个金额", "3.00元", "红包个数", "5", "个")))
        assertNull(RedPacketPage.amount(listOf("余额", "¥1900.00", "红包个数", "4")))
        assertNull(RedPacketPage.amount(listOf("¥100.00", "¥30.00")))
        assertTrue(RedPacketPage.failed(listOf("支付失败")))
        assertTrue(RedPacketPage.failed(listOf("支付已取消")))
        assertFalse(RedPacketPage.sent(listOf("塞钱进红包")))
    }

    @Test fun pendingPacketDoesNotDuplicateARealNotification() {
        val tx = ParsedWeChatTransaction(888, TransactionType.EXPENSE, "微信红包", "转账红包")
        val review = Capture(tx, CaptureKind.PACKET, 500, verifyFirst = true)
        val notice = Capture(tx, CaptureKind.NOTICE, 800, noticeId = "wx1")
        fun record(c: Capture, vararg rows: TransactionEntity) = AutoRecorder.reconcile(1, c, rows.toList())!!
        val row = record(review).copy(id = 5)
        assertTrue(row.pending)
        val complete = record(notice, row)
        assertFalse(complete.pending)
        assertEquals(5L, complete.id)
        val notificationFirst = record(notice).copy(id = 8L)
        assertEquals(8L, record(review, notificationFirst).id)
        // Two distinct sends of the same popular amount remain two real packets.
        assertEquals(0L, record(review.copy(verifyFirst = false), complete).id)
    }

    @Test fun merchantFormsAndOfficialPacketSources() {
        val forms = listOf(
            "已扣费¥9.90，商户全称：清风大学食堂", "已扣费￥9.90（清风大学食堂）",
            "收款方：清风大学食堂\n支付成功 ¥9.90", "清风大学食堂\n使用零钱通支付\n¥9.90\n账单详情"
        )
        for (value in forms) {
            val tx = WeChatNotificationParser.parse("微信支付", value)
            assertEquals(value, "清风大学食堂", tx?.merchant)
            assertEquals(value, "餐饮美食", tx?.category)
        }
        assertEquals("微信红包", WeChatNotificationParser.parse("微信支付", "已扣费¥8.88，微信红包")?.merchant)
        assertEquals(TransactionType.EXPENSE, WeChatNotificationParser.parse("微信红包", "红包已发出 ¥5.00")?.type)
        assertNull(WeChatNotificationParser.parse("微信红包", "你发出的红包已被领取 5元"))
        assertNull(WeChatNotificationParser.parse("普通聊天", "已发出红包20元"))
        assertEquals("微信支付", WeChatNotificationParser.parse("微信", "[2条]微信支付: 已扣费¥9.20")?.merchant)
    }

    @Test fun paymentCardsAreMatchedIndividually() {
        val rows = WeChatReceipts.parse(listOf(
            "16:12", "清风大学食堂", "使用零钱通支付", "¥ 12.50", "账单详情",
            "16:23", "春风咖啡", "使用零钱支付", "￥", "6.50", "账单详情", "我的账单", "支付服务", "优惠"
        ))
        assertEquals(listOf("清风大学食堂", "春风咖啡"), rows.map { it.merchant })
        assertEquals(listOf(1250L, 650L), rows.map { it.amountFen })
        assertEquals(listOf(Accounts.LINGQIANTONG, Accounts.WECHAT), rows.map { it.account })
        assertEquals(listOf(LocalTime.of(16, 12), LocalTime.of(16, 23)), rows.map { it.time })
        assertTrue(WeChatReceipts.parse(listOf("清风食堂", "使用零钱支付", "账单详情", "¥100")).isEmpty())
        assertTrue(WeChatReceipts.parse(listOf("清风食堂", "使用零钱支付", "¥12", "¥75", "账单详情")).isEmpty())
        assertTrue(WeChatReceipts.parse(listOf("清风食堂", "使用零钱支付", "¥12")).isEmpty())
        val joined = WeChatReceipts.parse(listOf("昨天 17:33,清风便利店,使用零钱通支付,¥9.50,账单详情")).single()
        assertEquals("清风便利店", joined.merchant)
        assertEquals(LocalDate.now().minusDays(1), joined.date)
        assertEquals(LocalTime.of(17, 33), joined.time)
    }

    @Test fun detailNeedsAnOutgoingDebitAndMetadata() {
        val detail = listOf("账单详情", "微信红包-发给好友", "-8.88", "当前状态", "对方已领取",
            "支付时间", "2026年4月12日 17:30:12", "支付方式", "零钱通", "交易单号", "TX12345678901234")
        val packet = WeChatReceipts.parse(detail).single()
        assertTrue(packet.packet)
        assertEquals(888L, packet.amountFen)
        assertEquals(LocalDate.of(2026, 4, 12), packet.date)
        assertEquals(LocalTime.of(17, 30, 12), packet.time)
        assertEquals("TX12345678901234", packet.order)
        assertTrue(WeChatReceipts.parse(detail + "已退款").isEmpty())
        assertTrue(WeChatReceipts.parse(detail.map { if (it == "-8.88") "+8.88" else it }).isEmpty())
        assertTrue(WeChatReceipts.parse(listOf("发红包", "总金额", "¥8.88", "塞钱进红包")).isEmpty())
    }

    @Test fun voucherOnlyRepairsAnUnambiguousAutoMerchant() {
        val date = LocalDate.of(2026, 5, 20)
        val evidence = WeChatSlip("清风食堂", 1250, date, LocalTime.of(17, 10), Accounts.LINGQIANTONG)
            .asRow(1, date, ZoneId.of("Asia/Shanghai"))
        val old = TransactionEntity(id = 44, amountFen = 1250, source = TransactionSource.WECHAT_AUTO,
            accountId = Accounts.WECHAT, note = "保留备注", timestamp = evidence.timestamp + 13_000)
        val updated = WeChatReconciliation.repair(old, evidence)!!.changed
        assertEquals("清风食堂", updated.merchant)
        assertEquals("餐饮美食", updated.category)
        assertEquals(Accounts.LINGQIANTONG, updated.accountId)
        assertEquals(old.uid, updated.uid)
        assertEquals(old.timestamp, updated.timestamp)
        assertEquals(old.note, updated.note)
        assertNull(WeChatReconciliation.repair(old.copy(merchant = "自己改过"), evidence))
        assertNull(WeChatReconciliation.repair(old.copy(source = TransactionSource.MANUAL), evidence))
        assertNull(WeChatReconciliation.repair(old.copy(ledgerId = 2), evidence))
        assertNull(WeChatReconciliation.repair(old.copy(amountFen = 1251), evidence))
    }
}
