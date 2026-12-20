package com.autoledger.wechat.service

import android.content.Context
import android.os.SystemClock
import com.autoledger.wechat.data.AppPrefs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Signal only. Does not save the sender, chat preview, greeting or balance. */
object IncomingPacketHints {
    data class Hint(val ledger: Long, val time: Long, val opened: Boolean)
    private val hint = MutableStateFlow<Hint?>(null)
    val current = hint.asStateFlow()
    private var lastNotice: String? = null
    private var lastHintAt: Long? = null
    private var lastReceiptAt: Long? = null

    fun recent(book: Long, now: Long = SystemClock.elapsedRealtime()): Boolean {
        val current = hint.value ?: return false
        return current.ledger == book && now - current.time in 0L..180_000L
    }

    @Synchronized
    fun show(context: Context, book: Long, opened: Boolean = false, notice: String? = null) {
        if (notice != null && notice == lastNotice) return
        val now = SystemClock.elapsedRealtime()
        if (notice != null) lastNotice = notice
        if (!AppPrefs.automationEnabled(context) || AppPrefs.getActiveLedgerId(context) != book ||
            WeChatNotificationListenerService.WECHAT_PACKAGE !in AppPrefs.sources(context)) return
        if (lastReceiptAt?.let { now - it in 0L..3_000L } == true) return
        val same = hint.value?.let { it.ledger == book && it.opened == opened } == true
        if (same && lastHintAt?.let { now - it in 0L..10_000L } == true) return
        hint.value = Hint(book, now, opened)
        lastHintAt = now
        WeChatNotificationListenerService.log(if (opened) "已打开红包，等待显示本人领取金额" else "发现收到的红包，领取后再记收入")
        if (AppPrefs.packetReminder(context)) LedgerNotificationHelper.showPacketHint(context, opened)
    }

    @Synchronized
    fun clear(context: Context, book: Long? = null, recorded: Boolean = false) {
        if (book != null && hint.value?.ledger?.let { it != book } == true) return
        if (recorded) lastReceiptAt = SystemClock.elapsedRealtime()
        hint.value = null
        LedgerNotificationHelper.dismissPacketHint(context)
    }
}
