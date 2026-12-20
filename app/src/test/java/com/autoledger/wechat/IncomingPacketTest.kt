package com.autoledger.wechat

import com.autoledger.wechat.data.*
import com.autoledger.wechat.parser.*
import com.autoledger.wechat.service.*
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

class IncomingPacketTest {
    private val opened = listOf("清风的红包", "恭喜发财，大吉大利", "6.88", "元", "已存入零钱，可直接消费")
    private val group = opened + listOf("已领取8/8个，共80.00元", "好友甲", "25.80元", "手气最佳", "好友乙", "7.70元")

    @Test fun receivingAChatMessageIsNotIncome() {
        for (preview in listOf("微信红包", "[微信红包] 新年快乐", "[2条]清风：[微信红包] 恭喜发财", "朋友给你发了一个红包", "[红包] 生日快乐")) {
            assertTrue(preview, IncomingPacket.isInvitation(preview))
            assertNull(IncomingPacket.receipt(listOf(preview)))
            assertNull(WeChatNotificationParser.parse("朋友", preview))
        }
        assertNull(WeChatNotificationParser.parse("微信红包", "收到一个红包，快去领取 8元"))
        assertFalse(IncomingPacket.isInvitation("好友领取了你的红包"))
        assertFalse(IncomingPacket.isInvitation("红包已存入零钱"))
        assertTrue(IncomingPacket.isPrompt(listOf("收到微信红包", "开")))
        assertFalse(IncomingPacket.isPrompt(listOf("打开页面", "开")))
    }

    @Test fun personalDepositEvenWithGroupRankingOnlyUsesMyShare() {
        for (lines in listOf(opened, group, listOf("红包详情", "￥6.88", "红包已存入微信零钱"),
                listOf("我的红包", "6.88元 已存入零钱，可直接使用"),
                listOf("来自好友的红包", "6.88", "元", "已存入零钱通，可直接消费"))) {
            val receipt = IncomingPacket.receipt(lines)!!
            assertTrue(receipt.packet && receipt.incoming)
            assertEquals(688L, receipt.amountFen)
            val row = receipt.asRow(4, LocalDate.of(2026, 6, 10), ZoneId.of("Asia/Shanghai"))
            assertEquals(TransactionType.INCOME, row.type)
            assertEquals("转账红包", row.category)
            assertEquals("微信红包", row.merchant)
            assertEquals(if (lines.last().contains("零钱通")) Accounts.LINGQIANTONG else Accounts.WECHAT, row.accountId)
        }
    }

    @Test fun neverUseSummariesFailedGrabsOutgoingOrAnotherPersonsClaim() {
        val invalid = listOf(
            listOf("红包详情", "已领取2/5个，共10.00元", "好友甲", "2.50元"),
            listOf("红包详情", "手慢了，红包已被领完", "10元", "已存入零钱"),
            listOf("微信红包", "已过期", "20.00元", "已存入零钱"),
            listOf("来自好友的红包", "0.00元", "已存入零钱"),
            listOf("微信红包", "收到一个红包", "金额88.80元", "开"),
            listOf("红包退回", "5.00元", "已存入零钱"),
            listOf("红包详情", "领取了你的红包", "6.00元", "已存入零钱"),
            listOf("红包详情", "余额", "¥190.00", "未领取"),
            listOf("红包详情", "已存入零钱", "已领取3/10个", "好友甲", "24.80元"),
            listOf("微信红包", "0.80元", "0.90元", "已存入零钱"),
            listOf("账单详情", "微信红包-发给好友", "-8.88", "已存入对方零钱")
        )
        invalid.forEach { assertNull(it.joinToString(), IncomingPacket.receipt(it)) }
        assertNull(WeChatNotificationParser.parse("微信红包", "好友领取了你的红包8.88元"))
        assertNull(WeChatNotificationParser.parse("微信红包", "你发的红包已领取8.88元"))
    }

