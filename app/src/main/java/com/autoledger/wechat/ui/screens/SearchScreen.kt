package com.autoledger.wechat.ui.screens

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.autoledger.wechat.data.*
import com.autoledger.wechat.ui.*
import com.autoledger.wechat.ui.theme.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.autoledger.wechat.ui.components.*
import java.time.LocalDate
import java.time.YearMonth
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalContext
import android.app.DatePickerDialog
import java.time.format.DateTimeFormatter

@Composable
internal fun SearchScreen(vm: LedgerViewModel, report: MonthReport, accounts: List<AccountBalance>, custom: List<CustomCategory>) {
    val active by vm.search.collectAsStateWithLifecycle()
    val query = active ?: return
    val results by vm.matches.collectAsStateWithLifecycle()
    val found = results?.takeIf { it.filter.copy(limit = 0) == query.copy(limit = 0) }
    val focus = LocalFocusManager.current
    val list = rememberLazyListState()
    var options by rememberSaveable { mutableStateOf(false) }
    var datePicker by rememberSaveable { mutableStateOf(false) }
    val hasFilter = query.source.isNotBlank() || query.category.isNotBlank() || query.account.isNotBlank()
    fun change(value: SearchFilter) = vm.filter(value.copy(limit = 100))
    LaunchedEffect(query.copy(limit = 0)) { list.scrollToItem(0) }
    BackHeader("查账", { vm.filter(null) }) {
        TextButton({ change(SearchFilter()) }) { Text("重置") }
    }
    Column(Modifier.padding(horizontal = 16.dp).imePadding(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        OutlinedTextField(
            query.term, { if (it.length <= 100) change(query.copy(term = it)) }, Modifier.fillMaxWidth(),
            placeholder = { Text("商户、分类、备注或金额", fontSize = 15.sp) },
            leadingIcon = { Icon(Icons.Rounded.Search, null) },
            trailingIcon = { if (query.term.isNotEmpty()) ActionIcon(Icons.Rounded.Close, "清空") { change(query.copy(term = "")) } },
            singleLine = true, shape = RoundedCornerShape(18.dp)
        )
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            Option("筛选", hasFilter, icon = Icons.Rounded.Tune) { focus.clearFocus(); options = true }
            val span = query.span
            Option(span?.let { "${it.first.format(shortDate)} 至 ${it.last.format(shortDate)}" } ?: "日期",
                span != null, icon = Icons.Rounded.CalendarMonth) {
                focus.clearFocus()
                datePicker = true
            }
            Option("全部月份", query.month == null && query.day == null && span == null) {
                change(query.copy(day = null, month = null, span = null))
            }
            Option(report.month.label(), query.month != null && query.day == null) {
                change(query.copy(month = report.month, day = null, span = null))
            }
            query.day?.let { Option("${it.dayOfMonth} 日 ×", true) { change(query.copy(day = null, month = YearMonth.from(it))) } }
            if (query.merchant.isNotBlank()) Option(query.merchant.take(24) + " ×", true) { change(query.copy(merchant = "")) }
            if (query.category.isNotBlank()) Option(query.category.take(20) + " ×", true) { change(query.copy(category = "")) }
            if (query.source.isNotBlank()) Option(TransactionSource.labels[query.source] + " ×", true) { change(query.copy(source = "")) }
            if (query.account.isNotBlank()) Option(accountName(query.account, accounts) + " ×", true) { change(query.copy(account = "")) }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            Option("全部", query.type.isEmpty() && !query.review) { change(query.copy(type = "", review = false)) }
            Option("净支出", query.type == NET_EXPENSE_FILTER) {
                change(query.copy(type = if (query.type == NET_EXPENSE_FILTER) "" else NET_EXPENSE_FILTER))
            }
            TransactionType.labels.forEach { (type, label) ->
                Option(label, query.type == type) { change(query.copy(type = if (query.type == type) "" else type)) }
            }
            Option("待核对", query.review) { change(query.copy(review = !query.review)) }
        }
        if (found == null) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
        } else {
            val total = found.totals
            val summary = buildList {
                add("${total.count} 笔")
                if (total.expense > 0 || total.refund > 0) add("净支 ${cash(total.net)}")
                if (total.income > 0) add("收入 ${cash(total.income)}")
                if (total.moved > 0) add("转账 ${cash(total.moved)}")
            }.joinToString("    ")
            Text(summary, fontSize = 13.sp, color = colors.primary, fontWeight = FontWeight.SemiBold)
            LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(bottom = 22.dp)) {
                if (total.count == 0) {
                    item {
                        Panel {
                            Text("没找到符合条件的账单", fontWeight = FontWeight.Medium)
                            TextButton({ change(SearchFilter()) }) { Text("查看全部明细") }
                        }
                    }
                }
                ledgerRows(found.days, report.today, accounts) { focus.clearFocus(); vm.edit(it) }
                if (found.filter.limit < total.count) {
                    item {
                        OutlinedButton(
                            { vm.filter(query.copy(limit = query.limit + 100)) }, Modifier.fillMaxWidth(),
                            enabled = found.filter.limit == query.limit
                        ) { Text("继续加载") }
                    }
                }
            }
        }
    }
    if (datePicker) {
        SpanDialog(query, report.today, { datePicker = false }) { selected ->
            datePicker = false
            change(query.copy(day = null, month = null, span = selected))
        }
    }
    if (options) {
        var category by remember { mutableStateOf(query.category) }
        var account by remember { mutableStateOf(query.account) }
        var source by remember { mutableStateOf(query.source) }
        val names = (categories(TransactionType.EXPENSE, custom) + categories(TransactionType.INCOME, custom) +
            Accounts.movements.keys + report.categories.map { it.name }).distinct()
        Sheet("筛选账单", { options = false }) {
            Picker("账户", account, mapOf("" to "全部账户") + accounts.associate { it.account.key to it.account.name }) { account = it }
            Picker("来源", source, mapOf("" to "全部来源") + TransactionSource.labels) { source = it }
            Picker("分类", category, mapOf("" to "全部分类") + names.associateWith { it }) { category = it }
            Button(
                { change(query.copy(category = category, account = account, source = source)); options = false },
                Modifier.fillMaxWidth()
            ) { Text("应用筛选") }
        }
    }
}

