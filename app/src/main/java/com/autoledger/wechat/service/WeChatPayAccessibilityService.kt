package com.autoledger.wechat.service

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.autoledger.wechat.data.AppPrefs
import com.autoledger.wechat.data.LedgerDatabase
import com.autoledger.wechat.data.TransactionEntity
import com.autoledger.wechat.data.TransactionSource
import com.autoledger.wechat.data.TransactionType
import com.autoledger.wechat.parser.WeChatNotificationParser
import com.autoledger.wechat.widget.LedgerWidgetProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlin.math.roundToLong

class WeChatPayAccessibilityService : AccessibilityService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var lastCapturedKey: String = ""
    private var lastCapturedTime: Long = 0L
    private var lastDebugLogTime: Long = 0L

    override fun onServiceConnected() {
        super.onServiceConnected()
        _isConnected.value = true
        WeChatNotificationListenerService.appendExternalLog(
            "accessibility",
            "无障碍服务已连接",
            "微信收款商户识别已就绪",
            "运行中"
        )
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        if (event.packageName?.toString() != WECHAT_PACKAGE) return

        val texts = mutableListOf<String>()
        // Scan all interactive WeChat windows (captures payment bottom sheets & dialogs too)
        val allWindows = runCatching { windows }.getOrNull().orEmpty()
        var scannedAny = false
        for (win in allWindows) {
            val winRoot = win.root ?: continue
            if (winRoot.packageName?.toString() == WECHAT_PACKAGE) {
                collectTexts(winRoot, texts, 0)
                scannedAny = true
            }
        }
        if (!scannedAny) {
            rootInActiveWindow?.let { collectTexts(it, texts, 0) }
        }

        if (texts.isEmpty()) return

        // 1. Pre-payment screen detection (QR code scan, transfer input, password dialog)
        val prePayee = parsePrePayeeTexts(texts)
        if (prePayee != null) {
            val now = System.currentTimeMillis()
            if (prePayee != pendingPayeeName || now - pendingPayeeTime > 5_000L) {
                pendingPayeeName = prePayee
                pendingPayeeTime = now
                WeChatNotificationListenerService.appendExternalLog(
                    "accessibility",
                    "预缓存收款人: $prePayee",
                    "扫码/转账输入页已捕获，等待付款通知配对",
                    "已预缓存"
                )
            }
        }

        // 2. Inspect WeChat "支付成功" / "转账成功" / "微信支付凭证" screens
        val isPaySuccessScreen = texts.any {
            it == "支付成功" || it == "付款成功" || it == "转账成功" || it == "支付完成" ||
                it == "微信支付凭证" || it.contains("支付成功，对方已收款") ||
                it.contains("使用零钱支付") || it.contains("使用银行卡支付") ||
                it == "查看交易详情" || it == "账单详情"
        }
        if (!isPaySuccessScreen) {
            // Log payment-related screens that didn't match so we can diagnose any special WeChat UI
            val now = System.currentTimeMillis()
            val looksLikePayUi = prePayee == null && texts.any {
                it.contains("付款") || it.contains("支付") || it.contains("转账") || it.contains("¥") || it.contains("￥")
            }
            if (looksLikePayUi && now - lastDebugLogTime > 6_000L) {
                lastDebugLogTime = now
                WeChatNotificationListenerService.appendExternalLog(
                    "accessibility",
                    "无障碍扫到微信支付相关页",
                    texts.take(16).joinToString(" | ").take(180),
                    "诊断日志"
                )
            }
            return
        }

        val parsed = parsePaySuccessTexts(texts)
        if (parsed == null) {
            WeChatNotificationListenerService.appendExternalLog(
                "accessibility",
                "无障碍检测到支付页但未解析出商户",
                texts.takeLast(12).joinToString(" | ").take(180),
                "未匹配"
            )
            return
        }
        val now = System.currentTimeMillis()
        val key = "${parsed.merchant}_${parsed.amount}"
        if (key == lastCapturedKey && now - lastCapturedTime < 20_000L) return

        lastCapturedKey = key
        lastCapturedTime = now

        WeChatNotificationListenerService.appendExternalLog(
            "accessibility",
            "无障碍识别到商户: ${parsed.merchant}",
            "金额 ¥${parsed.amount} | 原文: ${texts.takeLast(10).joinToString(" / ").take(120)}",
            "尝试补全商户"
        )

        serviceScope.launch {
            val direct = texts.any { it == "支付成功" || it == "付款成功" || it == "转账成功" || it == "支付完成" } &&
                texts.none { it == "微信支付凭证" || it == "账单详情" }
            mergeOrInsertMerchant(parsed.merchant, parsed.amount, direct)
        }
    }

    override fun onInterrupt() {
        // No-op
    }

    override fun onDestroy() {
        super.onDestroy()
        _isConnected.value = false
        serviceScope.cancel()
    }

    private fun collectTexts(node: AccessibilityNodeInfo?, out: MutableList<String>, depth: Int) {
        if (node == null || depth > 24 || out.size > 250) return
        val text = node.text?.toString()?.trim()
        if (!text.isNullOrEmpty()) {
            out.add(text)
        } else {
            val desc = node.contentDescription?.toString()?.trim()
            if (!desc.isNullOrEmpty() && desc.length <= 40) {
                out.add(desc)
            }
        }
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            collectTexts(child, out, depth + 1)
        }
    }

    private suspend fun mergeOrInsertMerchant(merchant: String, amount: Double, direct: Boolean) {
        val db = LedgerDatabase.getInstance(applicationContext)
        val dao = db.transactionDao()
        val now = System.currentTimeMillis()
        val activeLedgerId = AppPrefs.getActiveLedgerId(applicationContext)
        val recent = dao.findRecentByAmount(
            ledgerId = activeLedgerId,
            type = TransactionType.EXPENSE,
            amount = amount,
            sinceMillis = now - 300_000L
        )
        val learnedCategory = db.merchantRuleDao().findByMerchant(merchant)?.category
        val newCategory = learnedCategory ?: WeChatNotificationParser.inferCategory(
            type = TransactionType.EXPENSE,
            merchant = merchant,
            text = merchant
        )

        if (recent != null && (recent.merchant == merchant || recent.merchant in listOf("微信支付", "订单金额", ""))) {
            val isGenericMerchant = recent.merchant == "微信支付" ||
                recent.merchant == "订单金额" ||
                recent.merchant.isBlank()
            if (isGenericMerchant) {
                val cleanedNote = if (recent.note.startsWith("已支付") || recent.note.contains("微信支付:")) {
                    ""
                } else {
                    recent.note
                }
                val updated = recent.copy(
                    merchant = merchant,
                    category = learnedCategory ?: if (recent.category == "其他") newCategory else recent.category,
                    note = cleanedNote
                )
                dao.update(updated)
                LedgerNotificationHelper.showRecordedNotification(applicationContext, updated)
                LedgerWidgetProvider.requestUpdate(applicationContext)
            }
        } else if (direct) {
            val entity = TransactionEntity(
                amount = amount,
                type = TransactionType.EXPENSE,
                category = newCategory,
                merchant = merchant,
                note = "",
                source = TransactionSource.WECHAT_AUTO,
                rawNotification = "支付成功页识别 | $merchant ¥$amount",
                timestamp = now,
                ledgerId = activeLedgerId
            )
            val id = dao.insert(entity)
            LedgerNotificationHelper.showRecordedNotification(applicationContext, entity.copy(id = id))
            LedgerWidgetProvider.requestUpdate(applicationContext)
        }
    }

    data class PayScreenInfo(val merchant: String, val amount: Double)

    companion object {
        const val WECHAT_PACKAGE = "com.tencent.mm"

        private val _isConnected = MutableStateFlow(false)
        val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

        @Volatile
        private var pendingPayeeName: String? = null

        @Volatile
        private var pendingPayeeTime: Long = 0L

        fun consumeRecentPendingPayee(maxAgeMs: Long = 90_000L): String? {
            val name = pendingPayeeName ?: return null
            if (System.currentTimeMillis() - pendingPayeeTime <= maxAgeMs) {
                pendingPayeeName = null
                return name
            }
            return null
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

            // Pattern A: "付款给 帅哥他妈" or "转账给 帅哥他妈" in one node
            for (t in texts) {
                val m = PRE_PAY_PREFIX_REGEX.find(t)
                if (m != null) {
                    val candidate = m.groupValues[1].trim()
                    if (isValidMerchantCandidate(candidate)) {
                        return candidate
                    }
                }
            }

            // Pattern B: "付款给" / "转账给" followed by the payee name in the next node
            for (i in 0 until texts.lastIndex) {
                val t = texts[i]
                if (t == "付款给" || t == "转账给" || t == "收款方") {
                    val next = texts[i + 1].trim()
                    if (isValidMerchantCandidate(next)) {
                        return next
                    }
                }
            }

            // Pattern C: Name right above "付款金额" / "转账金额"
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
            "支付成功", "付款成功", "转账成功", "完成", "确定", "返回",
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

        private val AMOUNT_PURE_REGEX = Regex("""^[¥￥]?\s*(\d{1,3}(?:,\d{3})*(?:\.\d{1,2})?|\d+(?:\.\d{1,2})?)$""")

        fun parsePaySuccessTexts(texts: List<String>): PayScreenInfo? {
            var amount: Double? = null
            var amountIndex = -1

            // Find the last prominent payment amount on screen (closest to the latest card)
            for (i in texts.indices.reversed()) {
                val t = texts[i]
                if ((t.startsWith("¥") || t.startsWith("￥")) && t.length > 1) {
                    val m = AMOUNT_PURE_REGEX.find(t)
                    val v = m?.groupValues?.get(1)?.replace(",", "")?.toDoubleOrNull()
                    if (v != null && v > 0.0) {
                        amount = (v * 100.0).roundToLong() / 100.0
                        amountIndex = i
                        break
                    }
                } else if ((t == "¥" || t == "￥") && i + 1 < texts.size) {
                    val v = texts[i + 1].replace(",", "").toDoubleOrNull()
                    if (v != null && v > 0.0) {
                        amount = (v * 100.0).roundToLong() / 100.0
                        amountIndex = i
                        break
                    }
                }
            }

            if (amount == null) return null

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
            return PayScreenInfo(merchant = merchant, amount = amount)
        }

        private fun isValidMerchantCandidate(text: String): Boolean {
            if (text.length < 2 || text.length > 36) return false
            if (text in IGNORE_LABELS) return false
            if (text.startsWith("¥") || text.startsWith("￥")) return false
            if (text.startsWith("使用") && text.endsWith("支付")) return false
            if (text.endsWith("金额") || text.endsWith("详情") || text.endsWith("状态")) return false
            if (text.matches(Regex("""^[\d.,\s元:：\-/]+$"""))) return false
            if (text.contains("优惠") || text.contains("立减") || text.contains("积分") || text.contains("广告") || text.contains("已收款")) return false
            return true
        }
    }
}
