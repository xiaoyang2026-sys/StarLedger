package com.autoledger.wechat.data

import java.math.BigDecimal
import java.math.RoundingMode

/** A rate is always CNY for one foreign unit. Only the final CNY posting is rounded. */
data class Conversion(val currency: String, val original: String, val rate: String, val fen: Long) {
    val detail get() = "$currency $original × $rate"

    companion object {
        private val valuePattern = Regex("""(?:\d{1,12}(?:\.\d{1,4})?|\.\d{1,4})""")
        private val ratePattern = Regex("""(?:\d{1,9}(?:\.\d{1,8})?|\.\d{1,8})""")
        private val code = Regex("[A-Z]{3}")

        fun of(currency: String, original: String, rate: String): Conversion? {
            val unit = currency.trim().uppercase()
            if (!code.matches(unit) || unit == "CNY" || unit == "RMB" ||
                !valuePattern.matches(original.trim()) || !ratePattern.matches(rate.trim())) return null
            val foreign = BigDecimal(original.trim())
            val factor = BigDecimal(rate.trim())
            val result = Money.fromYuan((foreign * factor).setScale(2, RoundingMode.HALF_UP)) ?: return null
            if (result <= 0L) return null
            return Conversion(unit, foreign.toPlainString(), factor.toPlainString(), result)
        }
    }
}

/** Allocate every cent exactly once. The payer is first in the remainder distribution. */
class EqualSplit private constructor(val total: Long, val people: Int) {
    val base = total / people
    val extraPeople = (total % people).toInt()
    val mine = base + if (extraPeople > 0) 1 else 0
    val others = total - mine

    companion object {
        fun of(fen: Long?, people: Int?): EqualSplit? {
            if (fen == null || people == null || people !in 2..999 || fen !in people.toLong()..Money.MAX_FEN) return null
            return EqualSplit(fen, people)
        }
    }
}

/** A second posting shares one database transaction with the original. Afterwards each remains editable. */
sealed interface CompanionPosting {
    data class Advance(val split: EqualSplit) : CompanionPosting
    data class Cost(val fen: Long, val account: String, val interest: Boolean) : CompanionPosting

    fun entryFor(row: TransactionEntity): TransactionEntity {
        val title = row.merchant.takeUnless { it == "手动支出" || it == "支付通知" } ?: row.category
        return when (this) {
            is Advance -> {
                require(row.type == TransactionType.EXPENSE && split.mine == row.amountFen)
                require(row.accountId != Accounts.RECEIVABLE && split.others in 1..Money.MAX_FEN)
                TransactionEntity(
                    amountFen = split.others, type = TransactionType.TRANSFER,
                    ledgerId = row.ledgerId, accountId = row.accountId, toAccountId = Accounts.RECEIVABLE,
                    merchant = "AA 垫付", category = "借出", timestamp = row.timestamp,
                    note = "$title · 代 ${split.people - 1} 人垫付", externalId = "advance:${row.uid}"
                )
            }
            is Cost -> {
                require(row.type == TransactionType.TRANSFER && fen in 1..Money.MAX_FEN)
                require(account == row.accountId || account == row.toAccountId)
                val label = if (interest) "利息" else "手续费"
                TransactionEntity(
                    amountFen = fen, type = TransactionType.EXPENSE, ledgerId = row.ledgerId,
                    accountId = account, merchant = "$title · $label", category = "利息手续费",
                    note = "随${row.category}登记", timestamp = row.timestamp, externalId = "cost:${row.uid}"
                )
            }
        }
    }
}
