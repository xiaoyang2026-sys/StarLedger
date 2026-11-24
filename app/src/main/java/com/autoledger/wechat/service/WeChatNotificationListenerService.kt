package com.autoledger.wechat.service

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.autoledger.wechat.data.AppPrefs
import com.autoledger.wechat.data.LedgerDatabase
import com.autoledger.wechat.data.TransactionEntity
import com.autoledger.wechat.data.TransactionSource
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
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class NotificationLogEntry(
    val time: String,
    val pkg: String,
    val title: String,
    val content: String,
    val status: String
)

class WeChatNotificationListenerService : NotificationListenerService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onListenerConnected() {
        super.onListenerConnected()
        _isConnected.value = true
        appendLog("system", "监听服务已连接", "onListenerConnected", "运行中")
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        _isConnected.value = false
        appendLog("system", "监听服务断开", "onListenerDisconnected", "等待重连")
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        val pkg = sbn.packageName ?: return
        if (pkg == applicationContext.packageName) return
        val notification = sbn.notification ?: return
        val extras = notification.extras ?: Bundle.EMPTY

        val titleParts = linkedSetOf<String>()
        val contentParts = linkedSetOf<String>()

        extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let {
            titleParts.add(it)
        }
        extras.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let {
            titleParts.add(it)
        }

        extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let {
            contentParts.add(it)
        }
        extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let {
            contentParts.add(it)
        }
        extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let {
            contentParts.add(it)
        }
        extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)?.forEach { line ->
            line?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { contentParts.add(it) }
        }

        // Extract MessagingStyle messages (used by modern WeChat conversation notifications)
        @Suppress("DEPRECATION")
        val rawMessages = extras.getParcelableArray(Notification.EXTRA_MESSAGES)
        rawMessages?.forEach { item ->
            val bundle = item as? Bundle ?: return@forEach
            val msgText = bundle.getCharSequence("text")?.toString()?.trim()
            if (!msgText.isNullOrEmpty()) {
                contentParts.add(msgText)
            }
            val sender = bundle.getCharSequence("sender")?.toString()?.trim()
            if (!sender.isNullOrEmpty()) {
                titleParts.add(sender)
            }
        }

        notification.tickerText?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let {
            contentParts.add(it)
        }

        val title = titleParts.joinToString(" ")
        val content = contentParts.joinToString(" ")
        val combined = "$title $content"

        val isWeChatPkg = pkg == WECHAT_PACKAGE
        val looksLikeWeChatPay = combined.contains("微信支付") || combined.contains("微信收款助手")
        if (!isWeChatPkg && !looksLikeWeChatPay) return

        serviceScope.launch {
            val saved = processWeChatNotification(applicationContext, title, content, pkg)
            if (saved == null) {
                appendLog(pkg, title, content, "已忽略（非支付或15秒内去重）")
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        _isConnected.value = false
        serviceScope.cancel()
    }

    companion object {
        const val WECHAT_PACKAGE = "com.tencent.mm"
        private const val DEDUP_WINDOW_MS = 15_000L

        private val _isConnected = MutableStateFlow(false)
        val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

        private val _recentLogs = MutableStateFlow<List<NotificationLogEntry>>(emptyList())
        val recentLogs: StateFlow<List<NotificationLogEntry>> = _recentLogs.asStateFlow()

        fun triggerRebind(context: Context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                runCatching {
                    requestRebind(ComponentName(context, WeChatNotificationListenerService::class.java))
                }
            }
        }

        fun appendExternalLog(pkg: String, title: String, content: String, status: String) {
            appendLog(pkg, title, content, status)
        }

        private fun appendLog(pkg: String, title: String, content: String, status: String) {
            val time = SimpleDateFormat("HH:mm:ss", Locale.CHINA).format(Date())
            val entry = NotificationLogEntry(
                time = time,
                pkg = pkg,
                title = title.ifBlank { "(空)" },
                content = content.ifBlank { "(空)" },
                status = status
            )
            _recentLogs.value = (listOf(entry) + _recentLogs.value).take(20)
        }

        suspend fun processWeChatNotification(
            context: Context,
            title: String?,
            text: String?,
            pkg: String = WECHAT_PACKAGE
        ): TransactionEntity? {
            val parsed = WeChatNotificationParser.parse(title, text) ?: return null
            val raw = listOfNotNull(title?.takeIf { it.isNotBlank() }, text?.takeIf { it.isNotBlank() })
                .joinToString(" | ")

            val db = LedgerDatabase.getInstance(context)
            val dao = db.transactionDao()
            val now = System.currentTimeMillis()
            val duplicate = dao.findRecentDuplicate(
                type = parsed.type,
                amount = parsed.amount,
                merchant = parsed.merchant,
                rawNotification = raw,
                sinceMillis = now - DEDUP_WINDOW_MS
            ) ?: dao.findRecentByAmount(
                type = parsed.type,
                amount = parsed.amount,
                sinceMillis = now - DEDUP_WINDOW_MS
            )
            if (duplicate != null) return null

            val finalMerchant = if (parsed.merchant == "微信支付" || parsed.merchant.isBlank()) {
                WeChatPayAccessibilityService.consumeRecentPendingPayee() ?: parsed.merchant
            } else {
                parsed.merchant
            }

            val learnedCategory = db.merchantRuleDao().findByMerchant(finalMerchant)?.category
            val inferredCategory = if (finalMerchant != parsed.merchant) {
                WeChatNotificationParser.inferCategory(parsed.type, finalMerchant, finalMerchant)
            } else {
                parsed.category
            }
            val finalCategory = learnedCategory ?: inferredCategory
            val finalNote = if (finalMerchant != "微信支付" && finalMerchant != "微信收款") "" else parsed.note
            val activeLedgerId = AppPrefs.getActiveLedgerId(context)

            val entity = TransactionEntity(
                amount = parsed.amount,
                type = parsed.type,
                category = finalCategory,
                merchant = finalMerchant,
                note = finalNote,
                source = TransactionSource.WECHAT_AUTO,
                rawNotification = raw,
                timestamp = now,
                ledgerId = activeLedgerId
            )

            val id = dao.insert(entity)
            val saved = entity.copy(id = id)
            LedgerNotificationHelper.showRecordedNotification(context, saved)
            LedgerWidgetProvider.requestUpdate(context)
            appendLog(
                pkg = pkg,
                title = title.orEmpty(),
                content = text.orEmpty(),
                status = "已入账 ¥${String.format(Locale.CHINA, "%.2f", saved.amount)} (${saved.category})"
            )
            return saved
        }
    }
}
