package com.autoledger.wechat.data

import androidx.room.Entity
import androidx.room.PrimaryKey

object TransactionType {
    const val EXPENSE = "EXPENSE"
    const val INCOME = "INCOME"
    const val REFUND = "REFUND" // Offsets expense instead of inflating income
}

object TransactionSource {
    const val WECHAT_AUTO = "WECHAT_AUTO"
    const val MANUAL = "MANUAL"
    const val SUBSCRIPTION = "SUBSCRIPTION"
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
    val timestamp: Long = System.currentTimeMillis(),
    val ledgerId: Long = 1L
)

@Entity(tableName = "ledger_books")
data class LedgerBookEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val name: String,
    val monthlyBudget: Double = 0.0,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "merchant_rules")
data class MerchantRuleEntity(
    @PrimaryKey
    val merchant: String,
    val category: String,
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "category_budgets",
    primaryKeys = ["ledgerId", "category"]
)
data class CategoryBudgetEntity(
    val ledgerId: Long,
    val category: String,
    val limitAmount: Double
)

@Entity(tableName = "subscriptions")
data class SubscriptionEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val name: String,
    val amount: Double,
    val billingDay: Int, // 1..31
    val category: String = "水电通讯",
    val enabled: Boolean = true
)
