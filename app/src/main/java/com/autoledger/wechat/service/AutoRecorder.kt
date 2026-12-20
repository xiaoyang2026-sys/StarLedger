package com.autoledger.wechat.service

import android.content.Context
import androidx.room.withTransaction
import com.autoledger.wechat.data.Accounts
import com.autoledger.wechat.data.AppPrefs
import com.autoledger.wechat.data.LedgerDatabase
import com.autoledger.wechat.data.TransactionEntity
import com.autoledger.wechat.data.TransactionSource
import com.autoledger.wechat.data.TransactionType
import com.autoledger.wechat.parser.ParsedWeChatTransaction
import com.autoledger.wechat.parser.PaymentParser
import com.autoledger.wechat.parser.WeChatNotificationParser
import com.autoledger.wechat.widget.LedgerWidgetProvider
import kotlin.math.abs

enum class CaptureKind { NOTICE, SUCCESS, RECEIPT, PACKET }

data class Capture(
    val transaction: ParsedWeChatTransaction,
    val kind: CaptureKind,
    val timestamp: Long,
    val noticeId: String? = null,
    val source: String = TransactionSource.WECHAT_AUTO,
    val accountId: String = Accounts.WECHAT,
    val packageName: String = WeChatNotificationListenerService.WECHAT_PACKAGE,
    val verifyFirst: Boolean = false,
    val externalId: String? = null
)

object AutoRecorder {
    private const val RECEIPT_WINDOW = 300_000L
    private const val PAIR_WINDOW = 45_000L
    private const val REPEAT_WINDOW = 15_000L

    /** Find the other half of a payment only when there is one plausible match. */
    fun reconcile(
        ledgerId: Long,
        capture: Capture,
        recent: List<TransactionEntity>
    ): TransactionEntity? {
        val tx = capture.transaction
        val fromNotice = capture.kind == CaptureKind.NOTICE
        if (fromNotice && capture.noticeId != null && recent.any { it.noticeId == capture.noticeId }) return null
        if (capture.externalId != null && recent.any { it.ledgerId == ledgerId && it.externalId == capture.externalId }) return null
        val generic = tx.merchant in WeChatNotificationParser.genericMerchants
        val candidates = recent.filter {
            it.ledgerId == ledgerId && it.source == capture.source &&
                it.type == tx.type && it.amountFen == tx.amountFen &&
                abs(capture.timestamp - it.timestamp) <= RECEIPT_WINDOW
        }
        val possible = candidates.filter { row ->
            val age = abs(capture.timestamp - row.timestamp)
            val otherChannel = if (fromNotice) row.screenMatched && row.noticeId == null
                else !row.screenMatched && row.noticeId != null
            otherChannel && (age <= PAIR_WINDOW || capture.kind == CaptureKind.RECEIPT) &&
                (generic || row.merchant in WeChatNotificationParser.genericMerchants || row.merchant == tx.merchant)
        }
        val exact = possible.filter { !generic && it.merchant == tx.merchant }
        val pair = if (exact.isNotEmpty()) exact.singleOrNull() else possible.singleOrNull()
        if (pair != null) {
            val fill = !generic && pair.merchant in WeChatNotificationParser.genericMerchants
            val category = if (fill && pair.category == "其他") tx.category else pair.category
            return pair.copy(
                merchant = if (fill) tx.merchant else pair.merchant,
                category = category,
                accountId = if (pair.accountId == Accounts.WECHAT && capture.accountId != Accounts.OTHER)
                    capture.accountId else pair.accountId,
                pending = pair.pending && !(fromNotice && tx.merchant == "微信红包" && pair.merchant == tx.merchant),
                noticeId = capture.noticeId ?: pair.noticeId,
                externalId = pair.externalId ?: capture.externalId,
                screenMatched = true,
                needsReview = pair.needsReview && (category == "其他" || (generic && pair.merchant in WeChatNotificationParser.genericMerchants))
            )
        }
        if (capture.kind == CaptureKind.RECEIPT) return null
        if (capture.kind == CaptureKind.PACKET && capture.verifyFirst && tx.type == TransactionType.INCOME &&
            candidates.any { it.merchant == "微信红包" && (capture.externalId == null || it.externalId == null ||
                capture.externalId == it.externalId) }) return null
        // Different notification identities can represent two genuine purchases, even at the same store.
        if (capture.kind != CaptureKind.PACKET && candidates.any { row ->
                val recentEnough = abs(capture.timestamp - row.timestamp) < REPEAT_WINDOW
                val sameChannel = if (fromNotice) capture.noticeId == null && row.noticeId != null else row.screenMatched
                recentEnough && sameChannel && row.merchant == tx.merchant
            }) return null
        val movement = if (tx.type == TransactionType.TRANSFER) {
            PaymentParser.endpoints(tx.category, if (capture.source == TransactionSource.ALIPAY_AUTO) Accounts.ALIPAY else Accounts.WECHAT)
        } else null
        val pending = capture.verifyFirst || capture.source == TransactionSource.BANK_AUTO || movement != null || possible.size > 1
        return TransactionEntity(
            amountFen = tx.amountFen, type = tx.type, merchant = tx.merchant,
            category = tx.category, note = tx.note, source = capture.source,
            timestamp = capture.timestamp, ledgerId = ledgerId, externalId = capture.externalId,
            noticeId = if (fromNotice) capture.noticeId ?: "notification" else null,
            screenMatched = !fromNotice, needsReview = generic || tx.category == "其他", pending = pending,
            accountId = movement?.first ?: capture.accountId, toAccountId = movement?.second
        )
    }