private val shortDate = DateTimeFormatter.ofPattern("yy.MM.dd")

@Composable
private fun SpanDialog(query: SearchFilter, today: LocalDate, close: () -> Unit, apply: (DateSpan) -> Unit) {
    val context = LocalContext.current
    var from by rememberSaveable {
        mutableLongStateOf((query.span?.first ?: query.day ?: query.month?.atDay(1) ?: today.withDayOfMonth(1)).toEpochDay())
    }
    var through by rememberSaveable {
        mutableLongStateOf((query.span?.last ?: query.day ?: query.month?.atEndOfMonth() ?: today).toEpochDay())
    }
    fun choose(day: Long, set: (Long) -> Unit) {
        val date = LocalDate.ofEpochDay(day)
        val picker = DatePickerDialog(context, { _, y, m, d ->
            set(LocalDate.of(y, m + 1, d).toEpochDay())
        }, date.year, date.monthValue - 1, date.dayOfMonth)
        picker.datePicker.minDate = 0L
        picker.show()
    }
    val first = LocalDate.ofEpochDay(from)
    val last = LocalDate.ofEpochDay(through)
    val quarter = today.withMonth((today.monthValue - 1) / 3 * 3 + 1).withDayOfMonth(1)
    val presets = listOf(
        "近 7 天" to DateSpan(today.minusDays(6), today),
        "近 30 天" to DateSpan(today.minusDays(29), today),
        "上月" to DateSpan(today.minusMonths(1).withDayOfMonth(1), today.withDayOfMonth(1).minusDays(1)),
        "本季度" to DateSpan(quarter, quarter.plusMonths(3).minusDays(1)),
        "今年" to DateSpan(today.withDayOfYear(1), today.withMonth(12).withDayOfMonth(31)),
        "去年" to DateSpan(today.minusYears(1).withDayOfYear(1), today.withDayOfYear(1).minusDays(1))
    )
    InputDialog("选择日期范围", from <= through, close, { apply(DateSpan(first, last)) }, "应用日期") {
        for (pair in presets.chunked(2)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                pair.forEach { (name, period) ->
                    Option(name, first == period.first && last == period.last, Modifier.weight(1f), compact = true) {
                        from = period.first.toEpochDay()
                        through = period.last.toEpochDay()
                    }
                }
            }
        }
        MenuLine("起始日", Icons.Rounded.DateRange, value = first.toString()) { choose(from) { from = it } }
        MenuLine("截止日", Icons.Rounded.DateRange, value = last.toString()) { choose(through) { through = it } }
        if (from > through) Caption("截止日不能早于起始日", color = colors.error)
        else Caption("包含首尾两天，共 ${through - from + 1} 天。")
    }
}
