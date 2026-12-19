package com.autoledger.wechat.data

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface TransactionDao {
    @Query("SELECT * FROM transactions ORDER BY timestamp DESC")
    fun observeAll(): Flow<List<TransactionEntity>>

    @Query(
        """
        SELECT * FROM transactions
        WHERE ledgerId = :ledgerId AND timestamp >= :startMillis AND timestamp < :endMillis
        ORDER BY timestamp DESC
        """
    )
    fun observeByLedgerAndRange(
        ledgerId: Long,
        startMillis: Long,
        endMillis: Long
    ): Flow<List<TransactionEntity>>

    @Query(
        """
        SELECT * FROM transactions
        WHERE ledgerId = :ledgerId AND timestamp >= :startMillis AND timestamp < :endMillis
        ORDER BY timestamp DESC
        """
    )
    suspend fun getByLedgerAndRangeOnce(
        ledgerId: Long,
        startMillis: Long,
        endMillis: Long
    ): List<TransactionEntity>

    @Query("SELECT * FROM transactions ORDER BY timestamp DESC")
    suspend fun getAllOnce(): List<TransactionEntity>

    @Query("SELECT * FROM transactions WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): TransactionEntity?

    @Query(
        """
        SELECT * FROM transactions
        WHERE ledgerId = :ledgerId AND source = 'WECHAT_AUTO' AND type = :type
          AND ABS(amount - :amount) < 0.001
          AND timestamp >= :sinceMillis
          AND (rawNotification = :rawNotification OR merchant = :merchant)
        LIMIT 1
        """
    )
    suspend fun findRecentDuplicate(
        ledgerId: Long,
        type: String,
        amount: Double,
        merchant: String,
        rawNotification: String?,
        sinceMillis: Long
    ): TransactionEntity?

    @Query(
        """
        SELECT * FROM transactions
        WHERE ledgerId = :ledgerId AND source = 'WECHAT_AUTO' AND type = :type
          AND ABS(amount - :amount) < 0.001
          AND timestamp >= :sinceMillis
        ORDER BY timestamp DESC
        LIMIT 1
        """
    )
    suspend fun findRecentByAmount(
        ledgerId: Long,
        type: String,
        amount: Double,
        sinceMillis: Long
    ): TransactionEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(transaction: TransactionEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(transactions: List<TransactionEntity>)

    @Update
    suspend fun update(transaction: TransactionEntity)

    @Delete
    suspend fun delete(transaction: TransactionEntity)

    @Query("DELETE FROM transactions WHERE ledgerId = :ledgerId")
    suspend fun deleteByLedger(ledgerId: Long)
}

@Dao
interface LedgerBookDao {
    @Query("SELECT * FROM ledger_books ORDER BY id ASC")
    fun observeAll(): Flow<List<LedgerBookEntity>>

    @Query("SELECT * FROM ledger_books ORDER BY id ASC")
    suspend fun getAllOnce(): List<LedgerBookEntity>

    @Query("SELECT * FROM ledger_books WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): LedgerBookEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(book: LedgerBookEntity): Long

    @Update
    suspend fun update(book: LedgerBookEntity)

    @Delete
    suspend fun delete(book: LedgerBookEntity)
}

@Dao
interface MerchantRuleDao {
    @Query("SELECT * FROM merchant_rules ORDER BY updatedAt DESC")
    fun observeAll(): Flow<List<MerchantRuleEntity>>

    @Query("SELECT * FROM merchant_rules ORDER BY updatedAt DESC")
    suspend fun getAllOnce(): List<MerchantRuleEntity>

    @Query("SELECT * FROM merchant_rules WHERE merchant = :merchant LIMIT 1")
    suspend fun findByMerchant(merchant: String): MerchantRuleEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(rule: MerchantRuleEntity)

    @Delete
    suspend fun delete(rule: MerchantRuleEntity)
}

@Dao
interface CategoryBudgetDao {
    @Query("SELECT * FROM category_budgets WHERE ledgerId = :ledgerId")
    fun observeByLedger(ledgerId: Long): Flow<List<CategoryBudgetEntity>>

    @Query("SELECT * FROM category_budgets")
    suspend fun getAllOnce(): List<CategoryBudgetEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(budget: CategoryBudgetEntity)

    @Query("DELETE FROM category_budgets WHERE ledgerId = :ledgerId AND category = :category")
    suspend fun delete(ledgerId: Long, category: String)
}

@Dao
interface SubscriptionDao {
    @Query("SELECT * FROM subscriptions ORDER BY billingDay ASC")
    fun observeAll(): Flow<List<SubscriptionEntity>>

    @Query("SELECT * FROM subscriptions ORDER BY billingDay ASC")
    suspend fun getAllOnce(): List<SubscriptionEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(sub: SubscriptionEntity): Long

    @Update
    suspend fun update(sub: SubscriptionEntity)

    @Delete
    suspend fun delete(sub: SubscriptionEntity)
}