    suspend fun record(context: Context, capture: Capture, ledgerId: Long): TransactionEntity? {
        val database = LedgerDatabase.getInstance(context)
        val dao = database.transactionDao()
        val saved = database.withTransaction {
            if (!AppPrefs.automationEnabled(context) || capture.packageName !in AppPrefs.sources(context) ||
                database.ledgerBookDao().getById(ledgerId) == null) {
                return@withTransaction null
            }
            if (capture.kind == CaptureKind.NOTICE && capture.noticeId != null && dao.hasNotice(capture.noticeId)) {
                return@withTransaction null
            }
            if (capture.externalId != null && dao.findExternal(ledgerId, capture.externalId) != null) {
                return@withTransaction null
            }
            val tx = capture.transaction
            if (capture.kind == CaptureKind.PACKET && tx.type == TransactionType.INCOME && capture.verifyFirst) {
                val lookback = if (capture.externalId == null) 86_400_000L else 120_000L
                if (dao.within(ledgerId, capture.timestamp - lookback, capture.timestamp + 120_000L).any {
                    it.type == tx.type && it.amountFen == tx.amountFen &&
                        (it.merchant == "微信红包" || it.category == "转账红包") &&
                        (it.externalId == null || capture.externalId == null || it.externalId == capture.externalId)
                }) return@withTransaction null
            }
            val recent = dao.nearbyAuto(
                ledgerId, capture.source, tx.type, tx.amountFen, capture.timestamp - RECEIPT_WINDOW, capture.timestamp + RECEIPT_WINDOW
            )
            val rule = if (tx.type == TransactionType.TRANSFER) null else
                database.merchantRuleDao().category(ledgerId, TransactionType.direction(tx.type), tx.merchant)
            val enriched = if (rule != null) capture.copy(transaction = tx.copy(category = rule)) else capture
            val row = reconcile(ledgerId, enriched, recent) ?: return@withTransaction null
            if (row.id == 0L) row.copy(id = dao.insert(row)) else {
                dao.update(row)
                row
            }
        } ?: return null
        LedgerWidgetProvider.requestUpdate(context)
        LedgerNotificationHelper.showRecordedNotification(context, saved)
        return saved
    }
}
