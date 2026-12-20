package com.autoledger.wechat.ui.screens

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.FactCheck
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
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.rememberTextMeasurer
import com.autoledger.wechat.R
import com.autoledger.wechat.service.WeChatPayAccessibilityService
import com.autoledger.wechat.service.IncomingPacketHints
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs

@Composable
internal fun LedgerHome(
    report: MonthReport, vm: LedgerViewModel, accounts: List<AccountBalance>, pending: Int,
    bills: List<UpcomingBill>, access: Boolean, connected: Boolean, page: (Page) -> Unit,
    calendar: () -> Unit, files: (LedgerFile) -> Unit
) {
    val receivedPacket by IncomingPacketHints.current.collectAsStateWithLifecycle()
    val packetHint by WeChatPayAccessibilityService.packetHint.collectAsStateWithLifecycle()
    val screenService by WeChatPayAccessibilityService.isConnected.collectAsStateWithLifecycle()
    val identifying = vm.automation && vm.sources.isNotEmpty() && (access && connected ||
        screenService && com.autoledger.wechat.service.WeChatNotificationListenerService.WECHAT_PACKAGE in vm.sources)
    val upcoming = bills.firstOrNull { it.subscription.enabled && !it.recordedThisMonth && it.daysAway <= 2L }
    val state = rememberLazyListState()
    val section = "${report.book.id}:${report.month}"
    var lastSection by rememberSaveable { mutableStateOf(section) }
    LaunchedEffect(section) {
        if (lastSection != section) state.scrollToItem(0)
        lastSection = section
    }
    LazyColumn(
        Modifier.fillMaxSize(), state,
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 22.dp)
    ) {
        item {
            MonthlyHero(report, vm::toggleHidden) { page(Page.BUDGET) }
            Spacer(Modifier.height(13.dp))
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(colors.surface)
                    .padding(horizontal = 4.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                HomeShortcut(
                    Icons.Rounded.Bolt, "自动记账",
                    if (identifying) colors.primary else colors.tertiary
                ) { page(Page.AUTOMATION) }
                ShortcutDivider()
                HomeShortcut(Icons.Rounded.CalendarMonth, "账单日历", colors.secondary, calendar)
                ShortcutDivider()
                HomeShortcut(Icons.Rounded.DocumentScanner, "识别截图", colors.tertiary) { if (!vm.fileBusy) files(LedgerFile.PHOTO) }
                ShortcutDivider()
                HomeShortcut(Icons.Rounded.FileDownload, "导入账单", colors.primary) { files(LedgerFile.STATEMENT) }
            }
        }
        val invitation = receivedPacket
        if (invitation != null && invitation.ledger == report.book.id &&
            android.os.SystemClock.elapsedRealtime() - invitation.time in 0..1_800_000L) {
            item {
                Row(Modifier.fillMaxWidth().padding(top = 10.dp).clip(RoundedCornerShape(16.dp))
                    .background(colors.primaryContainer).padding(start = 12.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.CardGiftcard, null, Modifier.size(20.dp), tint = colors.primary)
                    Column(Modifier.weight(1f).padding(horizontal = 8.dp, vertical = 10.dp)) {
                        Text(if (invitation.opened) "待核对红包金额" else "收到微信红包",
                            color = colors.onPrimaryContainer, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        Text(if (invitation.opened) "可打开微信红包详情补全" else "领取后再确认收入",
                            fontSize = 12.sp, color = colors.onPrimaryContainer)
                    }
                    TextButton(vm::addReceivedPacket) { Text("补记收入") }
                    ActionIcon(Icons.Rounded.Close, "关闭收红包提醒", action = vm::dismissIncoming)
                }
            }
        }
        val hint = packetHint
        if (hint != null && hint.first == report.book.id && System.currentTimeMillis() - hint.second in 0..1_800_000L) {
            item {
                Row(Modifier.fillMaxWidth().padding(top = 10.dp).clip(RoundedCornerShape(16.dp))
                    .background(colors.primaryContainer).padding(start = 14.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text("红包金额未显示", Modifier.weight(1f), color = colors.onPrimaryContainer, fontSize = 13.sp)
                    TextButton(vm::addPacket) { Text("补记红包") }
                    ActionIcon(Icons.Rounded.Close, "关闭红包提醒", action = { WeChatPayAccessibilityService.dismissHint() })
                }
            }
        }
        if (pending > 0 || report.reviewCount > 0) {
            item {
                val label = if (pending > 0) "有 $pending 笔资金变动待确认" else "${report.reviewCount} 笔账单待核对"
                HintLine(Icons.AutoMirrored.Rounded.FactCheck, label, "核对") {
                    if (pending > 0) page(Page.INBOX) else vm.filter(SearchFilter(month = report.month, review = true))
                }
            }
        }
        if (report.isCurrent && upcoming != null) {
            item {
                val day = if (upcoming.daysAway == 0L) "今天" else "${upcoming.daysAway} 天后"
                HintLine(Icons.Rounded.EventRepeat, "${upcoming.subscription.name} · $day 到期  ${cash(upcoming.subscription.amountFen)}", "查看") {
                    page(Page.SUBSCRIPTIONS)
                }
            }
        }
        item {
            Row(Modifier.fillMaxWidth().padding(top = 11.dp, bottom = 1.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("账单明细", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                Spacer(Modifier.width(8.dp))
                Caption("${report.totals.count} 笔")
                Spacer(Modifier.weight(1f))
                TextButton({ vm.filter(SearchFilter(month = report.month)) }) {
                    Icon(Icons.Rounded.Tune, null, Modifier.size(17.dp))
                    Spacer(Modifier.width(5.dp))
                    Text("筛选", fontSize = 13.sp)
                }
            }
        }
        if (report.days.isEmpty()) {
            item {
                Panel {
                    Column(
                        Modifier.fillMaxWidth().padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        RoundIcon(Icons.Rounded.EditNote, colors.primary, Modifier.size(50.dp))
                        Text("这个月还没有账单", fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                        Caption(if (identifying) "可以先手动记一笔，也可以导入历史账单" else "开启自动记账，或手动添加第一笔交易")
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            OutlinedButton({ vm.create() }) { Text("手动记账") }
                            if (!identifying) {
                                Button({ page(Page.AUTOMATION) }) { Text("开启自动记账") }
                            } else Button({ files(LedgerFile.STATEMENT) }) { Text("导入账单") }
                        }
                    }
                }
            }
        }
        ledgerRows(report.days, report.today, accounts, vm::edit)
    }
}

@Composable
private fun RowScope.HomeShortcut(icon: ImageVector, name: String, tint: Color, action: () -> Unit) {
    Column(
        Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).clickable(onClick = action).heightIn(min = 50.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center
    ) {
        Icon(icon, null, Modifier.size(21.dp), tint)
        Spacer(Modifier.height(5.dp))
        Text(name, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun ShortcutDivider() {
    Box(Modifier.height(19.dp).width(1.dp).background(colors.outlineVariant))
}

@Composable
private fun HintLine(icon: ImageVector, text: String, action: String, click: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(top = 10.dp).clip(RoundedCornerShape(16.dp))
            .background(colors.primaryContainer).clickable(onClick = click).padding(horizontal = 13.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(icon, null, Modifier.size(18.dp), tint = colors.primary)
        Text(text, Modifier.weight(1f), fontSize = 13.sp, color = colors.onPrimaryContainer)
        Text(action, color = colors.primary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        Icon(Icons.Rounded.ChevronRight, null, Modifier.size(15.dp), colors.primary)
    }
}

@Composable
internal fun NightCard(modifier: Modifier = Modifier, artwork: Boolean = true, content: @Composable ColumnScope.() -> Unit) {
    Box(
        modifier.fillMaxWidth().clip(RoundedCornerShape(25.dp))
            .background(Brush.linearGradient(listOf(Color(0xFF11223B), Color(0xFF163249), Color(0xFF165355))))
            .drawBehind {
                val center = Offset(size.width * .85f, size.height * .3f)
                rotate(-26f, center) {
                    repeat(3) { i ->
                        val rx = size.width * (.43f + .075f * i)
                        val ry = size.height * (.32f + i * .092f)
                        drawOval(Color.White.copy(alpha = .075f), Offset(center.x - rx, center.y - ry),
                            Size(2 * rx, 2 * ry), style = Stroke(width = .75.dp.toPx()))
                    }
                }
                for (i in 1..19) {
                    drawCircle(Color.White.copy(alpha = .16f + (i % 3) * .08f), (.6f + (i % 3) * .28f).dp.toPx(),
                        Offset(size.width * (.39f + (i * 29 % 60) / 100f), size.height * ((i * 17 % 70) / 100f)))
                }
            }
    ) {
        if (artwork) {
            Image(
                painterResource(R.drawable.ledger_planet), null, contentScale = ContentScale.Fit,
                modifier = Modifier.align(Alignment.TopEnd).fillMaxWidth(.46f).heightIn(max = 122.dp)
                        .padding(top = 7.dp, end = 4.dp).aspectRatio(1.5f)
            )
        }
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 18.dp), content = content)
    }
}

@Composable
internal fun roomForPlanet(value: Long): Boolean {
    val width = LocalConfiguration.current.screenWidthDp
    return LocalDensity.current.fontScale <= 1.2f && (LocalAmountsHidden.current ||
        Money.format(value).length <= if (width < 360) 8 else 11)
}

@Composable
internal fun StarAmount(
    value: Long, label: String, toggle: () -> Unit, artwork: Boolean = false,
    end: @Composable RowScope.() -> Unit = {}
) {
    val hidden = LocalAmountsHidden.current
    val amount = cash(value, "")
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = Color(0xFFC7DDE4), fontSize = 14.sp, fontWeight = FontWeight.Medium)
        ActionIcon(if (hidden) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
            if (hidden) "显示金额" else "隐藏金额", Modifier.size(34.dp), Color(0xFFD6F1ED), toggle)
        end()
    }
    Row(Modifier.fillMaxWidth(if (artwork) .58f else 1f), verticalAlignment = Alignment.CenterVertically) {
        if (!hidden) Text("¥ ", fontSize = 21.sp, color = Color.White,
            fontWeight = FontWeight.SemiBold, modifier = Modifier.alignByBaseline())
        FittedAmount(amount, 36, Color.White, Modifier.alignByBaseline(), bold = true)
    }
}

@Composable
private fun FittedAmount(text: String, size: Int, tint: Color, modifier: Modifier = Modifier, bold: Boolean = false) {
    val measurer = rememberTextMeasurer()
    val style = LocalTextStyle.current.copy(fontWeight = if (bold) FontWeight.Bold else FontWeight.SemiBold,
        fontSize = size.sp, letterSpacing = if (bold) (-.85).sp else 0.sp,
        lineHeight = (size * 1.23f).sp, color = tint)
    BoxWithConstraints(modifier) {
        val measured = measurer.measure(text, style, maxLines = 1, softWrap = false).size.width.coerceAtLeast(1)
        val scale = (constraints.maxWidth.toFloat() / measured).coerceAtMost(1f)
        Text(text, style = style, fontSize = (size * scale).sp, maxLines = 1, softWrap = false)
    }
}

@Composable
internal fun RowScope.StarValue(label: String, value: Long, tint: Color = Color.White) {
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, color = Color(0xFFB9D0DA), fontSize = 12.sp)
        val display = cash(value, "¥ ")
        FittedAmount(display, 17, tint)
    }
}

@Composable
private fun MonthlyHero(report: MonthReport, toggle: () -> Unit, budget: () -> Unit) {
    val limit = report.book.budgetFen
    val net = report.totals.net
    val planet = roomForPlanet(net)
    NightCard(artwork = planet) {
        StarAmount(net, "${report.month.monthValue} 月净支出", toggle, planet)
        Spacer(Modifier.height(15.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(15.dp)) {
            StarValue("收入", report.totals.income, Mint)
            StarValue("结余", report.totals.balance)
        }
        Spacer(Modifier.height(18.dp))
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(7.dp)).clickable(onClick = budget)) {
            if (limit > 0L && !LocalAmountsHidden.current) {
                Track(net.toFloat() / limit, if (report.remaining < 0) Gold else Mint, Color.White.copy(alpha = .16f))
                Spacer(Modifier.height(10.dp))
            } else {
                HorizontalDivider(color = Color.White.copy(alpha = .14f))
                Spacer(Modifier.height(10.dp))
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                val text = when {
                    limit == 0L -> "设置月度预算"
                    report.remaining < 0L -> "已超预算 " + cash(abs(report.remaining))
                    else -> "预算剩余 " + cash(report.remaining)
                }
                Text(text, fontSize = 12.sp, color = if (limit > 0 && report.remaining < 0) Gold else Color.White,
                    modifier = Modifier.weight(1f))
                if (limit > 0 && report.isCurrent && report.remaining > 0) {
                    Text("日均可用 ${cash(report.dailyAllowance)}", fontSize = 12.sp, color = Color(0xFFCBE5E5))
                }
                Icon(Icons.Rounded.ChevronRight, null, tint = Color.White, modifier = Modifier.size(16.dp))
            }
        }
    }
}

