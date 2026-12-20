package com.autoledger.wechat.ui.screens

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ReceiptLong
import androidx.compose.material.icons.automirrored.rounded.MenuBook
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
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.autoledger.wechat.service.WeChatNotificationListenerService
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

internal enum class Tab(val label: String, val icon: ImageVector) {
    LEDGER("明细", Icons.AutoMirrored.Rounded.ReceiptLong),
    INSIGHTS("统计", Icons.Rounded.DonutSmall),
    ASSETS("资产", Icons.Rounded.AccountBalanceWallet),
    SETTINGS("我的", Icons.Rounded.Person)
}

internal enum class Page(val title: String) {
    ANNUAL("年度报告"), AUTOMATION("自动记账"), BOOKS("账本管理"), CATEGORIES("分类管理"), RULES("商户记忆"),
    SUBSCRIPTIONS("周期账单"), BUDGET("预算管理"), BACKUP("导入与备份"), INBOX("待确认交易"), ABOUT("关于星账本")
}

@Composable
fun LedgerApp(
    vm: LedgerViewModel,
    files: (LedgerFile, LedgerBookEntity) -> Unit,
    lock: (Boolean) -> Unit
) {
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    val current by vm.report.collectAsStateWithLifecycle()
    val books by vm.ledgers.collectAsStateWithLifecycle()
    val pending by vm.pending.collectAsStateWithLifecycle()
    val balances by vm.accounts.collectAsStateWithLifecycle()
    val bills by vm.bills.collectAsStateWithLifecycle()
    val custom by vm.custom.collectAsStateWithLifecycle()
    val search by vm.search.collectAsStateWithLifecycle()
    val connected by WeChatNotificationListenerService.isConnected.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableStateOf(Tab.LEDGER) }
    var page by rememberSaveable { mutableStateOf<Page?>(null) }
    var picker by rememberSaveable { mutableStateOf("") }
    var hasAccess by remember { mutableStateOf(listenerAccess(context)) }
    val stateHolder = rememberSaveableStateHolder()

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        hasAccess = listenerAccess(context)
        if (vm.automation && hasAccess && !connected) WeChatNotificationListenerService.triggerRebind(context)
    }
    LaunchedEffect(vm) {
        vm.feedback.collectLatest { feedback ->
            val result = snackbar.showSnackbar(
                feedback.text, if (feedback.undo != null) "撤销" else null,
                duration = if (feedback.undo == null) SnackbarDuration.Short else SnackbarDuration.Long
            )
            if (result == SnackbarResult.ActionPerformed) feedback.undo?.let(vm::undo)
        }
    }
    LaunchedEffect(vm) {
        while (true) {
            delay(60_000)
            vm.refreshDate()
        }
    }
    BackHandler(search != null || page != null || tab != Tab.LEDGER) {
        when {
            search != null -> vm.filter(null)
            page != null -> page = null
            else -> tab = Tab.LEDGER
        }
    }

    val report = current
    if (report == null) {
        Box(Modifier.fillMaxSize().background(colors.background), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }
        return
    }
    val accounts = balances.filter { it.account.ledgerId == report.book.id }
    val subscriptions = bills.filter { it.subscription.ledgerId == report.book.id }
    val waiting = pending.filter { it.ledgerId == report.book.id }
    val showPage: (Page) -> Unit = { page = it }
    val openFile: (LedgerFile) -> Unit = { files(it, report.book) }
    CompositionLocalProvider(LocalAmountsHidden provides vm.hidden) {
        Scaffold(
            containerColor = colors.background,
            snackbarHost = { SnackbarHost(snackbar) },
            bottomBar = {
                if (search == null && page == null) {
                    BottomTabs(tab, { tab = it }) {
                        vm.create(if (tab == Tab.LEDGER || tab == Tab.INSIGHTS) null else report.today)
                    }
                }
            }
        ) { inset ->
            Box(Modifier.fillMaxSize().padding(inset), contentAlignment = Alignment.TopCenter) {
                Column(Modifier.widthIn(max = 720.dp).fillMaxSize()) {
                    when {
                        search != null -> SearchScreen(vm, report, accounts, custom)
                        page != null -> DetailPage(
                            page!!, vm, report, accounts, subscriptions, custom, waiting, books,
                            openFile, onBack = { page = null }
                        )
                        else -> {
                            if (tab != Tab.SETTINGS) {
                                TopBar(
                                    report, tab, { picker = "books" }, { picker = "months" },
                                    { vm.filter(SearchFilter()) }, vm::selectMonth
                                )
                            }
                            stateHolder.SaveableStateProvider(tab.name) {
                                when (tab) {
                                    Tab.LEDGER -> LedgerHome(
                                        report, vm, accounts, waiting.size, subscriptions, hasAccess, connected,
                                        showPage, { picker = "calendar" }, openFile
                                    )
                                    Tab.INSIGHTS -> StatsTab(report, vm, showPage)
                                    Tab.ASSETS -> AssetsTab(vm, report, accounts, subscriptions, showPage)
                                    Tab.SETTINGS -> SettingsTab(vm, report, waiting.size, hasAccess, connected, showPage, lock)
                                }
                            }
                        }
                    }
                }
                if (vm.fileBusy) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        }
        when (picker) {
            "books" -> Sheet("选择账本", { picker = "" }) {
                books.forEach { book ->
                    MenuLine(book.name, Icons.AutoMirrored.Rounded.MenuBook, value = if (book.id == report.book.id) "当前账本" else null) {
                        vm.selectBook(book.id)
                        picker = ""
                    }
                }
                Button({ picker = "new" }, Modifier.fillMaxWidth()) { Text("新建账本") }
            }
            "new" -> BookDialog(null, vm, close = { picker = "" })
            "months" -> MonthPicker(report, { picker = "" }) {
                vm.selectMonth(it)
                picker = ""
            }
            "calendar" -> CalendarSheet(report, vm, close = { picker = "" })
        }
        vm.editor?.let { editor ->
            key(editor.key) {
                TransactionEditorSheet(vm, editor, report, accounts, custom)
            }
        }
        vm.preview?.let { ImportDialog(vm, it) }
    }
}

