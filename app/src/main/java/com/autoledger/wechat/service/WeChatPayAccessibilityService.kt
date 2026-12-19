package com.autoledger.wechat.service

import android.accessibilityservice.AccessibilityService
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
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
        WeChatNotificationListenerService.log("微信商户识别已连接")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.packageName?.toString() != WeChatNotificationListenerService.WECHAT_PACKAGE) return
        if (!AppPrefs.automationEnabled(this) || WeChatNotificationListenerService.WECHAT_PACKAGE !in AppPrefs.sources(this)) return
        val ledgerId = AppPrefs.getActiveLedgerId(this)
        // Do not splice amounts and names from different windows.
        val roots = runCatching { windows.mapNotNull { it.root } }.getOrDefault(emptyList())
            .ifEmpty { listOfNotNull(rootInActiveWindow) }
        for (root in roots) {
            if (root.packageName?.toString() != WeChatNotificationListenerService.WECHAT_PACKAGE) continue
            val texts = mutableListOf<String>()
            runCatching { collectTexts(root, texts, 0, 320) }.getOrNull() ?: continue
            if (texts.any { it in listOf("支付失败", "付款失败", "已取消", "交易关闭", "转账失败", "支付已取消") }) {
                clearPending()
                continue
            }
            val receipt = texts.any { it in listOf("微信支付凭证", "账单详情", "交易详情", "转账详情") }
            val success = texts.any { it in successLabels }
            if (!success && !receipt) {
                val payee = parsePrePayeeTexts(texts) ?: continue
                cachePayee(payee, ledgerId, paymentAmount(texts)?.second)
                continue
            }
            val info = parsePaySuccessTexts(texts) ?: continue
            if (info == lastScreen) return
            lastScreen = info
            clearPending()
            val kind = if (success && !receipt && texts.any { it == "完成" || it == "查看交易详情" ||
                    it.startsWith("使用") && it.endsWith("支付") }) CaptureKind.SUCCESS else CaptureKind.RECEIPT
            val tx = ParsedWeChatTransaction(
                info.amountFen, TransactionType.EXPENSE, info.merchant,
                WeChatNotificationParser.inferCategory(TransactionType.EXPENSE, info.merchant, info.merchant)
            )
            val capture = Capture(tx, kind, System.currentTimeMillis())
            serviceScope.launch { WeChatNotificationListenerService.process(applicationContext, capture, ledgerId) }
            return
        }
        lastScreen = null
    }

    override fun onInterrupt() { clearPending() }

    override fun onDestroy() {
        connected.value = false
        clearPending()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun collectTexts(node: AccessibilityNodeInfo, out: MutableList<String>, depth: Int, budget: Int): Int {
        if (node.isPassword || depth > 24 || budget <= 0) return 0
        val value = if (node.isEditable) null else node.text?.takeIf { it.isNotBlank() } ?: node.contentDescription
        if (value != null && value.length in 1..64) out.add(value.toString().trim())
        var used = 1
        for (i in 0 until minOf(node.childCount, budget)) {
            if (used >= budget) break
            val child = node.getChild(i) ?: continue
            used += collectTexts(child, out, depth + 1, budget - used)
        }
        return used
    }

    data class PayScreenInfo(val merchant: String, val amountFen: Long) {
        val amount: Double get() = amountFen / 100.0
    }

    private data class Pending(val name: String, val ledgerId: Long, val amount: Long?, val time: Long)

    companion object {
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
            var merchant: String? = null

            // 1. Prefer explicit "收款方" / "收款商户" label near the amount
            for (i in maxOf(0, amountIndex - 6)..minOf(texts.lastIndex - 1, amountIndex + 6)) {
                if (texts[i] == "收款方" || texts[i] == "收款商户") {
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
