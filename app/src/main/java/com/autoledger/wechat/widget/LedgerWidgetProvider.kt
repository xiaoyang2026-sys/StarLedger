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
import com.autoledger.wechat.data.Money
import com.autoledger.wechat.ui.startMillis
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.LocalDate
import java.time.YearMonth

class LedgerWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val result = goAsync()
        scope.launch {
            try {
                refresh(context.applicationContext, manager, ids)
            } finally {
                result.finish()
            }
        }
    }

    companion object {
        const val QUICK_ADD = "com.autoledger.wechat.QUICK_ADD"
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private val updates = Mutex()

        fun requestUpdate(context: Context) {
            val app = context.applicationContext
            val manager = AppWidgetManager.getInstance(app)
            val ids = manager.getAppWidgetIds(ComponentName(app, LedgerWidgetProvider::class.java))
            if (ids.isNotEmpty()) scope.launch { refresh(app, manager, ids) }
        }

        private suspend fun refresh(context: Context, manager: AppWidgetManager, ids: IntArray) = updates.withLock {
            val views = RemoteViews(context.packageName, R.layout.widget_ledger)
            val db = LedgerDatabase.getInstance(context)
            val book = db.ledgerBookDao().getById(AppPrefs.getActiveLedgerId(context)) ?: return@withLock
            val date = LocalDate.now()
            val month = YearMonth.from(date)
            val dao = db.transactionDao()
            val monthNet = dao.totals(book.id, month.startMillis(), month.plusMonths(1).startMillis()).net
            val today = dao.totals(book.id, date.startMillis(), date.plusDays(1).startMillis()).net
            val hidden = AppPrefs.isPrivate(context)
            val remaining = book.budgetFen - monthNet
            val label = when {
                hidden -> "已隐藏金额"
                book.budgetFen == 0L -> "本月净支出"
                remaining < 0 -> "本月超出预算"
                else -> "本月剩余预算"
            }
            val amount = if (book.budgetFen == 0L) monthNet else kotlin.math.abs(remaining)
            views.setTextViewText(R.id.widget_title, if (hidden) "微记账" else "微记账 · ${book.name}")
            views.setTextViewText(R.id.widget_primary_label, label)
            views.setTextViewText(R.id.widget_primary_value, if (hidden) "••••••" else "¥ ${Money.format(amount)}")
            views.setTextViewText(
                R.id.widget_secondary_info,
                if (hidden) "点按快速记账" else "今日净支出 ¥${Money.format(today)}  ·  ＋记一笔"
            )
            val intent = Intent(context, MainActivity::class.java).apply {
                action = QUICK_ADD
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            views.setOnClickPendingIntent(
                R.id.widget_root, PendingIntent.getActivity(
                    context, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
            )
            manager.updateAppWidget(ids, views)
        }
    }
}
