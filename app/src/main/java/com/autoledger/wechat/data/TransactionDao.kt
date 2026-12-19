package com.autoledger.wechat.data

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Embedded
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

data class PastMonth(val position: Int, val expense: Long, val income: Long, val count: Int)
data class Totals(val count: Int, val expense: Long, val income: Long, val refund: Long, val moved: Long = 0) {
    val net: Long get() = expense - refund
    val balance: Long get() = income - net
}

data class YearRow(val monthNumber: Int, @Embedded val totals: Totals)

private const val TOTAL_COLUMNS = """
    count(*) AS count,
    coalesce(sum(CASE WHEN type='EXPENSE' THEN amountFen ELSE 0 END),0) AS expense,
    coalesce(sum(CASE WHEN type='INCOME' THEN amountFen ELSE 0 END),0) AS income,
    coalesce(sum(CASE WHEN type IN ('REFUND','REIMBURSE') THEN amountFen ELSE 0 END),0) AS refund,
    coalesce(sum(CASE WHEN type='TRANSFER' THEN amountFen ELSE 0 END),0) AS moved
    FROM transactions
"""

private const val SUMS = "SELECT " + TOTAL_COLUMNS

private const val FILTER = """
    WHERE ledgerId=:ledgerId AND pending=0 AND timestamp>=:start AND timestamp<:end
    AND (:type='' OR type=:type OR (:type='NET' AND type IN ('EXPENSE','REFUND','REIMBURSE')))
    AND (:source='' OR source=:source)
    AND (:category='' OR category=:category)
    AND (:merchant='' OR merchant=:merchant)
    AND (:account='' OR accountId=:account OR toAccountId=:account)
    AND (:review=0 OR needsReview=1)
    AND (:term='' OR instr(lower(merchant),lower(:term))>0 OR instr(lower(category),lower(:term))>0
        OR instr(lower(note),lower(:term))>0 OR amountFen=:amount)
"""

@Dao
interface TransactionDao {
    @Query("""SELECT * FROM transactions WHERE ledgerId=:ledgerId AND pending=0
        AND timestamp>=:start AND timestamp<:end ORDER BY timestamp DESC,id DESC""")
    fun observeMonth(ledgerId: Long, start: Long, end: Long): Flow<List<TransactionEntity>>

    // Pass month boundaries in the user's zone. Never load five months of descriptions to draw six bars.
    @Query("""SELECT CASE WHEN timestamp<:b1 THEN 0 WHEN timestamp<:b2 THEN 1
        WHEN timestamp<:b3 THEN 2 WHEN timestamp<:b4 THEN 3 ELSE 4 END AS position,
        sum(CASE type WHEN 'EXPENSE' THEN amountFen WHEN 'REFUND' THEN -amountFen WHEN 'REIMBURSE' THEN -amountFen ELSE 0 END) AS expense,
        sum(CASE WHEN type='INCOME' THEN amountFen ELSE 0 END) AS income, count(*) AS count
        FROM transactions WHERE ledgerId=:ledgerId AND pending=0 AND timestamp>=:start AND timestamp<:end
        GROUP BY position""")
    fun observePast(ledgerId: Long, start: Long, b1: Long, b2: Long, b3: Long, b4: Long, end: Long): Flow<List<PastMonth>>

    // Local month boundaries are supplied by java.time so the chart and detail list agree across time zones.
    @Query("""SELECT CASE WHEN timestamp<:feb THEN 1 WHEN timestamp<:mar THEN 2 WHEN timestamp<:apr THEN 3
        WHEN timestamp<:may THEN 4 WHEN timestamp<:jun THEN 5 WHEN timestamp<:jul THEN 6
        WHEN timestamp<:aug THEN 7 WHEN timestamp<:sep THEN 8 WHEN timestamp<:oct THEN 9
        WHEN timestamp<:nov THEN 10 WHEN timestamp<:dec THEN 11 ELSE 12 END AS monthNumber,
        """ + TOTAL_COLUMNS + """ WHERE ledgerId=:ledgerId AND pending=0 AND timestamp>=:jan AND timestamp<:end
        GROUP BY monthNumber ORDER BY monthNumber""")
    fun annual(
        ledgerId: Long, jan: Long, feb: Long, mar: Long, apr: Long, may: Long, jun: Long, jul: Long,
        aug: Long, sep: Long, oct: Long, nov: Long, dec: Long, end: Long
    ): Flow<List<YearRow>>

    @Query(SUMS + " WHERE ledgerId=:ledgerId AND pending=0 AND timestamp>=:start AND timestamp<:end")
    suspend fun totals(ledgerId: Long, start: Long, end: Long): Totals

    @Query("SELECT * FROM transactions " + FILTER + " ORDER BY timestamp DESC,id DESC LIMIT :limit")
    fun search(
        ledgerId: Long, start: Long, end: Long, type: String, source: String, category: String,
        merchant: String, account: String, review: Boolean, term: String, amount: Long, limit: Int
    ): Flow<List<TransactionEntity>>

    @Query(SUMS + FILTER)
    fun searchTotals(
        ledgerId: Long, start: Long, end: Long, type: String, source: String, category: String,
        merchant: String, account: String, review: Boolean, term: String, amount: Long
    ): Flow<Totals>

    @Query("SELECT * FROM transactions WHERE ledgerId=:ledgerId AND pending=1 ORDER BY timestamp DESC,id DESC")
    fun pending(ledgerId: Long): Flow<List<TransactionEntity>>

