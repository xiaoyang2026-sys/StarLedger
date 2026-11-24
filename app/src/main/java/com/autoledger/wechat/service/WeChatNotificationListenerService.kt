package com.autoledger.wechat.service

import android.app.Notification
import android.content.Context
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.autoledger.wechat.data.LedgerDatabase
import com.autoledger.wechat.data.TransactionEntity
import com.autoledger.wechat.data.TransactionSource
import com.autoledger.wechat.parser.WeChatNotificationParser
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class WeChatNotificationListenerService : NotificationListenerService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        if (sbn.packageName != WECHAT_PACKAGE) return

        val extras = sbn.notification?.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()
            ?: extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()

        serviceScope.launch {
            processWeChatNotification(applicationContext, title, text)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        serviceScope.cancel()
    }

    companion object {
        const val WECHAT_PACKAGE = "com.tencent.mm"
        private const val DEDUP_WINDOW_MS = 15_000L

        suspend fun processWeChatNotification(
            context: Context,
            title: String?,
            text: String?
        ): TransactionEntity? {
            val parsed = WeChatNotificationParser.parse(title, text) ?: return null
            val raw = listOfNotNull(title?.takeIf { it.isNotBlank() }, text?.takeIf { it.isNotBlank() })
                .joinToString(" | ")

            val dao = LedgerDatabase.getInstance(context).transactionDao()
            val now = System.currentTimeMillis()
            val duplicate = dao.findRecentDuplicate(
                type = parsed.type,
                amount = parsed.amount,
                merchant = parsed.merchant,
                rawNotification = raw,
                sinceMillis = now - DEDUP_WINDOW_MS
            )
            if (duplicate != null) return null

            val entity = TransactionEntity(
                amount = parsed.amount,
                type = parsed.type,
                category = parsed.category,
                merchant = parsed.merchant,
                note = parsed.note,
                source = TransactionSource.WECHAT_AUTO,
                rawNotification = raw,
                timestamp = now
            )

            val id = dao.insert(entity)
            val saved = entity.copy(id = id)
            LedgerNotificationHelper.showRecordedNotification(context, saved)
            return saved
        }
    }
}
