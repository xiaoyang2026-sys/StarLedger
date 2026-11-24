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

    @Query("SELECT * FROM transactions WHERE timestamp >= :startMillis AND timestamp < :endMillis ORDER BY timestamp DESC")
    fun observeByRange(startMillis: Long, endMillis: Long): Flow<List<TransactionEntity>>

    @Query("SELECT * FROM transactions ORDER BY timestamp DESC")
    suspend fun getAllOnce(): List<TransactionEntity>

    @Query("SELECT * FROM transactions WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): TransactionEntity?

    @Query(
        """
        SELECT * FROM transactions
        WHERE type = :type
          AND ABS(amount - :amount) < 0.001
          AND timestamp >= :sinceMillis
          AND (rawNotification = :rawNotification OR merchant = :merchant)
        LIMIT 1
        """
    )
    suspend fun findRecentDuplicate(
        type: String,
        amount: Double,
        merchant: String,
        rawNotification: String?,
        sinceMillis: Long
    ): TransactionEntity?

    @Query(
        """
        SELECT * FROM transactions
        WHERE type = :type
          AND ABS(amount - :amount) < 0.001
          AND timestamp >= :sinceMillis
        ORDER BY timestamp DESC
        LIMIT 1
        """
    )
    suspend fun findRecentByAmount(
        type: String,
        amount: Double,
        sinceMillis: Long
    ): TransactionEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(transaction: TransactionEntity): Long

    @Update
    suspend fun update(transaction: TransactionEntity)

    @Delete
    suspend fun delete(transaction: TransactionEntity)
}
