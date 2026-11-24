package com.autoledger.wechat.ui.screens

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.PieChart
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.ReceiptLong
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.autoledger.wechat.data.TransactionEntity
import com.autoledger.wechat.data.TransactionSource
import com.autoledger.wechat.data.TransactionType
import com.autoledger.wechat.service.NotificationLogEntry
import com.autoledger.wechat.service.WeChatNotificationListenerService
import com.autoledger.wechat.ui.LedgerViewModel
import com.autoledger.wechat.ui.MonthlyUiState
import com.autoledger.wechat.ui.components.TransactionEditorSheet
import com.autoledger.wechat.ui.theme.ExpenseRed
import com.autoledger.wechat.ui.theme.IncomeGreen
import com.autoledger.wechat.ui.theme.WeChatGreen
import com.autoledger.wechat.ui.theme.WeChatGreenContainer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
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
fun LedgerApp(viewModel: LedgerViewModel) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    val uiState by viewModel.monthlyState.collectAsState()
    val editingTx by viewModel.editingTransaction.collectAsState()
    val isCreatingNew by viewModel.isCreatingNew.collectAsState()
    val serviceConnected by WeChatNotificationListenerService.isConnected.collectAsState()
    val recentLogs by WeChatNotificationListenerService.recentLogs.collectAsState()

    var selectedTab by remember { mutableIntStateOf(0) }
    var listenerEnabled by remember { mutableStateOf(isNotificationListenerEnabled(context)) }
    var postNotifGranted by remember { mutableStateOf(isPostNotificationGranted(context)) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                listenerEnabled = isNotificationListenerEnabled(context)
                postNotifGranted = isPostNotificationGranted(context)
                if (listenerEnabled && !WeChatNotificationListenerService.isConnected.value) {
                    WeChatNotificationListenerService.triggerRebind(context)
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val notifPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        postNotifGranted = granted
    }

    val csvExportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("text/csv")
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val csv = withContext(Dispatchers.IO) { viewModel.buildCsvContent() }
                val ok = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openOutputStream(uri)?.use { out ->
                            out.write(csv.toByteArray(Charsets.UTF_8))
                        }
                    }.isSuccess
                }
                snackbarHostState.showSnackbar(
                    if (ok) "账单 CSV 导出成功" else "导出失败，请重试"
                )
            }
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        floatingActionButton = {
            if (selectedTab == 0) {
                FloatingActionButton(
                    onClick = { viewModel.openCreateSheet() },
                    containerColor = WeChatGreen,
                    contentColor = Color.White
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = "手动记一笔")
                }
            }
        },
        bottomBar = {
            NavigationBar(containerColor = Color.White) {
                NavigationBarItem(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    icon = { Icon(Icons.Rounded.ReceiptLong, contentDescription = null) },
                    label = { Text("明细") }
                )
                NavigationBarItem(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    icon = { Icon(Icons.Rounded.PieChart, contentDescription = null) },
                    label = { Text("统计") }
                )
                NavigationBarItem(
                    selected = selectedTab == 2,
                    onClick = { selectedTab = 2 },
                    icon = { Icon(Icons.Rounded.Settings, contentDescription = null) },
                    label = { Text("设置") }
                )
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .padding(innerPadding)
        ) {
            when (selectedTab) {
                0 -> LedgerListTab(
                    uiState = uiState,
                    listenerEnabled = listenerEnabled,
                    serviceConnected = serviceConnected,
                    onOpenListenerSettings = { openNotificationListenerSettings(context) },
                    onRebindService = {
                        WeChatNotificationListenerService.triggerRebind(context)
                        scope.launch { snackbarHostState.showSnackbar("已请求系统重新绑定监听服务") }
                    },
                    onPrevMonth = { viewModel.previousMonth() },
                    onNextMonth = { viewModel.nextMonth() },
                    onClickItem = { viewModel.openEditSheet(it) }
                )

                1 -> StatsTab(
                    uiState = uiState,
                    onPrevMonth = { viewModel.previousMonth() },
                    onNextMonth = { viewModel.nextMonth() }
                )

                2 -> SettingsTab(
                    listenerEnabled = listenerEnabled,
                    serviceConnected = serviceConnected,
                    postNotifGranted = postNotifGranted,
                    recentLogs = recentLogs,
                    onOpenListenerSettings = { openNotificationListenerSettings(context) },
                    onRebindService = {
                        WeChatNotificationListenerService.triggerRebind(context)
                        scope.launch { snackbarHostState.showSnackbar("已请求系统重新绑定监听服务") }
                    },
                    onRequestPostNotif = {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        }
                    },
                    onSimulatePayment = {
                        viewModel.simulateWeChatPayment { msg ->
                            scope.launch { snackbarHostState.showSnackbar(msg) }
                        }
                    },
                    onExportCsv = {
                        val stamp = SimpleDateFormat("yyyyMMdd_HHmm", Locale.CHINA).format(Date())
                        csvExportLauncher.launch("微记账_$stamp.csv")
                    }
                )
            }
        }
    }

    if (isCreatingNew || editingTx != null) {
        TransactionEditorSheet(
            existing = editingTx,
            onDismiss = { viewModel.dismissSheet() },
            onSave = { amount, type, category, merchant, note ->
                viewModel.saveTransaction(editingTx, amount, type, category, merchant, note)
            },
            onDelete = editingTx?.let { { tx -> viewModel.deleteTransaction(tx) } }
        )
    }
}

