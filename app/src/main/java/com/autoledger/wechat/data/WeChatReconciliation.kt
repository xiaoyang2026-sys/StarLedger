package com.autoledger.wechat.data

import android.content.Context
import androidx.room.withTransaction
import com.autoledger.wechat.parser.WeChatNotificationParser
import com.autoledger.wechat.parser.WeChatSlip
import com.autoledger.wechat.service.WeChatNotificationListenerService
import com.autoledger.wechat.widget.LedgerWidgetProvider
import java.time.Instant
import java.time.ZoneId
import kotlin.math.abs

data class MerchantRepair(val old: TransactionEntity, val changed: TransactionEntity, val from: TransactionEntity)
data class ReceiptResult(val repaired: Int, val waiting: Int)

object WeChatReconciliation {
    fun repair(old: TransactionEntity, evidence: TransactionEntity): MerchantRepair? {
        if (old.ledgerId != evidence.ledgerId || old.source != TransactionSource.WECHAT_AUTO ||
            evidence.source != TransactionSource.WECHAT_FILE || old.type != TransactionType.EXPENSE ||
            evidence.type != old.type || evidence.amountFen != old.amountFen || old.pending ||
            old.merchant !in WeChatNotificationParser.genericMerchants || evidence.merchant.isBlank() ||
            evidence.merchant in WeChatNotificationParser.genericMerchants ||
            old.externalId != null && evidence.externalId != null && old.externalId != evidence.externalId) return null
        val category = if (old.category == "其他") evidence.category else old.category
        val account = if (old.accountId == Accounts.WECHAT || old.accountId == Accounts.OTHER)
            evidence.accountId.takeUnless { it == Accounts.OTHER } ?: old.accountId else old.accountId
        return MerchantRepair(old, old.copy(
            merchant = evidence.merchant, category = category, accountId = account,
            externalId = old.externalId ?: evidence.externalId,
            screenMatched = true, needsReview = category == "其他"
        ), evidence)
    }

    /** Timed vouchers can enrich old rows. A list of old payments must never generate fresh spending. */
    suspend fun visible(
        context: Context, book: Long, slips: List<WeChatSlip>, now: Long, zone: ZoneId = ZoneId.systemDefault()
    ): ReceiptResult {
        val db = LedgerDatabase.getInstance(context)
        val active = Instant.ofEpochMilli(now).atZone(zone)
        val result = db.withTransaction {
            if (!AppPrefs.automationEnabled(context) || AppPrefs.getActiveLedgerId(context) != book ||
                WeChatNotificationListenerService.WECHAT_PACKAGE !in AppPrefs.sources(context) ||
                db.ledgerBookDao().getById(book) == null) return@withTransaction ReceiptResult(0, 0)
            applyVisible(db, book, slips, active.toInstant().toEpochMilli(), zone)
        }
        if (result.repaired + result.waiting > 0) LedgerWidgetProvider.requestUpdate(context)
        return result
    }

    internal suspend fun applyVisible(
        db: LedgerDatabase, book: Long, slips: List<WeChatSlip>, now: Long, zone: ZoneId
    ): ReceiptResult {
        val dao = db.transactionDao()
        val active = Instant.ofEpochMilli(now).atZone(zone)
        var updated = 0
        var waiting = 0
        val choices = slips.take(40).map { slip ->
            slip to slip.asRow(book, active.toLocalDate(), zone, active.toLocalTime())
        }
        for ((slip, evidence) in choices) {
            if (slip.time == null && (slip.packet || choices.size > 1)) continue
            if (evidence.timestamp > now + 90_000L || now - evidence.timestamp > 366L * 86_400_000) continue
            if (evidence.externalId != null && dao.findExternal(book, evidence.externalId) != null) continue
            val start = evidence.timestamp - if (slip.time == null) 120_000L else 30_000L
            val end = evidence.timestamp + if (slip.time == null) 0 else 89_999L
            // Check all sources, including pending and manual rows, before filling a name or suggesting a packet.
            val nearby = dao.within(book, start, end).filter { it.amountFen == slip.amountFen && it.type == TransactionType.EXPENSE }
            if (nearby.isEmpty() && slip.packet && slip.date != null && slip.time != null) {
                // Historical packet details without a corresponding row go to review, never straight to spending.
                dao.insert(evidence.copy(source = TransactionSource.WECHAT_AUTO, pending = true, screenMatched = true))
                waiting++
                continue
            }
            val row = nearby.singleOrNull() ?: continue
            if (choices.count { (_, r) -> r.amountFen == row.amountFen && abs(r.timestamp - row.timestamp) <= 90_000L } != 1) continue
            val rule = db.merchantRuleDao().category(book, row.type, evidence.merchant)
            val update = repair(row, if (rule == null) evidence else evidence.copy(category = rule)) ?: continue
            check(dao.update(update.changed) == 1)
            updated++
        }
        return ReceiptResult(updated, waiting)
    }
}
