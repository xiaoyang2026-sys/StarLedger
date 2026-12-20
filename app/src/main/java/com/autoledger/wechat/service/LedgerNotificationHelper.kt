package com.autoledger.wechat.service

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.autoledger.wechat.MainActivity
import com.autoledger.wechat.R
import com.autoledger.wechat.data.AppPrefs
import com.autoledger.wechat.data.Money
import com.autoledger.wechat.data.TransactionEntity
import com.autoledger.wechat.data.TransactionType

object LedgerNotificationHelper {
    const val CHANNEL_ID = "auto_ledger_channel"
    const val EXTRA_EDIT_TRANSACTION_ID = "extra_edit_transaction_id"

    fun ensureChannel(context: Context) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID,
            "自动记账提醒",
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = "收到交易后的轻提示，点按可核对分类和金额"
        }
        manager.createNotificationChannel(channel)
    }

    private const val PACKET_HINT = -3201

    fun dismissPacketHint(context: Context) {
        context.getSystemService(NotificationManager::class.java).cancel(PACKET_HINT)
    }

    fun showPacketHint(context: Context, opened: Boolean) {
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(
                context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return
        ensureChannel(context)
        val hidden = AppPrefs.isPrivate(context)
        val title = when {
            hidden -> "微记账提醒"
            opened -> "红包金额还未显示"
            else -> "收到微信红包"
        }
        val text = when {
            hidden -> "打开应用核对收支"
            opened -> "请停留在显示本人金额的红包详情，或到首页补记"
            else -> "请在微信拆开，显示本人到账金额后再记收入"
        }
        val action = PendingIntent.getActivity(context, PACKET_HINT, Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val notice = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification).setContentTitle(title).setContentText(text)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE).setOnlyAlertOnce(true)
            .setSilent(true).setTimeoutAfter(180_000L).setAutoCancel(true).setContentIntent(action).build()
        try {
            NotificationManagerCompat.from(context).notify(PACKET_HINT, notice)
        } catch (_: SecurityException) {
            // The in-app reminder remains usable without system notification access.
        }
    }

    fun showRecordedNotification(context: Context, transaction: TransactionEntity) {
        ensureChannel(context)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return
        }

        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_EDIT_TRANSACTION_ID, transaction.id)
        }

        val pendingIntent = PendingIntent.getActivity(
            context,
            transaction.id.toInt(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val hidden = AppPrefs.isPrivate(context)
        val title = when {
            transaction.pending -> "有一笔资金变动待确认"
            hidden -> "已记录一笔交易"
            else -> "已记${TransactionType.labels[transaction.type]} · ${transaction.category}"
        }
        val body = if (hidden) "打开微记账查看详情" else
            "${transaction.merchant} · ¥${Money.format(transaction.amountFen)}"

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(body)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setOnlyAlertOnce(true)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .build()

        try {
            NotificationManagerCompat.from(context).notify(transaction.id.toInt(), notification)
        } catch (_: SecurityException) {
            // The notification permission can be revoked between checking it and posting.
        }
    }
}
