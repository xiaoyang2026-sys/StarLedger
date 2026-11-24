package com.autoledger.wechat.data

import androidx.room.Entity
import androidx.room.PrimaryKey

object TransactionType {
    const val EXPENSE = "EXPENSE"
    const val INCOME = "INCOME"
}

object TransactionSource {
    const val WECHAT_AUTO = "WECHAT_AUTO"
    const val MANUAL = "MANUAL"
}

@Entity(tableName = "transactions")
data class TransactionEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val amount: Double,
    val type: String = TransactionType.EXPENSE,
    val category: String = "其他",
    val merchant: String = "微信支付",
    val note: String = "",
    val source: String = TransactionSource.WECHAT_AUTO,
    val rawNotification: String? = null,
    val timestamp: Long = System.currentTimeMillis()
)
