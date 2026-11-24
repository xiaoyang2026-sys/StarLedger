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
import com.autoledger.wechat.data.TransactionEntity
import com.autoledger.wechat.data.TransactionType
import java.util.Locale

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
            description = "微信支付自动入账后的轻提示通知，点击可快速修改分类或备注"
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

        val sign = when (transaction.type) {
            TransactionType.INCOME -> "+"
            TransactionType.REFUND -> "退+"
            else -> "-"
        }
        val formattedAmount = String.format(Locale.CHINA, "%.2f", transaction.amount)
        val title = if (transaction.type == TransactionType.REFUND) {
            "已自动冲抵退款 · ${transaction.category}"
        } else {
            "已自动记账 · ${transaction.category}"
        }
        val body = "${sign}¥$formattedAmount · ${transaction.merchant}（点击修改）"

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(body)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .build()

        NotificationManagerCompat.from(context).notify(
            (System.currentTimeMillis() % Int.MAX_VALUE).toInt(),
            notification
        )
    }
}