    @Test fun positiveBillAndPhotoKeepDirectionTimeAndOrderAcrossImports() {
        val lines = listOf("账单详情", "微信红包-来自好友", "+3.66", "当前状态", "已存入零钱",
            "收款时间", "2026年3月5日 09:02:13", "交易单号", "TX202600001234567")
        val slip = WeChatReceipts.parse(lines, screenshot = true).single()
        assertTrue(slip.incoming)
        assertEquals(LocalDate.of(2026, 3, 5), slip.date)
        assertEquals(LocalTime.of(9, 2, 13), slip.time)
        val photo = ReceiptPhoto(listOf(slip), LocalDate.now())
        assertFalse(photo.missingTime)
        val row = photo.statement(1).rows.single()
        assertEquals("WECHAT_FILE:INCOME:TX202600001234567", row.externalId)
        assertEquals(TransactionType.INCOME, row.type)
        assertEquals(366L, row.amountFen)
        assertEquals(1, StatementImport.match(photo.statement(1), emptyList(), setOf(row.externalId!!)).duplicates)
    }

    @Test fun onlyANewOpeningCanRepeatTheSameAmount() {
        val flow = IncomingPacketFlow()
        val receipt = IncomingPacket.receipt(group)!!
        flow.open(2, 600)
        assertEquals(IncomingPacketFlow.Decision.POST, flow.decide(2, 900, receipt, false))
        assertEquals(IncomingPacketFlow.Decision.IGNORE, flow.decide(2, 1400, receipt, false))
        assertEquals(IncomingPacketFlow.Decision.IGNORE, flow.decide(2, 2500, receipt, true))
        flow.open(2, 4700)
        assertEquals(IncomingPacketFlow.Decision.POST, flow.decide(2, 5300, receipt, false))
        assertEquals(IncomingPacketFlow.Decision.REVIEW, flow.decide(2, 900000, receipt, false))
        flow.open(2, 910000)
        assertEquals(IncomingPacketFlow.Decision.REVIEW, flow.decide(8, 910500, receipt, false))
        assertEquals(IncomingPacketFlow.Decision.POST, IncomingPacketFlow().decide(1, 1000, receipt, true))
    }

    @Test fun chatSignalsHaveNoAmountAndOnlyNewLeftHandBubblesCount() {
        val flow = IncomingPacketFlow()
        val old = PacketBubbleState(1, false, 11, 1)
        assertFalse(flow.chat(1, 0, old))
        assertFalse(flow.chat(1, 100, old))
        assertTrue(flow.chat(1, 500, old.copy(incoming = 2)))
        assertFalse(flow.chat(1, 600, old.copy(incoming = 2, outgoing = 2, lastIsOutgoing = true)))
        assertFalse(flow.chat(1, 800, old.copy(incoming = 5, chatId = 15)))
        assertFalse(flow.chat(2, 1200, old.copy(incoming = 10)))
    }

    @Test fun claimAndOfficialNoticeReconcileInEitherOrder() {
        val tx = WeChatNotificationParser.parse("微信支付", "红包金额 ¥6.88 已存入零钱")!!
        assertEquals(TransactionType.INCOME, tx.type)
        assertEquals("微信红包", tx.merchant)
        assertEquals(688L, tx.amountFen)
        val screen = Capture(tx, CaptureKind.PACKET, 1000)
        val notice = Capture(tx, CaptureKind.NOTICE, 2200, "unique")
        for ((first, second) in listOf(screen to notice, notice to screen)) {
            val row = AutoRecorder.reconcile(1, first, emptyList())!!.copy(id = 42)
            val merged = AutoRecorder.reconcile(1, second, listOf(row))!!
            assertEquals(42L, merged.id)
            assertFalse(merged.pending)
            assertEquals("unique", merged.noticeId)
            assertNull(AutoRecorder.reconcile(1, screen.copy(verifyFirst = true), listOf(merged)))
        }
    }
}
