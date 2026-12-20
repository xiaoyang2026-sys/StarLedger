package com.autoledger.wechat.data

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Entity(
    tableName = "accounts", primaryKeys = ["ledgerId", "key"],
    foreignKeys = [ForeignKey(
        entity = LedgerBookEntity::class, parentColumns = ["id"], childColumns = ["ledgerId"],
        onDelete = ForeignKey.CASCADE
    )]
)
data class AccountEntity(
    val ledgerId: Long,
    val key: String,
    val name: String,
    val kind: String,
    val openingFen: Long = 0
)

data class AccountDelta(val account: String, val delta: Long)
data class AccountBalance(val account: AccountEntity, val balance: Long)

object Accounts {
    const val CASH = "cash"
    const val WECHAT = "wechat"
    const val LINGQIANTONG = "lingqiantong"
    const val ALIPAY = "alipay"
    const val BANK = "bank"
    const val CREDIT = "credit"
    const val SAVINGS = "savings"
    const val INVESTMENT = "investment"
    const val RECEIVABLE = "receivable"
    const val LOAN = "loan"
    const val OTHER = "other"

    val names = linkedMapOf(
        CASH to "现金", WECHAT to "微信零钱", LINGQIANTONG to "零钱通", ALIPAY to "支付宝", BANK to "储蓄卡",
        CREDIT to "信用卡", SAVINGS to "存款", INVESTMENT to "投资账户",
        RECEIVABLE to "应收借款", LOAN to "应还借款", OTHER to "未指定"
    )
    val movements = linkedMapOf(
        "账户互转" to (BANK to WECHAT), "信用卡还款" to (BANK to CREDIT),
        "充值" to (BANK to ALIPAY), "提现" to (WECHAT to BANK),
        "取现" to (BANK to CASH), "存入现金" to (CASH to BANK),
        "借入" to (LOAN to BANK), "偿还本金" to (BANK to LOAN),
        "借出" to (BANK to RECEIVABLE), "收回本金" to (RECEIVABLE to BANK),
        "投资买入" to (BANK to INVESTMENT), "投资赎回" to (INVESTMENT to BANK),
        "转入存款" to (BANK to SAVINGS), "取出存款" to (SAVINGS to BANK)
    )

    fun resolve(ledgerId: Long, saved: List<AccountEntity>, deltas: List<AccountDelta>): List<AccountBalance> {
        val byKey = names.mapValues { (key, label) -> AccountEntity(ledgerId, key, label, key) }.toMutableMap()
        saved.filter { it.ledgerId == ledgerId }.forEach { byKey[it.key] = it }
        val changes = deltas.associate { it.account to it.delta }
        return byKey.values.map { AccountBalance(it, it.openingFen + (changes[it.key] ?: 0L)) }
    }

    fun fromText(text: String, fallback: String): String = when {
        text.contains("信用卡") || text.contains("花呗") || text.contains("白条") -> CREDIT
        text.contains("银行卡") || text.contains("储蓄卡") || text.contains("借记卡") || text.contains("银行") -> BANK
        text.contains("零钱通") -> LINGQIANTONG
        text.contains("零钱") -> WECHAT
        text.contains("支付宝") || text.contains("余额宝") -> ALIPAY
        text.contains("现金") -> CASH
        else -> fallback
    }
}

@Dao
interface AccountDao {
    @Query("SELECT * FROM accounts WHERE ledgerId=:ledgerId ORDER BY rowid")
    fun observe(ledgerId: Long): Flow<List<AccountEntity>>

    @Query("SELECT * FROM accounts")
    suspend fun getAllOnce(): List<AccountEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun save(account: AccountEntity)

    @Query("""SELECT coalesce(sum(CASE
        WHEN type='TRANSFER' AND toAccountId=:key THEN amountFen
        WHEN type IN ('EXPENSE','TRANSFER') THEN -amountFen ELSE amountFen END),0)
        FROM transactions WHERE ledgerId=:ledgerId AND pending=0
        AND (accountId=:key OR (type='TRANSFER' AND toAccountId=:key))""")
    suspend fun netChange(ledgerId: Long, key: String): Long

    @Query("""SELECT account, sum(change) AS delta FROM (
        SELECT accountId AS account, CASE WHEN type IN ('EXPENSE','TRANSFER') THEN -amountFen ELSE amountFen END AS change
        FROM transactions WHERE ledgerId=:ledgerId AND pending=0
        UNION ALL SELECT toAccountId AS account, amountFen AS change FROM transactions
        WHERE ledgerId=:ledgerId AND pending=0 AND type='TRANSFER' AND toAccountId IS NOT NULL
    ) GROUP BY account""")
    fun changes(ledgerId: Long): Flow<List<AccountDelta>>
}