@Composable
private fun BottomTabs(selectedTab: Tab, onSelect: (Tab) -> Unit, add: () -> Unit) {
    Surface(shadowElevation = 6.dp, color = colors.surface) {
        Row(
            Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 8.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically
        ) {
            Tab.entries.forEachIndexed { index, tab ->
                if (index == 2) {
                    Box(
                        Modifier.weight(1f).height(58.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            Modifier.size(52.dp).clip(RoundedCornerShape(19.dp))
                                .background(Brush.linearGradient(listOf(Color(0xFF12A885), Color(0xFF007361))))
                                .clickable(onClickLabel = "记一笔", onClick = add),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Rounded.Add, "记一笔", Modifier.size(32.dp), Color.White)
                        }
                    }
                }
                val active = tab == selectedTab
                val color = if (active) colors.primary else colors.onSurfaceVariant
                Column(
                    Modifier.weight(1f).clip(RoundedCornerShape(16.dp)).semantics { this.selected = active }
                        .clickable { onSelect(tab) }.padding(vertical = 5.dp),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Icon(tab.icon, null, Modifier.size(23.dp), tint = color)
                    Text(tab.label, color = color, fontSize = 11.sp, fontWeight = if (active) FontWeight.Bold else FontWeight.Medium)
                }
            }
        }
    }
}

@Composable
private fun TopBar(
    report: MonthReport, tab: Tab, books: () -> Unit, months: () -> Unit,
    search: () -> Unit, change: (YearMonth) -> Unit
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 62.dp).padding(start = 18.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).clickable(onClick = books).padding(vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.AutoMirrored.Rounded.MenuBook, null, tint = colors.primary, modifier = Modifier.size(21.dp))
            Spacer(Modifier.width(7.dp))
            Text(report.book.name, fontWeight = FontWeight.Bold, fontSize = 19.sp, maxLines = 1,
                overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
            Icon(Icons.Rounded.KeyboardArrowDown, "切换账本", Modifier.size(19.dp))
        }
        if (tab != Tab.ASSETS) {
            ActionIcon(Icons.Rounded.ChevronLeft, "上个月", Modifier.width(32.dp)) { change(report.month.minusMonths(1)) }
            Text(
                "${report.month.year}.${report.month.monthValue.toString().padStart(2, '0')}",
                Modifier.clip(CircleShape).clickable(onClick = months).padding(horizontal = 6.dp, vertical = 11.dp),
                fontSize = 15.sp, fontWeight = FontWeight.SemiBold
            )
            ActionIcon(Icons.Rounded.ChevronRight, "下个月", Modifier.width(32.dp)) { change(report.month.plusMonths(1)) }
        }
        ActionIcon(Icons.Rounded.Search, "搜索全部账单", action = search)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MonthPicker(report: MonthReport, close: () -> Unit, select: (YearMonth) -> Unit) {
    var year by rememberSaveable { mutableIntStateOf(report.month.year) }
    AlertDialog(
        onDismissRequest = close,
        title = {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                ActionIcon(Icons.Rounded.ChevronLeft, "上一年") { if (year > 1970) year-- }
                Text("${year}年", fontSize = 20.sp, fontWeight = FontWeight.Bold)
                ActionIcon(Icons.Rounded.ChevronRight, "下一年") { if (year < 9998) year++ }
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                for (row in 0..3) {
                    Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                        for (col in 1..3) {
                            val month = YearMonth.of(year, row * 3 + col)
                            Option("${month.monthValue}月", month == report.month, Modifier.weight(1f), compact = true) { select(month) }
                        }
                    }
                }
            }
        },
        dismissButton = { TextButton(close) { Text("取消") } },
        confirmButton = { TextButton({ select(YearMonth.from(report.today)) }) { Text("回到本月") } }
    )
}
