package com.autoledger.wechat.service

import android.app.Notification
import android.app.Person
import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.autoledger.wechat.data.Accounts
import com.autoledger.wechat.data.AppPrefs
import com.autoledger.wechat.data.TransactionSource
import com.autoledger.wechat.parser.PaymentParser
import com.autoledger.wechat.parser.IncomingPacket
import com.autoledger.wechat.data.TransactionType
import com.autoledger.wechat.parser.WeChatNotificationParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.LocalTime
import java.time.format.DateTimeFormatter

data class NotificationLogEntry(val time: String, val status: String)

class WeChatNotificationListenerService : NotificationListenerService() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onListenerConnected() {
        super.onListenerConnected()
        connected.value = true
        log("支付通知服务已连接")
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        connected.value = false
        log("通知服务等待系统重连")
    }

    @Suppress("DEPRECATION")
    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val pkg = sbn?.packageName ?: return
        if (!AppPrefs.automationEnabled(this) || pkg !in AppPrefs.sources(this)) return
        val notification = sbn.notification ?: return
        val summary = notification.flags and Notification.FLAG_GROUP_SUMMARY != 0
        if (summary && pkg != WECHAT_PACKAGE) return
        val extras = notification.extras ?: return
        // MessagingStyle includes older messages. Treat only the newest sender and body as one unit.
        val message = extras.getParcelableArray(Notification.EXTRA_MESSAGES)?.lastOrNull() as? Bundle
        val person = if (Build.VERSION.SDK_INT >= 28) message?.getParcelable<Person>("sender_person")?.name else null
        val title = person ?: message?.getCharSequence("sender") ?: extras.getCharSequence(Notification.EXTRA_TITLE)
            ?: extras.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)
        val body = if (message != null) message.getCharSequence("text") else
            extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)?.lastOrNull()
                ?: extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.takeIf { it.isNotBlank() }
                ?: extras.getCharSequence(Notification.EXTRA_TEXT) ?: notification.tickerText
        val sentAt = message?.getLong("time")?.takeIf { it > 0 }
            ?: notification.`when`.takeIf { it > 0 } ?: sbn.postTime
        val ledgerId = AppPrefs.getActiveLedgerId(this)
        val postedAt = sbn.postTime
        val noticeId = "$pkg:${sbn.id}:$sentAt"
        val sender = title?.toString()
        val text = body?.toString()
        if (text.isNullOrBlank() || redacted.containsMatchIn(text)) {
            if (pkg != WECHAT_PACKAGE || text?.let(redacted::containsMatchIn) == true) {
                log("系统未显示通知详情，可手动补记或导入账单")
            }
            return
        }
        if (pkg == WECHAT_PACKAGE && IncomingPacket.isInvitation(text)) {
            IncomingPacketHints.show(applicationContext, ledgerId, notice = noticeId)
            return
        }
        // A group summary can signal an invitation. Never book the money shown in a summary.
        if (summary) return
        serviceScope.launch {
            val source = when (pkg) {
                WECHAT_PACKAGE -> TransactionSource.WECHAT_AUTO
                PaymentParser.ALIPAY -> TransactionSource.ALIPAY_AUTO
                else -> TransactionSource.BANK_AUTO
            }
            val account = Accounts.fromText(text, when (source) {
                TransactionSource.WECHAT_AUTO -> Accounts.WECHAT
                TransactionSource.ALIPAY_AUTO -> Accounts.ALIPAY
                else -> Accounts.BANK
            })
            val tx = (if (pkg == WECHAT_PACKAGE) WeChatNotificationParser.parse(sender, text)
                else PaymentParser.parse(sender, text, pkg == PaymentParser.ALIPAY))
            if (tx == null) {
                if (pkg != WECHAT_PACKAGE) {
                    log(if (text.none { it.isDigit() }) "未读到交易金额，请检查通知是否显示详情"
                        else "未识别为已完成的人民币交易，已跳过")
                }
                return@launch
            }
            val merchant = if (pkg == WECHAT_PACKAGE && tx.type == TransactionType.EXPENSE) {
                val pending = WeChatPayAccessibilityService.consumePayee(ledgerId, tx.amountFen)
                if (tx.merchant == "微信支付") pending else null
            } else null
            val payment = if (merchant == null) tx else tx.copy(
                merchant = merchant,
                category = WeChatNotificationParser.inferCategory(tx.type, merchant, merchant)
            )
            process(applicationContext, Capture(payment, CaptureKind.NOTICE, postedAt, noticeId, source, account, pkg), ledgerId)
        }
    }

    override fun onDestroy() {
        connected.value = false
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        const val WECHAT_PACKAGE = "com.tencent.mm"
        private val redacted = Regex(
            """sensitive notification content hidden|sensitive content hidden|notification content hidden|内容已隐藏|已隐藏.*内容|通知内容.*隐藏|敏感信息已隐藏|收到一条新消息""",
            RegexOption.IGNORE_CASE
        )
        private val connected = MutableStateFlow(false)
        val isConnected = connected.asStateFlow()
        private val logs = MutableStateFlow<List<NotificationLogEntry>>(emptyList())
        val recentLogs = logs.asStateFlow()
        private val timeFormat = DateTimeFormatter.ofPattern("HH:mm:ss")

        fun triggerRebind(context: Context) {
            runCatching { requestRebind(ComponentName(context, WeChatNotificationListenerService::class.java)) }
                .onFailure { log("重新连接失败，请检查通知读取权限") }
        }

        fun log(status: String) {
            val entry = NotificationLogEntry(LocalTime.now().format(timeFormat), status)
            logs.update { (listOf(entry) + it).take(20) }
        }

        fun clearLogs() { logs.value = emptyList() }

        suspend fun process(context: Context, capture: Capture, ledgerId: Long) {
            try {
                val saved = AutoRecorder.record(context, capture, ledgerId)
                if (saved != null && saved.type == TransactionType.INCOME && saved.merchant == "微信红包") {
                    IncomingPacketHints.clear(context, ledgerId, recorded = true)
                }
                when {
                    saved == null -> log("已忽略重复或无法配对的记录")
                    saved.pending -> log("发现资金变动，等待确认")
                    saved.merchant == "微信红包" && saved.type == TransactionType.INCOME -> log("已记录领取的微信红包")
                    saved.needsReview -> log("已记账，待核对商户或分类")
                    saved.screenMatched && saved.noticeId != null -> log("已合并微信通知和支付页面")
                    else -> log("支付通知已记账")
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                log("入账遇到错误，请核对最近的交易")
            }
        }
    }
}
