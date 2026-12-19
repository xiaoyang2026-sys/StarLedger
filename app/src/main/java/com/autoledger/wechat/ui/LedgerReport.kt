package com.autoledger.wechat.ui

import com.autoledger.wechat.data.CategoryBudgetEntity
import com.autoledger.wechat.data.LedgerBookEntity
import com.autoledger.wechat.data.PastMonth
import com.autoledger.wechat.data.SubscriptionEntity
import com.autoledger.wechat.data.Totals
import com.autoledger.wechat.data.TransactionEntity
import com.autoledger.wechat.data.TransactionType
import com.autoledger.wechat.data.TransactionDao
import com.autoledger.wechat.data.YearRow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import com.autoledger.wechat.parser.WeChatNotificationParser
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.temporal.ChronoUnit

fun Long.localDate(zone: ZoneId = ZoneId.systemDefault()): LocalDate =
    Instant.ofEpochMilli(this).atZone(zone).toLocalDate()

fun LocalDate.startMillis(zone: ZoneId = ZoneId.systemDefault()) = atStartOfDay(zone).toInstant().toEpochMilli()
fun YearMonth.startMillis(zone: ZoneId = ZoneId.systemDefault()) = atDay(1).startMillis(zone)
fun YearMonth.label() = "${year}年${monthValue}月"

fun Iterable<TransactionEntity>.totals(): Totals {
    var count = 0
    var expense = 0L
    var income = 0L
    var refund = 0L
    var moved = 0L
    for (row in this) {
        if (row.pending) continue
        count++
        when (row.type) {
            TransactionType.EXPENSE -> expense += row.amountFen
            TransactionType.INCOME -> income += row.amountFen
            TransactionType.REFUND, TransactionType.REIMBURSE -> refund += row.amountFen
            TransactionType.TRANSFER -> moved += row.amountFen
        }
    }
    return Totals(count, expense, income, refund, moved)
}

data class DayGroup(val date: LocalDate, val rows: List<TransactionEntity>, val totals: Totals)

fun List<TransactionEntity>.byDay(zone: ZoneId): List<DayGroup> =
    groupBy { it.timestamp.localDate(zone) }.map { (day, rows) -> DayGroup(day, rows, rows.totals()) }

data class Breakdown(val name: String, val amount: Long, val count: Int, val ratio: Float)
data class TrendPoint(val month: YearMonth, val expense: Long, val income: Long, val count: Int)

private fun List<TransactionEntity>.breakdown(
    income: Boolean,
    group: (TransactionEntity) -> String
): List<Breakdown> {
    val totals = filter { it.type != TransactionType.TRANSFER && (it.type == TransactionType.INCOME) == income }
        .groupBy(group).mapValues { it.value.totals() }
    val amounts = totals.mapValues { if (income) it.value.income else it.value.net }
    // Refunds from a previous month may make one category negative. Only positive slices have area.
    val positive = amounts.values.sumOf { it.coerceAtLeast(0) }
    return amounts.map { (label, value) ->
        Breakdown(
            label, value, totals.getValue(label).count,
            if (positive == 0L) 0f else value.coerceAtLeast(0).toFloat() / positive
        )
    }.sortedByDescending { it.amount }
}

data class MonthReport(
    val book: LedgerBookEntity,
    val month: YearMonth,
    val today: LocalDate,
    val totals: Totals,
    val days: List<DayGroup>,
    val categories: List<Breakdown>,
    val incomeCategories: List<Breakdown>,
    val merchants: List<Breakdown>,
    val trend: List<TrendPoint>,
    val budgets: Map<String, Long>,
    val reviewCount: Int,
    val shortcuts: List<TransactionEntity>
) {
    val isCurrent = month == YearMonth.from(today)
    val remaining = book.budgetFen - totals.net
    val daysLeft = when {
        isCurrent -> month.lengthOfMonth() - today.dayOfMonth + 1
        month.isAfter(YearMonth.from(today)) -> month.lengthOfMonth()
        else -> 0
    }
    val dailyAllowance = if (daysLeft == 0) 0 else remaining.coerceAtLeast(0) / daysLeft
    val todayTotals = days.firstOrNull { it.date == today }?.totals
    val daily = days.associateBy { it.date }

    companion object {
        fun build(
            book: LedgerBookEntity,
            month: YearMonth,
            today: LocalDate,
            rows: List<TransactionEntity>,
            past: List<PastMonth>,
            limits: List<CategoryBudgetEntity>,
            zone: ZoneId = ZoneId.systemDefault()
        ): MonthReport {
            val totals = rows.totals()
            val previous = past.associateBy { it.position }
            val trend = (0..4).map { i ->
                val row = previous[i]
                TrendPoint(month.minusMonths(5L - i), row?.expense ?: 0, row?.income ?: 0, row?.count ?: 0)
            } + TrendPoint(month, totals.net, totals.income, totals.count)
            return MonthReport(
                book, month, today, totals, rows.byDay(zone),
                rows.breakdown(false) { it.category },
                rows.breakdown(true) { it.category },
                rows.breakdown(false) { it.merchant }.filter { it.amount > 0 }.take(10),
                trend, limits.associate { it.category to it.limitFen }, rows.count { it.needsReview },
                rows.asSequence().filter {
                    it.type in listOf(TransactionType.EXPENSE, TransactionType.INCOME) && it.merchant !in WeChatNotificationParser.genericMerchants
                }.distinctBy { it.merchant to it.type }.take(8).toList()
            )
        }
    }
}

