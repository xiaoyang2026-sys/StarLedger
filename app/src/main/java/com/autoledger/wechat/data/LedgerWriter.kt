package com.autoledger.wechat.data

import androidx.room.withTransaction
import com.autoledger.wechat.parser.WeChatNotificationParser
import com.autoledger.wechat.ui.period
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

class LedgerWriter(private val database: LedgerDatabase) {
    private val dao = database.transactionDao()

    suspend fun save(
        row: TransactionEntity, rememberCategory: Boolean, companion: CompanionPosting? = null
    ): TransactionEntity = database.withTransaction {
        require(row.amountFen in 1..Money.MAX_FEN && row.type in TransactionType.labels)
        require(row.merchant.isNotBlank() && row.category.isNotBlank())
        if (row.type == TransactionType.TRANSFER) {
            require(row.toAccountId != null && row.toAccountId != row.accountId)
        } else require(row.toAccountId == null)
        val saved = row.copy(pending = false, needsReview = false)
        val result = if (saved.id == 0L) {
            saved.copy(id = dao.insert(saved))
        } else {
            val old = dao.getById(saved.id)
            check(old?.uid == saved.uid)
            if (companion != null) check(old?.pending == true && row.pending)
            check(dao.update(saved) == 1)
            saved
        }
        if (companion != null) {
            dao.insert(companion.entryFor(result))
        }
        if (rememberCategory && saved.type in listOf(TransactionType.EXPENSE, TransactionType.INCOME) &&
            saved.merchant !in WeChatNotificationParser.genericMerchants && saved.merchant.length >= 2) {
            database.merchantRuleDao().upsert(
                MerchantRuleEntity(saved.ledgerId, saved.type, saved.merchant, saved.category)
            )
        }
        result
    }

    suspend fun saveAccount(account: AccountEntity, expectedChange: Long? = null): Boolean = database.withTransaction {
        require(account.name.isNotBlank() && account.openingFen in -Money.MAX_FEN..Money.MAX_FEN)
        val accounts = database.accountDao()
        if (expectedChange != null && accounts.netChange(account.ledgerId, account.key) != expectedChange) {
            return@withTransaction false
        }
        accounts.save(account)
        true
    }

    suspend fun remove(row: TransactionEntity): TransactionEntity? = database.withTransaction {
        val current = dao.getById(row.id) ?: return@withTransaction null
        if (current.uid != row.uid) return@withTransaction null
        dao.delete(current)
        current
    }

    suspend fun undo(row: TransactionEntity): Boolean = database.withTransaction {
        if (database.ledgerBookDao().getById(row.ledgerId) == null || dao.getById(row.id) != null) {
            return@withTransaction false
        }
        if (row.externalId != null && dao.findExternal(row.ledgerId, row.externalId) != null) {
            return@withTransaction false
        }
        dao.insert(row)
        true
    }

    suspend fun recordBill(
        sub: SubscriptionEntity, month: YearMonth, today: LocalDate = LocalDate.now()
    ): Boolean = database.withTransaction {
        val current = database.subscriptionDao().find(sub.id) ?: return@withTransaction false
        if (!current.enabled || current.uid != sub.uid) return@withTransaction false
        val period = current.period(month)
        if (dao.findExternal(current.ledgerId, period) != null) return@withTransaction false
        val date = if (YearMonth.from(today) == month) today else month.atDay(current.billingDay.coerceAtMost(month.lengthOfMonth()))
        val stamp = if (date == LocalDate.now()) System.currentTimeMillis()
            else date.atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        dao.insert(
            TransactionEntity(
                ledgerId = current.ledgerId, amountFen = current.amountFen, merchant = current.name,
                category = current.category, note = "${month.monthValue} 月周期账单",
                accountId = current.accountId, externalId = period, source = TransactionSource.SUBSCRIPTION,
                timestamp = stamp
            )
        )
        true
    }
}
