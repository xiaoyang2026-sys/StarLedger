package com.autoledger.wechat.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.autoledger.wechat.ui.DailyExpensePoint
import com.autoledger.wechat.ui.MerchantRank
import com.autoledger.wechat.ui.MonthTrendPoint
import com.autoledger.wechat.ui.MonthlyUiState
import com.autoledger.wechat.ui.theme.ExpenseRed
import com.autoledger.wechat.ui.theme.IncomeGreen
import com.autoledger.wechat.ui.theme.WeChatGreen
import java.util.Locale

private val CHART_COLORS = listOf(
    Color(0xFF07C160),
    Color(0xFF2196F3),
    Color(0xFFFF9800),
    Color(0xFFE91E63),
    Color(0xFF9C27B0),
    Color(0xFF00BCD4),
    Color(0xFFFF5722),
    Color(0xFF607D8B)
)

@Composable
fun StatsTab(
    uiState: MonthlyUiState,
    onOpenBudgetDialog: () -> Unit,
    onSetCategoryBudget: (category: String, limit: Double) -> Unit,
    onPrevMonth: () -> Unit,
    onNextMonth: () -> Unit
) {
    var editingCatBudget by remember { mutableStateOf<Pair<String, Double>?>(null) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            MonthSummaryCard(
                uiState = uiState,
                onPrevMonth = onPrevMonth,
                onNextMonth = onNextMonth
            )
        }

        item {
            BudgetProgressCard(
                uiState = uiState,
                onEditBudget = onOpenBudgetDialog
            )
        }

        item {
            DailyExpenseBarChartCard(
                monthLabel = "${uiState.month.month}月",
                dailyExpenses = uiState.dailyExpenses,
                totalExpense = uiState.totalExpense
            )
        }

        item {
            SixMonthTrendCard(trend = uiState.sixMonthTrend)
        }

        item {
            TopMerchantsCard(merchants = uiState.topMerchants)
        }

        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(18.dp)
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "支出分类占比与子预算",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "点击分类设子预算",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }

                    if (uiState.expenseStats.isEmpty()) {
                        Text(
                            text = "本月暂无支出数据",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(180.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Canvas(modifier = Modifier.size(156.dp)) {
                                var startAngle = -90f
                                uiState.expenseStats.forEachIndexed { index, stat ->
                                    val sweep = stat.ratio * 360f
                                    if (sweep > 0f) {
                                        drawArc(
                                            color = CHART_COLORS[index % CHART_COLORS.size],
                                            startAngle = startAngle,
                                            sweepAngle = sweep,
                                            useCenter = false,
                                            style = Stroke(width = 34f, cap = StrokeCap.Butt)
                                        )
                                        startAngle += sweep
                                    }
                                }
                            }
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(
                                    text = "净支出",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = "¥${formatMoney(uiState.totalExpense)}",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }

                        uiState.expenseStats.forEachIndexed { index, stat ->
                            val color = CHART_COLORS[index % CHART_COLORS.size]
                            val hasSubBudget = stat.subBudget > 0.0
                            val subOver = hasSubBudget && stat.amount > stat.subBudget
                            val progress = if (hasSubBudget) {
                                (stat.amount / stat.subBudget).toFloat().coerceIn(0f, 1f)
                            } else {
                                stat.ratio
                            }

                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable {
                                        editingCatBudget = stat.category to stat.subBudget
                                    }
                                    .padding(vertical = 4.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = "${stat.category} (${stat.count}笔)",
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Medium
                                    )
                                    Text(
                                        text = if (hasSubBudget) {
                                            "¥${formatMoney(stat.amount)} / ¥${formatMoney(stat.subBudget)}"
                                        } else {
                                            "¥${formatMoney(stat.amount)}  ${String.format(Locale.CHINA, "%.1f%%", stat.ratio * 100)}"
                                        },
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = if (subOver) ExpenseRed else MaterialTheme.colorScheme.onSurface
                                    )
                                }
                                LinearProgressIndicator(
                                    progress = { progress },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(8.dp)
                                        .clip(RoundedCornerShape(4.dp)),
                                    color = if (subOver) ExpenseRed else color,
                                    trackColor = MaterialTheme.colorScheme.surfaceVariant
                                )
                                if (hasSubBudget) {
                                    val diff = stat.subBudget - stat.amount
                                    Text(
                                        text = if (diff >= 0) {
                                            "子预算还剩 ¥${formatMoney(diff)}"
                                        } else {
                                            "子预算已超支 ¥${formatMoney(-diff)}"
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (diff < 0) ExpenseRed else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    editingCatBudget?.let { (cat, currentLimit) ->
        CategoryBudgetDialog(
            category = cat,
            currentLimit = currentLimit,
            onDismiss = { editingCatBudget = null },
            onSave = { limit ->
                onSetCategoryBudget(cat, limit)
                editingCatBudget = null
            }
        )
    }
}

@Composable
private fun CategoryBudgetDialog(
    category: String,
    currentLimit: Double,
    onDismiss: () -> Unit,
    onSave: (Double) -> Unit
) {
    var text by remember {
        mutableStateOf(
            if (currentLimit > 0) String.format(Locale.CHINA, "%.0f", currentLimit) else ""
        )
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("设置「$category」月度子预算") },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { input ->
                    if (input.isEmpty() || input.matches(Regex("""^\d*\.?\d{0,2}$"""))) {
                        text = input
                    }
                },
                label = { Text("预算上限 (元)") },
                prefix = { Text("¥ ") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            Button(onClick = { onSave(text.toDoubleOrNull() ?: 0.0) }) {
                Text("保存")
            }
        },
        dismissButton = {
            Row {
                if (currentLimit > 0) {
                    TextButton(onClick = { onSave(0.0) }) {
                        Text("清除", color = ExpenseRed)
                    }
                }
                TextButton(onClick = onDismiss) {
                    Text("取消")
                }
            }
        }
    )
}

@Composable
private fun SixMonthTrendCard(trend: List<MonthTrendPoint>) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(18.dp)
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "近 6 个月收支趋势",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(8.dp).clip(CircleShape).background(ExpenseRed))
                        Spacer(Modifier.width(4.dp))
                        Text("支出", style = MaterialTheme.typography.labelSmall)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(8.dp).clip(CircleShape).background(IncomeGreen))
                        Spacer(Modifier.width(4.dp))
                        Text("收入", style = MaterialTheme.typography.labelSmall)
                    }
                }
            }

            val maxVal = trend.maxOfOrNull { maxOf(it.expense, it.income) } ?: 0.0
            if (trend.isEmpty() || maxVal <= 0.0) {
                Text(
                    text = "记账满多个月后，这里会自动绘出近半年收支变化曲线。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                val safeMax = maxVal.coerceAtLeast(1.0)
                val gridColor = MaterialTheme.colorScheme.surfaceVariant

                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(140.dp)
                        .padding(horizontal = 8.dp, vertical = 6.dp)
                ) {
                    val w = size.width
                    val h = size.height
                    val stepX = if (trend.size > 1) w / (trend.size - 1) else w

                    // Subtle horizontal grid lines
                    for (g in 0..2) {
                        val y = h * g / 2f
                        drawLine(gridColor, Offset(0f, y), Offset(w, y), strokeWidth = 2f)
                    }

                    val expPath = Path()
                    val incPath = Path()

                    trend.forEachIndexed { idx, pt ->
                        val x = idx * stepX
                        val yExp = h - (pt.expense / safeMax).toFloat() * (h - 12f) - 6f
                        val yInc = h - (pt.income / safeMax).toFloat() * (h - 12f) - 6f
                        if (idx == 0) {
                            expPath.moveTo(x, yExp)
                            incPath.moveTo(x, yInc)
                        } else {
                            expPath.lineTo(x, yExp)
                            incPath.lineTo(x, yInc)
                        }
                    }

                    drawPath(
                        path = incPath,
                        color = IncomeGreen,
                        style = Stroke(width = 5f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                    )
                    drawPath(
                        path = expPath,
                        color = ExpenseRed,
                        style = Stroke(width = 6f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                    )

                    trend.forEachIndexed { idx, pt ->
                        val x = idx * stepX
                        val yExp = h - (pt.expense / safeMax).toFloat() * (h - 12f) - 6f
                        val yInc = h - (pt.income / safeMax).toFloat() * (h - 12f) - 6f
                        drawCircle(IncomeGreen, radius = 6f, center = Offset(x, yInc))
                        drawCircle(ExpenseRed, radius = 7f, center = Offset(x, yExp))
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    trend.forEach { pt ->
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                text = pt.month.shortLabel(),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = if (pt.expense > 0) "¥${pt.expense.toInt()}" else "-",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Medium,
                                color = ExpenseRed
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TopMerchantsCard(merchants: List<MerchantRank>) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(18.dp)
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "“吞金兽”商户排行 Top 10",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )

            if (merchants.isEmpty()) {
                Text(
                    text = "本月暂无商户支出排行。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                val topAmount = merchants.first().amount.coerceAtLeast(1.0)
                merchants.forEachIndexed { index, item ->
                    val rankColor = when (index) {
                        0 -> Color(0xFFE53935)
                        1 -> Color(0xFFFF7043)
                        2 -> Color(0xFFFFA726)
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(22.dp)
                                    .clip(CircleShape)
                                    .background(rankColor.copy(alpha = 0.15f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "${index + 1}",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = rankColor
                                )
                            }
                            Spacer(Modifier.width(10.dp))
                            Text(
                                text = item.merchant,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = "${item.count}笔 · ¥${formatMoney(item.amount)}",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        LinearProgressIndicator(
                            progress = { (item.amount / topAmount).toFloat().coerceIn(0f, 1f) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(3.dp)),
                            color = rankColor,
                            trackColor = MaterialTheme.colorScheme.surfaceVariant
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DailyExpenseBarChartCard(
    monthLabel: String,
    dailyExpenses: List<DailyExpensePoint>,
    totalExpense: Double
) {
    val maxPoint = remember(dailyExpenses) { dailyExpenses.maxByOrNull { it.amount } }
    val maxAmount = (maxPoint?.amount ?: 0.0).coerceAtLeast(1.0)
    val activeDays = remember(dailyExpenses) { dailyExpenses.count { it.amount > 0 } }
    var selectedDay by remember(dailyExpenses) {
        mutableStateOf(maxPoint?.takeIf { it.amount > 0 }?.dayOfMonth)
    }
    val selectedPoint = dailyExpenses.firstOrNull { it.dayOfMonth == selectedDay }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(18.dp)
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "每日支出对比",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                if (activeDays > 0) {
                    Text(
                        text = "有消费日均 ¥${formatMoney(totalExpense / activeDays)}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            if (totalExpense <= 0.0) {
                Text(
                    text = "本月暂无支出记录，消费后将在此展示每日柱状图对比。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                if (selectedPoint != null) {
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "${monthLabel}${selectedPoint.dayOfMonth}日（点击柱子切换）",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                            Text(
                                text = "¥${formatMoney(selectedPoint.amount)} · ${selectedPoint.count}笔",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        }
                    }
                }

                val scrollState = rememberScrollState()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(scrollState)
                        .padding(top = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.Bottom
                ) {
                    dailyExpenses.forEach { point ->
                        val isSelected = point.dayOfMonth == selectedDay
                        val isPeak = maxPoint != null && point.dayOfMonth == maxPoint.dayOfMonth && point.amount > 0
                        val barFraction = (point.amount / maxAmount).toFloat().coerceIn(0f, 1f)
                        val barHeightDp = if (point.amount > 0) (barFraction * 116f).coerceAtLeast(8f) else 3f
                        val barColor = when {
                            isSelected -> WeChatGreen
                            isPeak -> Color(0xFFFF7043)
                            point.amount > 0 -> Color(0xFF81C784)
                            else -> MaterialTheme.colorScheme.surfaceVariant
                        }

                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier
                                .width(26.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .clickable { selectedDay = point.dayOfMonth }
                                .padding(vertical = 2.dp)
                        ) {
                            Text(
                                text = if (point.amount > 0 && (isSelected || isPeak)) {
                                    if (point.amount >= 100) "${point.amount.toInt()}" else String.format(Locale.CHINA, "%.0f", point.amount)
                                } else {
                                    ""
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = if (isPeak && !isSelected) Color(0xFFE64A19) else MaterialTheme.colorScheme.primary,
                                maxLines = 1
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Box(
                                modifier = Modifier
                                    .height(120.dp)
                                    .fillMaxWidth(),
                                contentAlignment = Alignment.BottomCenter
                            ) {
                                Box(
                                    modifier = Modifier
                                        .width(14.dp)
                                        .height(barHeightDp.dp)
                                        .clip(RoundedCornerShape(topStart = 5.dp, topEnd = 5.dp))
                                        .background(barColor)
                                )
                            }
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = "${point.dayOfMonth}",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                                color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}
