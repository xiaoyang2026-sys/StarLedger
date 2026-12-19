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
