package com.autoledger.wechat.data

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import java.util.UUID

object TransactionType {
    const val EXPENSE = "EXPENSE"
    const val INCOME = "INCOME"
    const val REFUND = "REFUND"
    const val TRANSFER = "TRANSFER"
    const val REIMBURSE = "REIMBURSE"
    val labels = linkedMapOf(
        EXPENSE to "支出", INCOME to "收入", REFUND to "退款", REIMBURSE to "报销", TRANSFER to "转账"
    )
    fun isOffset(type: String) = type == REFUND || type == REIMBURSE
    fun direction(type: String) = if (type == INCOME) INCOME else EXPENSE
}

object TransactionSource {
    const val WECHAT_AUTO = "WECHAT_AUTO"
    const val ALIPAY_AUTO = "ALIPAY_AUTO"
    const val BANK_AUTO = "BANK_AUTO"
    const val BANK_FILE = "BANK_FILE"
    const val MANUAL = "MANUAL"
    const val SUBSCRIPTION = "SUBSCRIPTION"
    const val WECHAT_FILE = "WECHAT_FILE"
    const val ALIPAY_FILE = "ALIPAY_FILE"
    val labels = mapOf(
        WECHAT_AUTO to "微信自动", MANUAL to "手动记账", SUBSCRIPTION to "周期账单",
        WECHAT_FILE to "微信导入", ALIPAY_FILE to "支付宝导入", BANK_FILE to "银行导入",
        ALIPAY_AUTO to "支付宝自动", BANK_AUTO to "其他支付通知"
    )
}

@Entity(
    tableName = "transactions",
    indices = [
        Index(value = ["ledgerId", "timestamp"]),
        Index(value = ["uid"], unique = true),
        Index(value = ["ledgerId", "externalId"], unique = true)
    ],
    foreignKeys = [ForeignKey(
        entity = LedgerBookEntity::class, parentColumns = ["id"], childColumns = ["ledgerId"],
        onDelete = ForeignKey.CASCADE
    )]
)
data class TransactionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val uid: String = UUID.randomUUID().toString(),
    val amountFen: Long,
    val type: String = TransactionType.EXPENSE,
    val category: String = "其他",
    val merchant: String = "微信支付",
    val note: String = "",
    val source: String = TransactionSource.MANUAL,
    val rawNotification: String? = null, // Only retained for old records.
    val timestamp: Long = System.currentTimeMillis(),
    val ledgerId: Long = 1L,
    val externalId: String? = null, // File transaction number or unique subscription period.
    val noticeId: String? = null,
    val screenMatched: Boolean = false,
    val needsReview: Boolean = false,
    val pending: Boolean = false,
    val accountId: String = Accounts.OTHER,
    val toAccountId: String? = null
)

@Entity(tableName = "ledger_books", indices = [Index(value = ["uid"], unique = true)])
data class LedgerBookEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val name: String,
    val budgetFen: Long = 0L,
    val createdAt: Long = System.currentTimeMillis(),
    val uid: String = UUID.randomUUID().toString()
)

@Entity(
    tableName = "merchant_rules",
    primaryKeys = ["ledgerId", "direction", "merchant"],
    foreignKeys = [ForeignKey(
        entity = LedgerBookEntity::class, parentColumns = ["id"], childColumns = ["ledgerId"],
        onDelete = ForeignKey.CASCADE
    )]
)
data class MerchantRuleEntity(
    val ledgerId: Long,
    val direction: String,
    val merchant: String,
    val category: String,
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "category_budgets",
    primaryKeys = ["ledgerId", "category"],
    foreignKeys = [ForeignKey(
        entity = LedgerBookEntity::class, parentColumns = ["id"], childColumns = ["ledgerId"],
        onDelete = ForeignKey.CASCADE
    )]
)
data class CategoryBudgetEntity(
    val ledgerId: Long,
    val category: String,
    val limitFen: Long
)

@Entity(tableName = "custom_categories", primaryKeys = ["direction", "name"])
data class CustomCategory(val direction: String, val name: String)

@Entity(
    tableName = "subscriptions",
    indices = [Index(value = ["ledgerId"]), Index(value = ["uid"], unique = true)],
    foreignKeys = [ForeignKey(
        entity = LedgerBookEntity::class, parentColumns = ["id"], childColumns = ["ledgerId"],
        onDelete = ForeignKey.CASCADE
    )]
)
data class SubscriptionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val ledgerId: Long,
    val name: String,
    val amountFen: Long,
    val billingDay: Int,
    val category: String = "水电通讯",
    val enabled: Boolean = true,
    val accountId: String = Accounts.BANK,
    val uid: String = UUID.randomUUID().toString()
)