@Composable
private fun LedgerListTab(
    uiState: MonthlyUiState,
    listenerEnabled: Boolean,
    serviceConnected: Boolean,
    onOpenListenerSettings: () -> Unit,
    onRebindService: () -> Unit,
    onPrevMonth: () -> Unit,
    onNextMonth: () -> Unit,
    onClickItem: (TransactionEntity) -> Unit
) {
    val grouped = remember(uiState.transactions) {
        val dayFmt = SimpleDateFormat("yyyy-MM-dd", Locale.CHINA)
        uiState.transactions.groupBy { dayFmt.format(Date(it.timestamp)) }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            PermissionBanner(
                listenerEnabled = listenerEnabled,
                serviceConnected = serviceConnected,
                onOpenSettings = onOpenListenerSettings,
                onRebindService = onRebindService
            )
        }

        item {
            MonthSummaryCard(
                uiState = uiState,
                onPrevMonth = onPrevMonth,
                onNextMonth = onNextMonth
            )
        }

        if (uiState.transactions.isEmpty()) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = Color.White),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(32.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "本月还没有账单",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            text = "开启通知权限后，微信付款会自动入账；也可在“设置”里点击模拟测试。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        } else {
            grouped.forEach { (dateKey, dayItems) ->
                item(key = "header_$dateKey") {
                    val dayExpense = dayItems.filter { it.type == TransactionType.EXPENSE }.sumOf { it.amount }
                    val dayIncome = dayItems.filter { it.type == TransactionType.INCOME }.sumOf { it.amount }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp, start = 4.dp, end = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = formatDayHeader(dateKey),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = buildString {
                                if (dayExpense > 0) append("支 ¥${formatMoney(dayExpense)} ")
                                if (dayIncome > 0) append("收 ¥${formatMoney(dayIncome)}")
                            }.trim(),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                items(dayItems, key = { it.id }) { tx ->
                    TransactionRowCard(tx = tx, onClick = { onClickItem(tx) })
                }
            }
        }

        item { Spacer(modifier = Modifier.height(64.dp)) }
    }
}

@Composable
private fun PermissionBanner(
    listenerEnabled: Boolean,
    serviceConnected: Boolean,
    onOpenSettings: () -> Unit,
    onRebindService: () -> Unit
) {
    val isReady = listenerEnabled && serviceConnected
    val bgColor = if (isReady) WeChatGreenContainer else Color(0xFFFFF3E0)
    val contentColor = if (isReady) Color(0xFF056031) else Color(0xFFE65100)

    Surface(
        color = bgColor,
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable {
                when {
                    !listenerEnabled -> onOpenSettings()
                    !serviceConnected -> onRebindService()
                }
            }
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = if (isReady) Icons.Rounded.CheckCircle else Icons.Rounded.Warning,
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(20.dp)
            )
            Spacer(modifier = Modifier.width(10.dp))
            Text(
                text = when {
                    isReady -> "微信支付自动记账已连接 · 静默监听中"
                    listenerEnabled -> "权限已给但后台服务未连接，点击重连（或重开权限开关）"
                    else -> "尚未开启通知读取权限，点击去开启自动记账"
                },
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = contentColor,
                modifier = Modifier.weight(1f)
            )
            if (!isReady) {
                Icon(
                    imageVector = Icons.Rounded.ChevronRight,
                    contentDescription = null,
                    tint = contentColor
                )
            }
        }
    }
}

