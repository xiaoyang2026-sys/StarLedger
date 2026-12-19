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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import java.util.Locale
import kotlin.math.abs

private val palette = listOf(
    Color(0xFF159B82), Color(0xFF6296E7), Color(0xFFF1AF54), Color(0xFF9B81E0),
    Color(0xFFEB768B), Color(0xFF45B8CA), Color(0xFFA5B660), Color(0xFFAE8576)
)

@Composable
internal fun StatsTab(report: MonthReport, vm: LedgerViewModel, open: (Page) -> Unit) {
    var income by rememberSaveable { mutableStateOf(false) }
    val totals = report.totals
    val hidden = LocalAmountsHidden.current
    val data = if (income) report.incomeCategories else report.categories
    val type = if (income) TransactionType.INCOME else NET_EXPENSE_FILTER
    val elapsed = if (report.isCurrent) report.today.dayOfMonth else report.month.lengthOfMonth()
    val last = report.trend[4]
    val change = totals.net - last.expense
    val peak = report.days.maxByOrNull { it.totals.net }?.takeIf { it.totals.net > 0 }
    LazyColumn(
        Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 26.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            NightCard(artwork = false) {
                StarAmount(totals.balance, "${report.month.monthValue} 月结余", vm::toggleHidden) {
                    Spacer(Modifier.weight(1f))
                    Row(Modifier.clip(CircleShape).background(Color.White.copy(alpha = .11f))
                        .clickable { open(Page.ANNUAL) }.padding(horizontal = 11.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text("年度报告", fontSize = 12.sp, color = Mint, fontWeight = FontWeight.SemiBold)
                        Icon(Icons.Rounded.ChevronRight, null, Modifier.size(15.dp), tint = Mint)
                    }
                }
                Spacer(Modifier.height(14.dp))
                Row(Modifier.fillMaxWidth()) {
                    StarValue("收入", totals.income, Mint)
                    StarValue("净支出", totals.net, Gold)
                }
                Spacer(Modifier.height(14.dp))
                HorizontalDivider(color = Color.White.copy(alpha = .14f))
                Spacer(Modifier.height(11.dp))
                Text("日均净支出 ${cash(totals.net / elapsed)}    退款及报销 ${cash(totals.refund)}",
                    fontSize = 12.sp, color = Color(0xFFCBE3EA))
            }
        }
        if (hidden) {
            item { Panel { MenuLine("显示分析图表", Icons.Rounded.Visibility, "金额已隐藏", onClick = vm::toggleHidden) } }
            return@LazyColumn
        }
        item {
            Panel {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("分类构成", fontSize = 17.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    Option("支出", !income) { income = false }
                    Spacer(Modifier.width(6.dp))
                    Option("收入", income) { income = true }
                }
                if (data.isEmpty()) {
                    Spacer(Modifier.height(14.dp))
                    Caption(if (income) "这个月还没有收入" else "这个月还没有支出")
                } else {
                    Distribution(data)
                    data.forEachIndexed { i, stat ->
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable {
                                vm.filter(SearchFilter(month = report.month, category = stat.name, type = type))
                            }.padding(vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(Modifier.size(10.dp).background(palette[i % palette.size], CircleShape))
                            Spacer(Modifier.width(10.dp))
                            Text(stat.name, Modifier.weight(1f), fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Caption("${stat.count} 笔   ${String.format(Locale.CHINA, "%.1f%%", stat.ratio * 100)}")
                            Spacer(Modifier.width(14.dp))
                            Text(cash(stat.amount), fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                            Icon(Icons.Rounded.ChevronRight, null, Modifier.size(17.dp), tint = colors.outline)
                        }
                    }
                    if (data.any { it.amount < 0 }) Caption("净退款单列，占比按正金额计算。")
                }
            }
        }
        item {
            Panel {
                TitleRow("每日净支出", "预算管理") { open(Page.BUDGET) }
                Spacer(Modifier.height(12.dp))
                DailyBars(report) { day -> vm.filter(SearchFilter(day = day, type = NET_EXPENSE_FILTER)) }
                if (peak != null) {
                    Spacer(Modifier.height(12.dp))
                    Caption("${peak.date.dayOfMonth} 日支出最高，净支出 ${cash(peak.totals.net)}。")
                }
            }
        }
        item {
            Panel {
                TitleRow("近半年收支")
                Spacer(Modifier.height(10.dp))
                Trend(report.trend, vm::selectMonth)
                if (last.count > 0 && totals.count > 0) {
                    val previous = if (report.isCurrent) "上月整月" else "上月"
                    val difference = when {
                        change == 0L -> "持平"
                        change > 0 -> "多 ${cash(change)}"
                        else -> "少 ${cash(-change)}"
                    }
                    Spacer(Modifier.height(14.dp))
                    Caption("本期净支出比$previous$difference")
                }
            }
        }
        if (report.merchants.isNotEmpty()) {
            item {
                Panel {
                    TitleRow("常去商户")
                    report.merchants.forEach { stat ->
                        Column(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable {
                                vm.filter(SearchFilter(month = report.month, merchant = stat.name, type = NET_EXPENSE_FILTER))
                            }.padding(vertical = 9.dp),
                            verticalArrangement = Arrangement.spacedBy(7.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(stat.name, Modifier.weight(1f), fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Caption("${stat.count} 笔    ")
                                Text(cash(stat.amount), fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                            }
                            Track(stat.amount.toFloat() / report.merchants.first().amount)
                        }
                    }
                }
            }
        }
        if (totals.moved > 0L) {
            item {
                Panel {
                    MenuLine("账户间转账", Icons.Rounded.SwapHoriz, "只计资金流动", cash(totals.moved)) {
                        vm.filter(SearchFilter(month = report.month, type = TransactionType.TRANSFER))
                    }
                }
            }
        }
    }
}

@Composable
private fun Distribution(rows: List<Breakdown>) {
    val positive = rows.filter { it.amount > 0 }
    val top = positive.firstOrNull() ?: return
    Row(Modifier.fillMaxWidth().padding(vertical = 19.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(20.dp)) {
        Box(Modifier.weight(1f).aspectRatio(1f), contentAlignment = Alignment.Center) {
            Canvas(Modifier.fillMaxSize().padding(10.dp)) {
                var start = -90f
                val stroke = Stroke(15.dp.toPx(), cap = StrokeCap.Butt)
                positive.forEachIndexed { index, item ->
                    val angle = item.ratio * 360f
                    val gap = if (positive.size == 1) 0f else minOf(2f, angle * .12f)
                    drawArc(palette[index % palette.size], start + gap / 2, angle - gap, false, style = stroke)
                    start += angle
                }
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(String.format(Locale.CHINA, "%.1f%%", top.ratio * 100), fontWeight = FontWeight.Bold,
                    fontSize = if (top.ratio > .999f) 18.sp else 21.sp)
                Caption("最高占比")
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(7.dp)) {
            Caption("共 ${rows.size} 个分类")
            Text(top.name, fontWeight = FontWeight.Bold, fontSize = 19.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(cash(top.amount), fontWeight = FontWeight.SemiBold, fontSize = 16.sp, color = colors.primary)
            Caption("共 ${top.count} 笔")
        }
    }
}

@Composable
private fun DailyBars(report: MonthReport, detail: (LocalDate) -> Unit) {
    var selected by rememberSaveable(report.month.toString()) { mutableIntStateOf(0) }
    val high = report.days.maxOfOrNull { abs(it.totals.net) }?.coerceAtLeast(1) ?: 1
    val days = report.month.lengthOfMonth()
    val active = if (selected == 0) report.today.dayOfMonth.coerceAtMost(days) else selected
    val date = report.month.atDay(active)
    val value = report.daily[date]?.totals?.net ?: 0L
    val tick = colors.outlineVariant
    Row(Modifier.fillMaxWidth().height(112.dp).drawBehind {
        for (i in 0..3) {
            val y = size.height * i / 3
            drawLine(tick, Offset(0f, y), Offset(size.width, y), 1f)
        }
    }, verticalAlignment = Alignment.Bottom) {
        for (day in 1..days) {
            val amount = report.daily[report.month.atDay(day)]?.totals?.net ?: 0L
            Box(Modifier.weight(1f).fillMaxHeight().semantics {
                contentDescription = "${day}日净支出${Money.format(amount)}元"
            }.clickable { selected = day }.padding(horizontal = 1.dp), contentAlignment = Alignment.BottomCenter) {
                Box(Modifier.fillMaxWidth().fillMaxHeight(maxOf(.018f, abs(amount).toFloat() / high))
                    .clip(RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp)).background(when {
                        day == active -> colors.tertiary
                        amount < 0 -> colors.secondary
                        amount == 0L -> tick
                        else -> colors.primary
                    }))
            }
        }
    }
    Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        listOf(1, 8, 15, 22, days).forEach { Caption("$it") }
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text("${active} 日  ${cash(value)}", Modifier.weight(1f), fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        TextButton({ detail(date) }) { Text("查看明细") }
    }
    if (report.days.any { it.totals.net < 0 }) Caption("蓝色代表退款或报销超过支出的日期")
}

@Composable
private fun Trend(rows: List<TrendPoint>, click: (YearMonth) -> Unit) {
    val peak = rows.maxOf { maxOf(abs(it.expense), it.income, 1L) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
        rows.forEach { item ->
            Column(Modifier.weight(1f).semantics {
                contentDescription = "${item.month.label()}，收入 ${Money.format(item.income)} 元，净支出 ${Money.format(item.expense)} 元"
            }.clip(RoundedCornerShape(10.dp)).clickable { click(item.month) }.padding(vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally) {
                Row(Modifier.height(105.dp), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.Bottom) {
                    listOf(item.income to colors.primary, item.expense to if (item.expense < 0) colors.secondary else Color(0xFFF1AD58)).forEach { (value, tint) ->
                        Box(Modifier.width(10.dp).fillMaxHeight(maxOf(.025f, abs(value).toFloat() / peak))
                            .clip(RoundedCornerShape(4.dp)).background(if (value == 0L) colors.outlineVariant else tint))
                    }
                }
                Spacer(Modifier.height(7.dp))
                Caption("${item.month.monthValue}月")
            }
        }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(9.dp).background(colors.primary, CircleShape))
        Caption("  收入     ")
        Box(Modifier.size(9.dp).background(Color(0xFFF1AD58), CircleShape))
        Caption("  净支出")
        if (rows.any { it.expense < 0L }) {
            Spacer(Modifier.width(14.dp))
            Box(Modifier.size(9.dp).background(colors.secondary, CircleShape))
            Caption("  净退款")
        }
    }
}