private val clockFormat = DateTimeFormatter.ofPattern("HH:mm")
private val shortDate = DateTimeFormatter.ofPattern("M月d日  E", Locale.CHINA)
private val fullDate = DateTimeFormatter.ofPattern("yyyy年M月d日", Locale.CHINA)

internal fun dateLabel(day: LocalDate, today: LocalDate) = when (day) {
    today -> "今天"
    today.minusDays(1) -> "昨天"
    else -> if (day.year == today.year) day.format(shortDate) else day.format(fullDate)
}

internal fun LazyListScope.ledgerRows(
    groups: List<DayGroup>, today: LocalDate, accounts: List<AccountBalance>, click: (TransactionEntity) -> Unit
) {
    groups.forEach { group ->
        item("d-${group.date}", contentType = "day") {
            Row(Modifier.fillMaxWidth().padding(start = 3.dp, end = 3.dp, top = 6.dp, bottom = 9.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text(dateLabel(group.date, today), fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                    color = colors.onSurfaceVariant, modifier = Modifier.weight(1f))
                if (group.totals.income > 0L) Caption("收 ${cash(group.totals.income)}   ")
                if (group.totals.net != 0L) Caption("净支 ${cash(group.totals.net)}")
                else if (group.totals.moved > 0) Caption("转 ${cash(group.totals.moved)}")
            }
        }
        itemsIndexed(group.rows, key = { _, row -> row.id }, contentType = { _, _ -> "record" }) { index, row ->
            val top = if (index == 0) 20.dp else 0.dp
            val last = index == group.rows.lastIndex
            val bottom = if (last) 20.dp else 0.dp
            Column(Modifier.fillMaxWidth().padding(bottom = if (last) 12.dp else 0.dp)
                .clip(RoundedCornerShape(top, top, bottom, bottom)).background(colors.surface)) {
                EntryRow(row, accounts) { click(row) }
                if (!last) HorizontalDivider(Modifier.padding(start = 70.dp, end = 15.dp), .6.dp, colors.outlineVariant)
            }
        }
    }
}

@Composable
internal fun EntryRow(row: TransactionEntity, accounts: List<AccountBalance>, click: () -> Unit) {
    val badge = badge(row.category)
    val time = Instant.ofEpochMilli(row.timestamp).atZone(ZoneId.systemDefault()).format(clockFormat)
    val transfer = row.type == TransactionType.TRANSFER
    val account = accountName(row.accountId, accounts)
    val title = when {
        transfer -> "$account → ${accountName(row.toAccountId, accounts)}"
        row.merchant in listOf("手动支出", "手动收入", "退款冲抵", "报销到账", "未填写商户", "未填写来源") -> row.category
        else -> row.merchant
    }
    Row(Modifier.fillMaxWidth().clickable(onClick = click).padding(horizontal = 15.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        RoundIcon(badge.icon, badge.tint)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val details = listOfNotNull(
                time, row.category.takeUnless { title == it },
                row.merchant.takeIf { transfer && it != row.category && it.isNotBlank() },
                row.note.takeIf { !LocalAmountsHidden.current && it.isNotBlank() }
            )
            Text(details.joinToString(" · "), color = colors.onSurfaceVariant, fontSize = 12.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier.widthIn(max = 158.dp)) {
            val prefix = when (row.type) {
                TransactionType.EXPENSE -> "−"
                TransactionType.TRANSFER -> ""
                else -> "+"
            }
            val number = cash(row.amountFen, prefix)
            Text(number, fontWeight = FontWeight.Bold, fontSize = if (number.length > 11) 14.sp else 17.sp,
                color = amountColor(row.type), maxLines = 1, overflow = TextOverflow.Ellipsis)
            val meta = when {
                row.pending -> "待确认"
                row.needsReview -> "待核对"
                TransactionType.isOffset(row.type) -> TransactionType.labels.getValue(row.type)
                transfer -> "内部转账"
                row.accountId == Accounts.OTHER -> TransactionSource.labels.getValue(row.source)
                else -> account
            }
            Text(meta, fontSize = 11.sp, color = if (row.pending || row.needsReview) colors.tertiary else colors.onSurfaceVariant,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
internal fun CalendarSheet(report: MonthReport, vm: LedgerViewModel, close: () -> Unit) {
    val offset = report.month.atDay(1).dayOfWeek.value - 1
    val max = report.daily.values.maxOfOrNull { it.totals.net }?.coerceAtLeast(1L) ?: 1L
    var day by rememberSaveable(report.month.toString()) {
        mutableIntStateOf(if (report.isCurrent) report.today.dayOfMonth else report.days.firstOrNull()?.date?.dayOfMonth ?: 1)
    }
    val selected = report.month.atDay(day)
    Sheet("${report.month.label()} · 账单日历", close) {
        Row(Modifier.fillMaxWidth()) {
            "一二三四五六日".forEach { Text("$it", Modifier.weight(1f), textAlign = TextAlign.Center, color = colors.onSurfaceVariant) }
        }
        val total = report.month.lengthOfMonth()
        for (week in 0 until (offset + total + 6) / 7) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                for (d in 1..7) {
                    val value = week * 7 + d - offset
                    if (value !in 1..total) {
                        Spacer(Modifier.weight(1f))
                        continue
                    }
                    val current = report.month.atDay(value)
                    val net = report.daily[current]?.totals?.net
                    val active = day == value
                    val hidden = LocalAmountsHidden.current
                    val background = when {
                        active -> colors.primary
                        net == null -> Color.Transparent
                        hidden -> colors.surfaceVariant
                        else -> colors.primary.copy(alpha = .07f + .2f * net.coerceAtLeast(0).toFloat() / max)
                    }
                    Column(
                        Modifier.weight(1f).clip(RoundedCornerShape(11.dp)).background(background)
                            .clickable { day = value }.padding(vertical = 6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text("$value", color = if (active) colors.onPrimary else colors.onSurface,
                            fontWeight = if (current == report.today) FontWeight.Bold else FontWeight.Normal, fontSize = 14.sp)
                        Text(when {
                            net == null -> " "
                            hidden -> "•"
                            abs(net) >= 1000000L -> "%.1f万".format(Locale.CHINA, net / 1000000.0)
                            else -> "%.0f".format(Locale.CHINA, net / 100.0)
                        }, fontSize = 10.sp, color = if (active) colors.onPrimary else colors.primary,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
        Caption("每日净支出（元）")
        val totals = report.daily[selected]?.totals
        Text("${selected.dayOfMonth} 日   ${totals?.count ?: 0} 笔   净支出 ${cash(totals?.net ?: 0)}", fontWeight = FontWeight.SemiBold)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton({ close(); vm.create(selected) }, Modifier.weight(1f)) { Text("补记这天") }
            Button({ close(); vm.filter(SearchFilter(day = selected)) }, Modifier.weight(1f), enabled = totals != null) {
                Text("查看明细")
            }
        }
    }
}