@Composable
private fun MonthSummaryCard(
    uiState: MonthlyUiState,
    onPrevMonth: () -> Unit,
    onNextMonth: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = WeChatGreen),
        shape = RoundedCornerShape(20.dp)
    ) {
        Column(modifier = Modifier.padding(20.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onPrevMonth) {
                    Icon(Icons.Rounded.ChevronLeft, contentDescription = "上月", tint = Color.White)
                }
                Text(
                    text = uiState.month.label(),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = Color.White
                )
                IconButton(onClick = onNextMonth) {
                    Icon(Icons.Rounded.ChevronRight, contentDescription = "下月", tint = Color.White)
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            Text(
                text = "本月支出",
                style = MaterialTheme.typography.labelMedium,
                color = Color.White.copy(alpha = 0.85f)
            )
            Text(
                text = "¥ ${formatMoney(uiState.totalExpense)}",
                style = MaterialTheme.typography.headlineLarge,
                fontWeight = FontWeight.Bold,
                color = Color.White
            )

            Spacer(modifier = Modifier.height(14.dp))

            Row(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "本月收入",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White.copy(alpha = 0.8f)
                    )
                    Text(
                        text = "¥ ${formatMoney(uiState.totalIncome)}",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "本月结余",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White.copy(alpha = 0.8f)
                    )
                    val balance = uiState.totalIncome - uiState.totalExpense
                    Text(
                        text = "¥ ${formatMoney(balance)}",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White
                    )
                }
            }
        }
    }
}