    // A re-post can arrive long after the short text-matching window, even after switching ledgers.
    @Query("SELECT EXISTS(SELECT 1 FROM transactions WHERE noticeId=:noticeId)")
    suspend fun hasNotice(noticeId: String): Boolean

    @Query("SELECT * FROM transactions WHERE ledgerId=:ledgerId AND externalId=:externalId LIMIT 1")
    suspend fun findExternal(ledgerId: Long, externalId: String): TransactionEntity?

    @Query("SELECT * FROM transactions ORDER BY timestamp DESC, id DESC")
    suspend fun getAllOnce(): List<TransactionEntity>

    @Query("SELECT * FROM transactions WHERE id=:id")
    suspend fun getById(id: Long): TransactionEntity?

    @Query("""SELECT * FROM transactions WHERE ledgerId=:ledgerId AND source=:source
        AND type=:type AND amountFen=:amount AND timestamp BETWEEN :start AND :end
        ORDER BY timestamp DESC,id DESC""")
    suspend fun nearbyAuto(
        ledgerId: Long, source: String, type: String, amount: Long, start: Long, end: Long
    ): List<TransactionEntity>

    @Query("""SELECT * FROM transactions WHERE ledgerId=:ledgerId AND timestamp BETWEEN :start AND :end
        ORDER BY timestamp DESC,id DESC""")
    suspend fun within(ledgerId: Long, start: Long, end: Long): List<TransactionEntity>

    @Query("SELECT externalId FROM transactions WHERE ledgerId=:ledgerId AND externalId IS NOT NULL")
    suspend fun externalIds(ledgerId: Long): List<String>

    @Query("SELECT externalId FROM transactions WHERE ledgerId=:ledgerId AND externalId LIKE 'sub:%'")
    fun observeBilled(ledgerId: Long): Flow<List<String>>

    @Insert
    suspend fun insert(transaction: TransactionEntity): Long

    @Insert
    suspend fun insertAll(transactions: List<TransactionEntity>)

    @Update
    suspend fun update(transaction: TransactionEntity): Int

    @Delete
    suspend fun delete(transaction: TransactionEntity): Int
}

@Dao
interface LedgerBookDao {
    @Query("SELECT * FROM ledger_books ORDER BY id")
    fun observeAll(): Flow<List<LedgerBookEntity>>

    @Query("SELECT * FROM ledger_books ORDER BY id")
    suspend fun getAllOnce(): List<LedgerBookEntity>

    @Query("SELECT * FROM ledger_books WHERE id=:id")
    suspend fun getById(id: Long): LedgerBookEntity?

    @Insert
    suspend fun insert(book: LedgerBookEntity): Long

    @Update
    suspend fun update(book: LedgerBookEntity)

    @Query("UPDATE ledger_books SET budgetFen=:amount WHERE id=:ledgerId")
    suspend fun setBudget(ledgerId: Long, amount: Long)

    @Query("UPDATE ledger_books SET name=:name WHERE id=:ledgerId")
    suspend fun rename(ledgerId: Long, name: String)

    @Delete
    suspend fun delete(book: LedgerBookEntity)
}

@Dao
interface MerchantRuleDao {
    @Query("SELECT * FROM merchant_rules WHERE ledgerId=:ledgerId ORDER BY updatedAt DESC")
    fun observe(ledgerId: Long): Flow<List<MerchantRuleEntity>>

    @Query("SELECT * FROM merchant_rules")
    suspend fun getAllOnce(): List<MerchantRuleEntity>

    @Query("SELECT category FROM merchant_rules WHERE ledgerId=:ledgerId AND direction=:direction AND merchant=:merchant")
    suspend fun category(ledgerId: Long, direction: String, merchant: String): String?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(rule: MerchantRuleEntity)

    @Delete
    suspend fun delete(rule: MerchantRuleEntity)
}

@Dao
interface CategoryBudgetDao {
    @Query("SELECT * FROM category_budgets WHERE ledgerId=:ledgerId")
    fun observeByLedger(ledgerId: Long): Flow<List<CategoryBudgetEntity>>

    @Query("SELECT * FROM category_budgets")
    suspend fun getAllOnce(): List<CategoryBudgetEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(budget: CategoryBudgetEntity)

    @Query("DELETE FROM category_budgets WHERE ledgerId=:ledgerId AND category=:category")
    suspend fun delete(ledgerId: Long, category: String)
}

@Dao
interface SubscriptionDao {
    @Query("SELECT * FROM subscriptions WHERE ledgerId=:ledgerId ORDER BY billingDay,id")
    fun observe(ledgerId: Long): Flow<List<SubscriptionEntity>>

    @Query("SELECT * FROM subscriptions")
    suspend fun getAllOnce(): List<SubscriptionEntity>

    @Query("SELECT * FROM subscriptions WHERE id=:id")
    suspend fun find(id: Long): SubscriptionEntity?

    @Insert
    suspend fun insert(sub: SubscriptionEntity): Long

    @Update
    suspend fun update(sub: SubscriptionEntity)

    @Delete
    suspend fun delete(sub: SubscriptionEntity)
}

@Dao
interface CategoryDao {
    @Query("SELECT * FROM custom_categories ORDER BY rowid")
    fun observeAll(): Flow<List<CustomCategory>>

    @Query("SELECT * FROM custom_categories ORDER BY rowid")
    suspend fun getAllOnce(): List<CustomCategory>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(categories: List<CustomCategory>)

    @Delete
    suspend fun delete(category: CustomCategory)
}
