package com.autoledger.wechat.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.automirrored.rounded.ManageSearch
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.autoledger.wechat.ui.*
import com.autoledger.wechat.ui.components.*
import com.autoledger.wechat.ui.theme.Gold
import com.autoledger.wechat.ui.theme.LocalAmountsHidden
import com.autoledger.wechat.ui.theme.Mint
import java.time.LocalDate
import java.time.YearMonth
import kotlin.math.abs

@Composable
internal fun AnnualPage(vm: LedgerViewModel, report: MonthReport, onBack: () -> Unit) {
    var year by rememberSaveable(report.book.id) { mutableIntStateOf(report.month.year) }
    val stream = remember(year, report.book.id) { vm.annual(report.book.id, year) }
    val result by stream.collectAsStateWithLifecycle(initialValue = null)
    val yearData = result?.takeIf { it.year == year }
    val hidden = LocalAmountsHidden.current
    var showEmpty by rememberSaveable { mutableStateOf(false) }
    val expenseColor = Color(0xFFF1AC53)
    val start = LocalDate.of(year, 1, 1)
    LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(11.dp),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 26.dp)) {
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center) {
                ActionIcon(Icons.Rounded.ChevronLeft, "上一年") { if (year > 1970) year-- }
                Text("${year} 年", fontSize = 19.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 16.dp))
                ActionIcon(Icons.Rounded.ChevronRight, "下一年") { if (year < 9998) year++ }
            }
        }
        if (yearData == null) {
            item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            return@LazyColumn
        }
        val total = yearData.total
        val high = yearData.months.maxOf { maxOf(1L, it.totals.income, abs(it.totals.net)) }
        item {
            val planet = roomForPlanet(total.balance)
            NightCard(artwork = planet) {
                StarAmount(total.balance, "全年结余", vm::toggleHidden, planet)
                Spacer(Modifier.height(14.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    StarValue("全年收入", total.income, Mint)
                    StarValue("全年净支出", total.net, Gold)
                }
                Spacer(Modifier.height(15.dp))
                HorizontalDivider(color = Color.White.copy(alpha = .16f))
                Spacer(Modifier.height(11.dp))
                Text("${yearData.activeMonths} 个月有记录    ${total.count} 笔    退款及报销 ${cash(total.refund)}",
                    fontSize = 12.sp, color = Color(0xFFCBE3EA))
            }
        }
        item {
            Panel {
                MenuLine("查全年明细", Icons.AutoMirrored.Rounded.ManageSearch, report.book.name) {
                    vm.filter(SearchFilter(span = DateSpan(start, start.plusYears(1).minusDays(1))))
                }
                if (yearData.peak != null && !hidden) {
                    Spacer(Modifier.height(6.dp))
                    Caption("${yearData.peak.monthNumber} 月净支出最高，共 ${cash(yearData.peak.totals.net)}。")
                }
            }
        }
        item {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("月度收支", Modifier.weight(1f), fontSize = 17.sp, fontWeight = FontWeight.Bold)
                Box(Modifier.size(9.dp).background(colors.primary, CircleShape))
                Caption("  收入    ")
                Box(Modifier.size(9.dp).background(expenseColor, CircleShape))
                Caption("  净支出")
            }
        }
        val visible = yearData.months.asReversed().filter { showEmpty || it.totals.count > 0 }
        if (yearData.activeMonths == 0) {
            item { Panel { Caption("这一年还没有已入账的交易。可切换年份，或点下方按钮查看空白月份。") } }
        }
        items(visible, key = { it.monthNumber }) { month ->
            val t = month.totals
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(colors.surface)
                    .clickable {
                        vm.selectMonth(YearMonth.of(year, month.monthNumber))
                        onBack()
                    }.padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.width(48.dp)) {
                    Text("${month.monthNumber} 月", fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                    Caption("${t.count} 笔")
                }
                if (t.count == 0 || hidden) {
                    Caption(if (hidden) "金额已隐藏" else "暂无账单", Modifier.weight(1f))
                } else {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        listOf(t.income to colors.primary, t.net to expenseColor).forEach { (value, tint) ->
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Box(Modifier.weight(1f)) { Track(abs(value).toFloat() / high, tint) }
                                Text(cash(value), fontSize = 13.sp, textAlign = TextAlign.End,
                                    modifier = Modifier.widthIn(min = 95.dp), fontWeight = FontWeight.Medium)
                            }
                        }
                        Caption("结余 ${cash(t.balance)}")
                    }
                }
                Icon(Icons.Rounded.ChevronRight, null, Modifier.size(18.dp), tint = colors.outline)
            }
        }
        if (yearData.activeMonths < 12) {
            item {
                TextButton({ showEmpty = !showEmpty }, Modifier.fillMaxWidth()) {
                    Text(if (showEmpty) "收起空白月份" else "显示空白月份（${12 - yearData.activeMonths}）")
                }
            }
        }
        item { Caption("点月份查看当月报告。仅统计已入账的交易，内部转账本金不计入收支。") }
    }
}