@Composable
private fun TransactionRowCard(
    tx: TransactionEntity,
    onClick: () -> Unit
) {
    val timeFmt = remember { SimpleDateFormat("HH:mm", Locale.CHINA) }
    val isIncome = tx.type == TransactionType.INCOME

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        shape = RoundedCornerShape(14.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(CircleShape)
                    .background(if (isIncome) WeChatGreenContainer else Color(0xFFF0F4F8)),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = tx.category.take(1),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = if (isIncome) IncomeGreen else Color(0xFF2D3748)
                )
            }

            Spacer(modifier = Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = tx.merchant,
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (tx.source == TransactionSource.WECHAT_AUTO) {
                        Spacer(modifier = Modifier.width(6.dp))
                        Surface(
                            color = WeChatGreenContainer,
                            shape = RoundedCornerShape(6.dp)
                        ) {
                            Text(
                                text = "微信自动",
                                style = MaterialTheme.typography.labelSmall,
                                color = WeChatGreen,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = buildString {
                        append(tx.category)
                        append(" · ")
                        append(timeFmt.format(Date(tx.timestamp)))
                        if (tx.note.isNotBlank()) {
                            append(" · ")
                            append(tx.note)
                        }
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(modifier = Modifier.width(8.dp))

            Text(
                text = "${if (isIncome) "+" else "-"}¥${formatMoney(tx.amount)}",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = if (isIncome) IncomeGreen else ExpenseRed
            )
        }
    }
}

@Composable
private fun StatsTab(
    uiState: MonthlyUiState,
    onPrevMonth: () -> Unit,
    onNextMonth: () -> Unit
) {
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
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = Color.White),
                shape = RoundedCornerShape(18.dp)
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    Text(
                        text = "支出分类占比",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )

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
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(
                                    text = "总支出",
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
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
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
                                        text = "¥${formatMoney(stat.amount)}  ${String.format(Locale.CHINA, "%.1f%%", stat.ratio * 100)}",
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                                LinearProgressIndicator(
                                    progress = { stat.ratio },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(8.dp)
                                        .clip(RoundedCornerShape(4.dp)),
                                    color = color,
                                    trackColor = Color(0xFFEDF0F2)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsTab(
    listenerEnabled: Boolean,
    serviceConnected: Boolean,
    postNotifGranted: Boolean,
    recentLogs: List<NotificationLogEntry>,
    onOpenListenerSettings: () -> Unit,
    onRebindService: () -> Unit,
    onRequestPostNotif: () -> Unit,
    onSimulatePayment: () -> Unit,
    onExportCsv: () -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Text(
                text = "自动记账设置",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 4.dp)
            )
        }

        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = Color.White),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("1. 通知读取权限（核心）", fontWeight = FontWeight.SemiBold)
                            Text(
                                text = when {
                                    listenerEnabled && serviceConnected -> "已开启且服务已实时连接"
                                    listenerEnabled -> "权限已开启，但系统尚未绑定服务（请点重连或关开一次权限）"
                                    else -> "未开启，无法自动读取微信支付通知"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Button(onClick = onOpenListenerSettings) {
                            Text(if (listenerEnabled) "去查看" else "去开启")
                        }
                    }

                    if (listenerEnabled && !serviceConnected) {
                        OutlinedButton(
                            onClick = onRebindService,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("手动重新绑定监听服务")
                        }
                    }

                    HorizontalDivider()

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("2. 记账提醒通知权限", fontWeight = FontWeight.SemiBold)
                            Text(
                                text = if (postNotifGranted) "已开启，自动入账后会弹轻提示" else "开启后，自动入账会弹通知方便点开修改",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        OutlinedButton(
                            onClick = onRequestPostNotif,
                            enabled = !postNotifGranted
                        ) {
                            Icon(Icons.Rounded.NotificationsActive, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(if (postNotifGranted) "已授权" else "授权")
                        }
                    }
                }
            }
        }

        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = Color.White),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text("工具与测试", fontWeight = FontWeight.Bold)

                    Button(
                        onClick = onSimulatePayment,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Rounded.PlayArrow, contentDescription = null)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("模拟一条微信付款通知（立即测试）")
                    }

                    OutlinedButton(
                        onClick = onExportCsv,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Rounded.Download, contentDescription = null)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("导出全部账单为 CSV")
                    }
                }
            }
        }

        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = Color.White),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("微信通知抓包日志（最近 20 条）", fontWeight = FontWeight.Bold)
                    if (recentLogs.isEmpty()) {
                        Text(
                            text = "暂未收到微信通知记录。若付款后这里仍为空，请在系统通知读取权限里将「微记账」先关闭再重新打开。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        recentLogs.forEach { log ->
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(Color(0xFFF6F7F9))
                                    .padding(8.dp)
                            ) {
                                Text(
                                    text = "[${log.time}] ${log.status}",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = WeChatGreen
                                )
                                Text(
                                    text = "标题: ${log.title} | 内容: ${log.content}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        }

        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = Color.White),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text("国产安卓手机防杀后台提示", fontWeight = FontWeight.Bold)
                    Text(
                        text = "• 请在微信内确保开启：我 -> 设置 -> 消息通知 -> 接收新消息通知 + 通知显示消息详情。\n" +
                            "• 在手机系统的“电池/省电管理”中，将「微记账」设为“无限制/允许后台运行”，并在最近任务中锁定，避免系统清理后停止监听。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

private fun isNotificationListenerEnabled(context: Context): Boolean {
    return NotificationManagerCompat.getEnabledListenerPackages(context)
        .contains(context.packageName)
}

private fun isPostNotificationGranted(context: Context): Boolean {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
    } else {
        true
    }
}

private fun openNotificationListenerSettings(context: Context) {
    val intent = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    context.startActivity(intent)
}

private fun formatMoney(value: Double): String = String.format(Locale.CHINA, "%.2f", value)

private fun formatDayHeader(dateKey: String): String {
    val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.CHINA)
    val today = fmt.format(Date())
    val yesterday = fmt.format(Date(System.currentTimeMillis() - 86_400_000L))
    return when (dateKey) {
        today -> "今天 ($dateKey)"
        yesterday -> "昨天 ($dateKey)"
        else -> dateKey
    }
}
