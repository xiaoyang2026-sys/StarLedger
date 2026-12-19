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

@Composable
internal fun SearchScreen(vm: LedgerViewModel, report: MonthReport, accounts: List<AccountBalance>, custom: List<CustomCategory>) {
    val active by vm.search.collectAsStateWithLifecycle()
    val query = active ?: return
    val results by vm.matches.collectAsStateWithLifecycle()
    val found = results?.takeIf { it.filter.copy(limit = 0) == query.copy(limit = 0) }
    val focus = LocalFocusManager.current
    val list = rememberLazyListState()
    var options by rememberSaveable { mutableStateOf(false) }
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
            Option("全部月份", query.month == null && query.day == null) { change(query.copy(day = null, month = null)) }
            Option(report.month.label(), query.month != null && query.day == null) { change(query.copy(month = report.month, day = null)) }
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
