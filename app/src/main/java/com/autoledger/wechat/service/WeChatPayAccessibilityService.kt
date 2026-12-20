package com.autoledger.wechat.service

import android.accessibilityservice.AccessibilityService
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import android.os.Handler
import android.os.Looper
import com.autoledger.wechat.data.Accounts
import com.autoledger.wechat.data.WeChatReconciliation
import com.autoledger.wechat.parser.PacketResult
import com.autoledger.wechat.parser.IncomingPacket
import com.autoledger.wechat.parser.IncomingPacketFlow
import com.autoledger.wechat.parser.RedPacketFlow
import com.autoledger.wechat.parser.RedPacketPage
import com.autoledger.wechat.parser.WeChatReceipts
import com.autoledger.wechat.data.AppPrefs
import com.autoledger.wechat.data.Money
import com.autoledger.wechat.data.TransactionType
import com.autoledger.wechat.parser.ParsedWeChatTransaction
import com.autoledger.wechat.parser.WeChatNotificationParser
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class WeChatPayAccessibilityService : AccessibilityService() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var lastScreen: PayScreenInfo? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        connected.value = true
        WeChatNotificationListenerService.log("微信红包与商户识别已连接")
    }

    private val packets = RedPacketFlow()
    private val incoming = IncomingPacketFlow()
    private var claimCheck: Runnable? = null
    private var promptAt: Long? = null
    private var claimMessageWasVisible = false
    private val handler = Handler(Looper.getMainLooper())
    private var recheck: Runnable? = null
    private var lastCards = 0
    private var lastCardsAt = 0L
    private var lastEnvelopeAt = 0L

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.packageName?.toString() != WECHAT) return
        if (!enabled()) {
            clearState()
            return
        }
        val book = AppPrefs.getActiveLedgerId(this)
        val now = SystemClock.elapsedRealtime()
        val click = event.eventType == AccessibilityEvent.TYPE_VIEW_CLICKED
        val submit = click && (event.text.any { RedPacketPage.isSendButton(it.toString()) } ||
            RedPacketPage.isSendButton(event.contentDescription?.toString().orEmpty()) ||
            event.source?.let { node -> !node.isPassword && !node.isEditable &&
                (RedPacketPage.isSendButton(node.text?.toString().orEmpty()) ||
                    RedPacketPage.isSendButton(node.contentDescription?.toString().orEmpty())) } == true)
        val open = click && (event.text.any { IncomingPacket.isOpen(it.toString()) } ||
            IncomingPacket.isOpen(event.contentDescription?.toString().orEmpty()) ||
            event.source?.let { node -> !node.isPassword && !node.isEditable &&
                (IncomingPacket.isOpen(node.text?.toString().orEmpty()) || IncomingPacket.isOpen(node.contentDescription?.toString().orEmpty())) } == true)
        if (open && (promptAt?.let { now - it in 0L..60_000L } == true || IncomingPacketHints.recent(book, now) ||
                event.className?.contains("LuckyMoney", ignoreCase = true) == true)) {
            armIncoming(book, now)
        }
        if (submit && packets.active(book, now)) packets.compose(book, now, null, true)
        val root = runCatching { rootInActiveWindow }.getOrNull() ?: return
        if (root.packageName?.toString() != WECHAT) return
        val snapshot = runCatching { WeChatWindow.read(root) }.getOrNull() ?: return
        val texts = snapshot.lines
        if (RedPacketPage.isComposer(texts)) {
            stopCheck()
            clearIncoming()
            clearPending()
            packets.compose(book, now, RedPacketPage.amount(texts) ?: snapshot.amountField, submit)
            lastScreen = null
            return
        }
        if (snapshot.chat != null) {
            val newCard = incoming.chat(book, now, snapshot.chat)
            if (newCard) IncomingPacketHints.show(applicationContext, book)
            if (snapshot.claimedMessage && !claimMessageWasVisible && (IncomingPacketHints.recent(book, now) || incoming.justOpened(book, now))) {
                IncomingPacketHints.show(applicationContext, book, opened = true)
            }
            claimMessageWasVisible = snapshot.claimedMessage
            val wasActive = packets.active(book, now)
            val result = packets.chat(book, now, snapshot.chat, settled = false)
            if (result != null) {
                stopCheck()
                capturePacket(result, book)
            } else if (wasActive && recheck == null) {
                // WeChat may return to the chat before adding the outgoing bubble.
                val initial = snapshot.chat
                val check = Runnable {
                    recheck = null
                    if (!enabled() || AppPrefs.getActiveLedgerId(this) != book) {
                        packets.clear()
                        return@Runnable
                    }
                    val state = runCatching {
                        rootInActiveWindow?.takeIf { it.packageName?.toString() == WECHAT }?.let { WeChatWindow.read(it).chat }
                    }.getOrNull() ?: initial
                    packets.chat(book, SystemClock.elapsedRealtime(), state, settled = true)?.let { capturePacket(it, book) }
                }
                recheck = check
                handler.postDelayed(check, 1800)
            }
            lastScreen = null
            return
        }
        val packetWindow = event.className?.contains("LuckyMoney", ignoreCase = true) == true
        val packetText = texts.any { "红包" in it }
        val claimContext = packetWindow || incoming.justOpened(book, now) ||
            (IncomingPacketHints.recent(book, now) && texts.any(IncomingPacket::isDeposit) &&
                texts.none { it.contains("转账") || it.contains("退款") || it.contains("提现") })
        if (claimContext || packetText) {
            val claimed = IncomingPacket.receipt(texts, packetWindow = claimContext)
            if (claimed != null) {
                stopCheck()
                stopClaimCheck()
                promptAt = null
                val decision = incoming.decide(book, now, claimed, IncomingPacketHints.recent(book, now))
                if (decision != IncomingPacketFlow.Decision.IGNORE) {
                    IncomingPacketHints.clear(applicationContext, book, recorded = true)
                    val zone = java.time.ZoneId.systemDefault()
                    val time = java.time.ZonedDateTime.now(zone)
                    val evidence = claimed.asRow(book, time.toLocalDate(), zone, time.toLocalTime())
                    val tx = ParsedWeChatTransaction(claimed.amountFen, TransactionType.INCOME, "微信红包", "转账红包")
                    val capture = Capture(tx, CaptureKind.PACKET, evidence.timestamp, accountId = evidence.accountId,
                        verifyFirst = decision == IncomingPacketFlow.Decision.REVIEW, externalId = evidence.externalId)
                    serviceScope.launch { WeChatNotificationListenerService.process(applicationContext, capture, book) }
                }
                return
            }
            if (texts.any(IncomingPacket::isExpired) && (packetWindow || packetText)) {
                clearIncoming()
                IncomingPacketHints.clear(applicationContext, book)
                return
            }
            if (IncomingPacket.isPrompt(texts)) {
                promptAt = now
                if (open) armIncoming(book, now)
                else if (!IncomingPacketHints.recent(book, now)) IncomingPacketHints.show(applicationContext, book)
                return
            }
            if (packetText && texts.any(IncomingPacket::isDeposit) && !texts.any(IncomingPacket::isOutgoing)) {
                if (claimCheck == null) armIncoming(book, now, false)
                return
            }
        }
        if (RedPacketPage.failed(texts) || texts.any { it in setOf("已取消", "支付已取消", "转账失败", "取消成功") }) {
            clearState()
            return
        }
        val success = texts.any { it in successLabels }
        val packetLive = packets.active(book, now)
        if (RedPacketPage.sent(texts) || (success && (packetLive || texts.any { it == "微信红包" }) &&
                texts.none { it == "账单详情" || it == "交易详情" })) {
            stopCheck()
            val result = packets.sent(book, now, RedPacketPage.amount(texts), paymentAccount(texts))
            if (result != null && (packetLive || now - lastEnvelopeAt > 15_000)) capturePacket(result, book)
            return
        }
        if (RedPacketPage.isPayment(texts, packetLive)) {
            stopCheck()
            clearPending()
            packets.payment(book, now, RedPacketPage.amount(texts), paymentAccount(texts) ?: Accounts.WECHAT)
            return
        }
        val receipt = texts.any { it == "微信支付凭证" || it.contains("账单详情") || it == "交易详情" ||
            it == "转账详情" || it == "红包详情" || it == "交易单号" }
        if (receipt) {
            val slips = WeChatReceipts.parse(texts)
            if (slips.isNotEmpty()) {
                val signature = 31 * book.hashCode() + slips.hashCode()
                if (signature != lastCards || now - lastCardsAt > 5_000L) {
                    lastCards = signature
                    lastCardsAt = now
                    val seen = System.currentTimeMillis()
                    serviceScope.launch {
                        try {
                            val result = WeChatReconciliation.visible(applicationContext, book, slips, seen)
                            if (result.repaired > 0) WeChatNotificationListenerService.log("已补全 ${result.repaired} 笔微信商户")
                            if (result.waiting > 0) WeChatNotificationListenerService.log("已找到遗漏的红包，请核对后入账")
                        } catch (cancel: kotlinx.coroutines.CancellationException) {
                            throw cancel
                        } catch (_: Exception) {
                            WeChatNotificationListenerService.log("凭证匹配失败，请用截图核对")
                        }
                    }
                }
                return
            }
            if (texts.count { "账单详情" in it } > 1 || texts.any { it.contains("红包") || it.contains("退款") }) return
        }
        if (!success && !receipt) {
            lastScreen = null
            val name = parsePrePayeeTexts(texts) ?: return
            cachePayee(name, book, paymentAmount(texts)?.second)
            return
        }
        val info = parsePaySuccessTexts(texts) ?: return
        if (info == lastScreen) return
        lastScreen = info
        clearPending()
        val kind = if (success && !receipt && texts.any { it == "完成" || it == "查看交易详情" ||
                it.startsWith("使用") && it.endsWith("支付") }) CaptureKind.SUCCESS else CaptureKind.RECEIPT
        val tx = ParsedWeChatTransaction(info.amountFen, TransactionType.EXPENSE, info.merchant,
            WeChatNotificationParser.inferCategory(TransactionType.EXPENSE, info.merchant, info.merchant))
        val capture = Capture(tx, kind, System.currentTimeMillis(), accountId = paymentAccount(texts) ?: Accounts.WECHAT)
        serviceScope.launch { WeChatNotificationListenerService.process(applicationContext, capture, book) }
    }

    private fun armIncoming(book: Long, now: Long, observedOpen: Boolean = true) {
        if (observedOpen) incoming.open(book, now)
        stopClaimCheck()
        val delayed = Runnable {
            if (enabled() && AppPrefs.getActiveLedgerId(this) == book) {
                IncomingPacketHints.show(applicationContext, book, opened = true)
            }
            claimCheck = null
        }
        claimCheck = delayed
        handler.postDelayed(delayed, 2400)
    }

    private fun stopClaimCheck() {
        claimCheck?.let { handler.removeCallbacks(it) }
        claimCheck = null
    }

    private fun clearIncoming() {
        incoming.clear()
        promptAt = null
        claimMessageWasVisible = false
        stopClaimCheck()
    }

    private fun enabled() = AppPrefs.automationEnabled(this) && WECHAT in AppPrefs.sources(this)

    private fun paymentAccount(lines: List<String>): String? {
        val at = lines.indexOfFirst { it.startsWith("使用") && it.endsWith("支付") ||
            it.startsWith("支付方式") || it.startsWith("付款方式") }
        val method = if (at >= 0) lines.drop(at).take(2).joinToString(" ") else lines.firstOrNull {
            it == "零钱通" || it == "零钱" || it.contains("信用卡") || it.contains("储蓄卡")
        } ?: return null
        return Accounts.fromText(method, Accounts.WECHAT)
    }

    private fun capturePacket(result: PacketResult, book: Long) {
        lastEnvelopeAt = SystemClock.elapsedRealtime()
        val amount = result.fen
        if (amount == null) {
            missingPacket.value = book to System.currentTimeMillis()
            WeChatNotificationListenerService.log("未读到红包金额，可在首页补记")
            return
        }
        missingPacket.value = null
        val capture = Capture(
            ParsedWeChatTransaction(amount, TransactionType.EXPENSE, "微信红包", "转账红包"),
            CaptureKind.PACKET, System.currentTimeMillis(), accountId = result.account, verifyFirst = !result.confirmed
        )
        serviceScope.launch { WeChatNotificationListenerService.process(applicationContext, capture, book) }
    }

    private fun stopCheck() {
        recheck?.let { handler.removeCallbacks(it) }
        recheck = null
    }

    private fun clearState() {
        clearIncoming()
        packets.clear()
        stopCheck()
        clearPending()
        lastScreen = null
    }

    override fun onInterrupt() { clearState() }

    override fun onDestroy() {
        connected.value = false
        clearState()
        serviceScope.cancel()
        super.onDestroy()
    }

    data class PayScreenInfo(val merchant: String, val amountFen: Long) {
        val amount: Double get() = amountFen / 100.0
    }

    private data class Pending(val name: String, val ledgerId: Long, val amount: Long?, val time: Long)

    companion object {
        private const val WECHAT = WeChatNotificationListenerService.WECHAT_PACKAGE
        private val missingPacket = MutableStateFlow<Pair<Long, Long>?>(null)
        val packetHint = missingPacket.asStateFlow()
        fun dismissHint() { missingPacket.value = null }
        private val connected = MutableStateFlow(false)
        val isConnected = connected.asStateFlow()
        private val successLabels = setOf("支付成功", "付款成功", "转账成功", "支付完成", "支付成功，对方已收款")
        private var pending: Pending? = null

        @Synchronized
        private fun cachePayee(name: String, ledgerId: Long, amount: Long?) {
            pending = Pending(name, ledgerId, amount, SystemClock.elapsedRealtime())
        }

        @Synchronized
        fun clearPending() { pending = null }

        @Synchronized
        fun consumePayee(ledgerId: Long, amount: Long): String? {
            val match = pending ?: return null
            pending = null
            if (match.ledgerId != ledgerId || (match.amount != null && match.amount != amount)) return null
            val timeout = if (match.amount == null) 25_000L else 90_000L
            return match.name.takeIf { SystemClock.elapsedRealtime() - match.time in 0..timeout }
        }

        private val PRE_PAY_PREFIX_REGEX = Regex("""^(?:付款给|转账给|向)\s*(.+?)(?:\s*付款)?$""")

        fun parsePrePayeeTexts(texts: List<String>): String? {
            val isPrePayScreen = texts.any {
                it.startsWith("付款给") || it.startsWith("转账给") ||
                    it == "添加备注" || it == "添加付款备注" || it == "添加转账说明" ||
                    it == "请输入支付密码" || it.contains("指纹") || it.contains("面容") ||
                    it == "付款金额" || it == "转账金额" || it == "确认支付" || it == "立即支付" ||
                    (it == "金额" && texts.any { x -> x == "付款" || x == "转账" || x == "支付" })
            }
            if (!isPrePayScreen) return null

            for (t in texts) {
                val m = PRE_PAY_PREFIX_REGEX.find(t)
                if (m != null) {
                    val candidate = m.groupValues[1].trim()
                    if (isValidMerchantCandidate(candidate)) {
                        return candidate
                    }
                }
            }

            for (i in 0 until texts.lastIndex) {
                val t = texts[i]
                if (t == "付款给" || t == "转账给" || t == "收款方") {
                    val next = texts[i + 1].trim()
                    if (isValidMerchantCandidate(next)) {
                        return next
                    }
                }
            }

            val amtLabelIdx = texts.indexOfFirst { it == "付款金额" || it == "转账金额" || it == "金额" }
            if (amtLabelIdx > 0) {
                for (i in (amtLabelIdx - 1) downTo maxOf(0, amtLabelIdx - 4)) {
                    val candidate = texts[i].trim()
                    if (isValidMerchantCandidate(candidate)) {
                        return candidate
                    }
                }
            }

            return null
        }

        private val IGNORE_LABELS = setOf(
            "支付成功", "付款成功", "转账成功", "支付完成", "完成", "确定", "返回",
            "微信支付", "微信支付凭证", "零钱", "零钱通", "银行卡",
            "使用零钱支付", "使用银行卡支付", "使用零钱通支付", "使用亲属卡支付",
            "支付方式", "付款方式", "收款方", "收款商户", "付款方", "交易状态",
            "支付成功，对方已收款", "已支付", "已付款", "当前状态", "支付时间",
            "订单金额", "付款金额", "支付金额", "实付金额", "交易金额", "消费金额",
            "转账金额", "原价", "商品", "交易单号", "商户单号",
            "优惠", "立减", "免费领", "去看看", "立即领取",
            "摇优惠", "支付有礼", "查看详情", "账单详情", "查看账单详情", "开发票",
            "更多服务", "联系商户", "元"
        )

        private fun paymentAmount(texts: List<String>): Pair<Int, Long>? {
            var best: Pair<Int, Long>? = null
            var priority = 0
            for ((index, token) in texts.withIndex()) {
                val previous = texts.getOrNull(index - 1).orEmpty()
                if (listOf("优惠", "立减", "优惠券", "余额", "手续费", "原价", "奖励").any { previous.contains(it) }) continue
                val value = when {
                    token == "¥" || token == "￥" -> texts.getOrNull(index + 1) ?: continue
                    token.startsWith("¥") || token.startsWith("￥") -> token
                    else -> continue
                }
                val amount = Money.parse(value.removeSuffix("元")) ?: continue
                val score = when (previous) {
                    "实付金额", "实际支付", "付款金额", "实付" -> 3
                    "订单金额" -> 1
                    else -> 2
                }
                if (score > priority) {
                    priority = score
                    best = index to amount
                }
            }
            return best?.takeIf { it.second > 0 }
        }

        fun parsePaySuccessTexts(texts: List<String>): PayScreenInfo? {
            val (amountIndex, amount) = paymentAmount(texts) ?: return null
            var merchant: String? = WeChatReceipts.explicitMerchant(texts)

            // 1. Prefer explicit "收款方" / "收款商户" label near the amount
            for (i in maxOf(0, amountIndex - 6)..minOf(texts.lastIndex - 1, amountIndex + 6)) {
                if (merchant == null && (texts[i] == "收款方" || texts[i] == "收款商户")) {
                    val next = texts[i + 1]
                    if (isValidMerchantCandidate(next)) {
                        merchant = next
                        break
                    }
                }
            }

            // 2. Otherwise search upward from the amount (skipping labels like "使用零钱支付" / "订单金额")
            if (merchant == null && amountIndex > 0) {
                for (i in (amountIndex - 1) downTo maxOf(0, amountIndex - 6)) {
                    val candidate = texts[i]
                    if (isValidMerchantCandidate(candidate)) {
                        merchant = candidate
                        break
                    }
                }
            }

            if (merchant == null) return null
            return PayScreenInfo(merchant = merchant, amountFen = amount)
        }

        private fun isValidMerchantCandidate(text: String): Boolean {
            if (text.length < 2 || text.length > 36) return false
            if (text in IGNORE_LABELS || text.startsWith("付款给") || text.startsWith("转账给")) return false
            if (text.startsWith("¥") || text.startsWith("￥")) return false
            if (text.startsWith("使用") && text.endsWith("支付")) return false
            if (text.endsWith("金额") || text.endsWith("详情") || text.endsWith("状态")) return false
            if (text.matches(Regex("""^[\d.,\s元:：\-/]+$"""))) return false
            if (text.contains("优惠") || text.contains("立减") || text.contains("积分") || text.contains("广告") || text.contains("已收款")) return false
            return true
        }
    }
}