data class UpcomingBill(
    val subscription: SubscriptionEntity,
    val due: LocalDate,
    val daysAway: Long,
    val periodId: String,
    val recordedThisMonth: Boolean
)

fun SubscriptionEntity.period(month: YearMonth) = "sub:$uid:$month"

fun SubscriptionEntity.upcoming(today: LocalDate, recorded: Set<String>): UpcomingBill {
    val month = YearMonth.from(today)
    val billed = period(month) in recorded
    var target = if (billed || today.dayOfMonth > billingDay) month.plusMonths(1) else month
    while (period(target) in recorded) target = target.plusMonths(1)
    val due = target.atDay(billingDay.coerceIn(1, target.lengthOfMonth()))
    return UpcomingBill(this, due, ChronoUnit.DAYS.between(today, due), period(target), billed)
}

fun TransactionDao.annualReport(ledgerId: Long, year: Int, zone: ZoneId = ZoneId.systemDefault()): Flow<AnnualReport> {
    fun boundary(month: Int) = YearMonth.of(year, month).startMillis(zone)
    return annual(
        ledgerId, boundary(1), boundary(2), boundary(3), boundary(4), boundary(5), boundary(6),
        boundary(7), boundary(8), boundary(9), boundary(10), boundary(11), boundary(12),
        YearMonth.of(year + 1, 1).startMillis(zone)
    ).map { rows -> AnnualReport(year, rows) }
}

class AnnualReport(val year: Int, rows: List<YearRow>) {
    private val byMonth = rows.associate { it.monthNumber to it.totals }
    val months = (1..12).map { YearRow(it, byMonth[it] ?: Totals(0, 0, 0, 0)) }
    val total = Totals(
        rows.sumOf { it.totals.count }, rows.sumOf { it.totals.expense },
        rows.sumOf { it.totals.income }, rows.sumOf { it.totals.refund }, rows.sumOf { it.totals.moved }
    )
    val activeMonths = rows.count { it.totals.count > 0 }
    val peak = rows.maxByOrNull { it.totals.net }?.takeIf { it.totals.net > 0L }
}

data class DateSpan(val first: LocalDate, val last: LocalDate) {
    init { require(first <= last) }
    fun start(zone: ZoneId) = first.startMillis(zone)
    fun endExclusive(zone: ZoneId) = last.plusDays(1).startMillis(zone)
}

const val NET_EXPENSE_FILTER = "NET"

data class SearchFilter(
    val term: String = "",
    val month: YearMonth? = null,
    val day: LocalDate? = null,
    val span: DateSpan? = null,
    val type: String = "",
    val source: String = "",
    val category: String = "",
    val merchant: String = "",
    val account: String = "",
    val review: Boolean = false,
    val limit: Int = 100
) {
    fun start(zone: ZoneId) = day?.startMillis(zone) ?: month?.startMillis(zone) ?: span?.start(zone) ?: 0L
    fun end(zone: ZoneId) = day?.plusDays(1)?.startMillis(zone)
        ?: month?.plusMonths(1)?.startMillis(zone) ?: span?.endExclusive(zone) ?: Long.MAX_VALUE
}

data class SearchResult(val filter: SearchFilter, val days: List<DayGroup>, val totals: Totals)
