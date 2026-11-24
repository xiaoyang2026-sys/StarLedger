package com.autoledger.wechat.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import com.autoledger.wechat.MainActivity
import com.autoledger.wechat.R
import com.autoledger.wechat.data.AppPrefs
import com.autoledger.wechat.data.LedgerDatabase
import com.autoledger.wechat.data.TransactionType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.util.Calendar
import java.util.Locale

class LedgerWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        updateAllWidgets(context, appWidgetManager, appWidgetIds)
    }

    companion object {
        fun requestUpdate(context: Context) {
            val appWidgetManager = AppWidgetManager.getInstance(context)
            val ids = appWidgetManager.getAppWidgetIds(
                ComponentName(context, LedgerWidgetProvider::class.java)
            )
            if (ids.isNotEmpty()) {
                updateAllWidgets(context, appWidgetManager, ids)
            }
        }

        private fun updateAllWidgets(
            context: Context,
            appWidgetManager: AppWidgetManager,
            appWidgetIds: IntArray
        ) {
            val appCtx = context.applicationContext
            CoroutineScope(Dispatchers.IO).launch {
                val db = LedgerDatabase.getInstance(appCtx)
                val ledgerId = AppPrefs.getActiveLedgerId(appCtx)
                val book = db.ledgerBookDao().getById(ledgerId)
                val bookName = book?.name ?: "默认账本"
                val budget = book?.monthlyBudget ?: 0.0

                val cal = Calendar.getInstance()
                val todayStart = Calendar.getInstance().apply {
                    set(Calendar.HOUR_OF_DAY, 0)
                    set(Calendar.MINUTE, 0)
                    set(Calendar.SECOND, 0)
                    set(Calendar.MILLISECOND, 0)
                }.timeInMillis

                cal.set(Calendar.DAY_OF_MONTH, 1)
                cal.set(Calendar.HOUR_OF_DAY, 0)
                cal.set(Calendar.MINUTE, 0)
                cal.set(Calendar.SECOND, 0)
                cal.set(Calendar.MILLISECOND, 0)
                val monthStart = cal.timeInMillis
                cal.add(Calendar.MONTH, 1)
                val monthEnd = cal.timeInMillis

                val monthTxs = db.transactionDao().getByLedgerAndRangeOnce(ledgerId, monthStart, monthEnd)
                val monthExpense = monthTxs.sumOf {
                    when (it.type) {
                        TransactionType.EXPENSE -> it.amount
                        TransactionType.REFUND -> -it.amount
                        else -> 0.0
                    }
                }.coerceAtLeast(0.0)

                val todayExpense = monthTxs.filter { it.timestamp >= todayStart }.sumOf {
                    when (it.type) {
                        TransactionType.EXPENSE -> it.amount
                        TransactionType.REFUND -> -it.amount
                        else -> 0.0
                    }
                }.coerceAtLeast(0.0)

                val views = RemoteViews(appCtx.packageName, R.layout.widget_ledger)
                views.setTextViewText(R.id.widget_title, "微记账 · $bookName")

                if (budget > 0.0) {
                    val remaining = budget - monthExpense
                    if (remaining >= 0.0) {
                        views.setTextViewText(R.id.widget_primary_label, "本月预算剩余")
                        views.setTextViewText(R.id.widget_primary_value, "¥ ${fmt(remaining)}")
                    } else {
                        views.setTextViewText(R.id.widget_primary_label, "本月预算已超支")
                        views.setTextViewText(R.id.widget_primary_value, "-¥ ${fmt(-remaining)}")
                    }
                    views.setTextViewText(
                        R.id.widget_secondary_info,
                        "已花 ¥${fmt(monthExpense)} · 今日 ¥${fmt(todayExpense)}"
                    )
                } else {
                    views.setTextViewText(R.id.widget_primary_label, "本月净支出")
                    views.setTextViewText(R.id.widget_primary_value, "¥ ${fmt(monthExpense)}")
                    views.setTextViewText(
                        R.id.widget_secondary_info,
                        "今日已花 ¥${fmt(todayExpense)} · 点击记账"
                    )
                }

                val launchIntent = Intent(appCtx, MainActivity::class.java)
                val pendingIntent = PendingIntent.getActivity(
                    appCtx,
                    0,
                    launchIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                views.setOnClickPendingIntent(R.id.widget_root, pendingIntent)

                for (id in appWidgetIds) {
                    appWidgetManager.updateAppWidget(id, views)
                }
            }
        }

        private fun fmt(value: Double): String = String.format(Locale.CHINA, "%.2f", value)
    }
}
