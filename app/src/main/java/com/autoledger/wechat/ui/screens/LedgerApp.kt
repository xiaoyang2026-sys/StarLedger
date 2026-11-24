package com.autoledger.wechat.ui.screens

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.PieChart
import androidx.compose.material.icons.rounded.ReceiptLong
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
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
import com.autoledger.wechat.service.WeChatNotificationListenerService
import com.autoledger.wechat.service.WeChatPayAccessibilityService
import com.autoledger.wechat.ui.LedgerViewModel
import com.autoledger.wechat.ui.MonthlyUiState
import com.autoledger.wechat.ui.SubscriptionUiItem
import com.autoledger.wechat.ui.components.TransactionEditorSheet
import com.autoledger.wechat.ui.theme.ExpenseRed
import com.autoledger.wechat.ui.theme.IncomeGreen
import com.autoledger.wechat.ui.theme.RefundBlue
import com.autoledger.wechat.ui.theme.WeChatGreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun LedgerApp(viewModel: LedgerViewModel) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    val uiState by viewModel.monthlyState.collectAsState()
    val editingTx by viewModel.editingTransaction.collectAsState()
    val isCreatingNew by viewModel.isCreatingNew.collectAsState()
    val themeMode by viewModel.themeMode.collectAsState()
    val biometricLock by viewModel.biometricLockEnabled.collectAsState()
    val expenseCategories by viewModel.expenseCategories.collectAsState()
    val incomeCategories by viewModel.incomeCategories.collectAsState()
    val subscriptions by viewModel.subscriptions.collectAsState()
    val merchantRules by viewModel.merchantRules.collectAsState()
    val serviceConnected by WeChatNotificationListenerService.isConnected.collectAsState()
    val accessibilityConnected by WeChatPayAccessibilityService.isConnected.collectAsState()
    val recentLogs by WeChatNotificationListenerService.recentLogs.collectAsState()

    var selectedTab by remember { mutableIntStateOf(0) }
    var showBudgetDialog by remember { mutableStateOf(false) }
    var showNewLedgerDialog by remember { mutableStateOf(false) }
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
                snackbarHostState.showSnackbar(if (ok) "账单 CSV 导出成功" else "导出失败，请重试")
            }
        }
    }

    val jsonExportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val json = withContext(Dispatchers.IO) { viewModel.buildJsonBackup() }
                val ok = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openOutputStream(uri)?.use { out ->
                            out.write(json.toByteArray(Charsets.UTF_8))
                        }
                    }.isSuccess
                }
                snackbarHostState.showSnackbar(if (ok) "全量 JSON 备份已保存" else "备份失败，请重试")
            }
        }
    }

    val jsonImportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val result = withContext(Dispatchers.IO) {
                    runCatching {
                        val content = context.contentResolver.openInputStream(uri)
                            ?.bufferedReader(Charsets.UTF_8)
                            ?.use { it.readText() }
                            .orEmpty()
                        viewModel.restoreJsonBackup(content)
                    }
                }
                snackbarHostState.showSnackbar(
                    result.fold(
                        onSuccess = { count -> "恢复成功！已导入 $count 条账单及配置" },
                        onFailure = { "备份文件格式错误，恢复失败" }
                    )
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
            NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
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
            if (selectedTab == 0 || selectedTab == 1) {
                LedgerSwitcherBar(
                    uiState = uiState,
                    onSelectLedger = { viewModel.selectLedger(it) },
                    onCreateLedgerClick = { showNewLedgerDialog = true }
                )
            }

            when (selectedTab) {
                0 -> LedgerListTab(
                    uiState = uiState,
                    upcomingSubs = subscriptions.filter { it.entity.enabled && it.daysUntilDue <= 2 },
                    listenerEnabled = listenerEnabled,
                    serviceConnected = serviceConnected,
                    onOpenListenerSettings = { openNotificationListenerSettings(context) },
                    onRebindService = {
                        WeChatNotificationListenerService.triggerRebind(context)
                        scope.launch { snackbarHostState.showSnackbar("已请求系统重新绑定监听服务") }
                    },
                    onRecordSubNow = { sub ->
                        viewModel.recordSubscriptionNow(sub) { msg ->
                            scope.launch { snackbarHostState.showSnackbar(msg) }
                        }
                    },
                    onOpenBudgetDialog = { showBudgetDialog = true },
                    onSearchChange = { viewModel.updateSearchQuery(it) },
                    onPrevMonth = { viewModel.previousMonth() },
                    onNextMonth = { viewModel.nextMonth() },
                    onClickItem = { viewModel.openEditSheet(it) }
                )

                1 -> StatsTab(
                    uiState = uiState,
                    onOpenBudgetDialog = { showBudgetDialog = true },
                    onSetCategoryBudget = { cat, limit -> viewModel.setCategoryBudget(cat, limit) },
                    onPrevMonth = { viewModel.previousMonth() },
                    onNextMonth = { viewModel.nextMonth() }
                )

                2 -> SettingsTab(
                    listenerEnabled = listenerEnabled,
                    serviceConnected = serviceConnected,
                    accessibilityConnected = accessibilityConnected,
                    postNotifGranted = postNotifGranted,
                    themeMode = themeMode,
                    biometricLockEnabled = biometricLock,
                    ledgers = uiState.ledgers,
                    activeLedgerId = uiState.activeLedger.id,
                    expenseCategories = expenseCategories,
                    subscriptions = subscriptions,
                    merchantRules = merchantRules,
                    recentLogs = recentLogs,
                    onOpenListenerSettings = { openNotificationListenerSettings(context) },
                    onOpenAccessibilitySettings = { openAccessibilitySettings(context) },
                    onRebindService = {
                        WeChatNotificationListenerService.triggerRebind(context)
                        scope.launch { snackbarHostState.showSnackbar("已请求系统重新绑定监听服务") }
                    },
                    onRequestPostNotif = {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        }
                    },
                    onThemeModeChange = { viewModel.setThemeMode(it) },
                    onBiometricLockChange = { viewModel.setBiometricLockEnabled(it) },
                    onCreateLedger = { name, budget -> viewModel.createLedger(name, budget) },
                    onDeleteLedger = { viewModel.deleteLedger(it) },
                    onAddCategory = { viewModel.addCustomCategory(it, isIncome = false) },
                    onRemoveCategory = { viewModel.removeCustomCategory(it, isIncome = false) },
                    onAddSubscription = { name, amt, day, cat -> viewModel.saveSubscription(name, amt, day, cat) },
                    onDeleteSubscription = { viewModel.deleteSubscription(it) },
                    onRecordSubscriptionNow = { sub ->
                        viewModel.recordSubscriptionNow(sub) { msg ->
                            scope.launch { snackbarHostState.showSnackbar(msg) }
                        }
                    },
                    onDeleteMerchantRule = { viewModel.deleteMerchantRule(it) },
                    onSimulatePayment = {
                        viewModel.simulateWeChatPayment { msg ->
                            scope.launch { snackbarHostState.showSnackbar(msg) }
                        }
                    },
                    onExportCsv = {
                        val stamp = SimpleDateFormat("yyyyMMdd_HHmm", Locale.CHINA).format(Date())
                        csvExportLauncher.launch("微记账_$stamp.csv")
                    },
                    onExportJson = {
                        val stamp = SimpleDateFormat("yyyyMMdd_HHmm", Locale.CHINA).format(Date())
                        jsonExportLauncher.launch("微记账备份_$stamp.json")
                    },
                    onImportJson = {
                        jsonImportLauncher.launch(arrayOf("application/json", "*/*"))
                    }
                )
            }
        }
    }

    if (showBudgetDialog) {
        BudgetEditDialog(
            ledgerName = uiState.activeLedger.name,
            currentBudget = uiState.monthlyBudget,
            onDismiss = { showBudgetDialog = false },
            onSave = { newBudget ->
                viewModel.setMonthlyBudget(newBudget)
                showBudgetDialog = false
            }
        )
    }

    if (showNewLedgerDialog) {
        CreateLedgerDialog(
            onDismiss = { showNewLedgerDialog = false },
            onCreate = { name, budget ->
                viewModel.createLedger(name, budget)
                showNewLedgerDialog = false
            }
        )
    }

    if (isCreatingNew || editingTx != null) {
        TransactionEditorSheet(
            existing = editingTx,
            expenseCategories = expenseCategories,
            incomeCategories = incomeCategories,
            onDismiss = { viewModel.dismissSheet() },
            onSave = { amount, type, category, merchant, note ->
                viewModel.saveTransaction(editingTx, amount, type, category, merchant, note)
            },
            onDelete = editingTx?.let { { tx -> viewModel.deleteTransaction(tx) } }
        )
    }
}

@Composable
private fun LedgerSwitcherBar(
    uiState: MonthlyUiState,
    onSelectLedger: (Long) -> Unit,
    onCreateLedgerClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        uiState.ledgers.forEach { book ->
            FilterChip(
                selected = book.id == uiState.activeLedger.id,
                onClick = { onSelectLedger(book.id) },
                label = { Text(book.name) }
            )
        }
        AssistChip(
            onClick = onCreateLedgerClick,
            label = { Text("+ 新账本") }
        )
    }
}

@Composable
private fun LedgerListTab(
    uiState: MonthlyUiState,
    upcomingSubs: List<SubscriptionUiItem>,
    listenerEnabled: Boolean,
    serviceConnected: Boolean,
    onOpenListenerSettings: () -> Unit,
    onRebindService: () -> Unit,
    onRecordSubNow: (com.autoledger.wechat.data.SubscriptionEntity) -> Unit,
    onOpenBudgetDialog: () -> Unit,
    onSearchChange: (String) -> Unit,
    onPrevMonth: () -> Unit,
    onNextMonth: () -> Unit,
    onClickItem: (TransactionEntity) -> Unit
) {
    val grouped = remember(uiState.filteredTransactions) {
        val dayFmt = SimpleDateFormat("yyyy-MM-dd", Locale.CHINA)
        uiState.filteredTransactions.groupBy { dayFmt.format(Date(it.timestamp)) }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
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

        if (upcomingSubs.isNotEmpty()) {
            item {
                val first = upcomingSubs.first()
                Surface(
                    color = Color(0xFFFFF3E0),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Rounded.NotificationsActive,
                            contentDescription = null,
                            tint = Color(0xFFE65100),
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = "订阅提醒：「${first.entity.name}」¥${formatMoney(first.entity.amount)} ${if (first.daysUntilDue == 0) "今天扣费" else "${first.daysUntilDue}天后扣费"}",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium,
                            color = Color(0xFFE65100),
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = { onRecordSubNow(first.entity) }) {
                            Text("记一笔")
                        }
                    }
                }
            }
        }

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
            OutlinedTextField(
                value = uiState.searchQuery,
                onValueChange = onSearchChange,
                placeholder = { Text("搜索商户、分类或备注...") },
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                trailingIcon = {
                    if (uiState.searchQuery.isNotEmpty()) {
                        IconButton(onClick = { onSearchChange("") }) {
                            Icon(Icons.Rounded.Close, contentDescription = "清除")
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            )
        }

        if (uiState.searchQuery.isNotBlank()) {
            item {
                val filteredExp = (uiState.filteredTransactions.filter { it.type == TransactionType.EXPENSE }.sumOf { it.amount } -
                    uiState.filteredTransactions.filter { it.type == TransactionType.REFUND }.sumOf { it.amount }).coerceAtLeast(0.0)
                val filteredInc = uiState.filteredTransactions
                    .filter { it.type == TransactionType.INCOME }
                    .sumOf { it.amount }
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "搜索「${uiState.searchQuery.trim()}」共 ${uiState.filteredTransactions.size} 笔 · 净支出 ¥${formatMoney(filteredExp)} · 收入 ¥${formatMoney(filteredInc)}",
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                    )
                }
            }
        }

        if (uiState.filteredTransactions.isEmpty()) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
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
                            text = if (uiState.searchQuery.isNotBlank()) "没有匹配的账单" else "「${uiState.activeLedger.name}」本月暂无账单",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            text = "微信付款会自动入账到当前选中的账本，也可点右下角 + 手动记一笔。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        } else {
            grouped.forEach { (dateKey, dayItems) ->
                item(key = "header_$dateKey") {
                    val dayExpense = (dayItems.filter { it.type == TransactionType.EXPENSE }.sumOf { it.amount } -
                        dayItems.filter { it.type == TransactionType.REFUND }.sumOf { it.amount }).coerceAtLeast(0.0)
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
fun BudgetProgressCard(
    uiState: MonthlyUiState,
    onEditBudget: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onEditBudget),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(16.dp)
    ) {
        if (uiState.monthlyBudget <= 0.0) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("${uiState.activeLedger.name} · 月度预算", fontWeight = FontWeight.SemiBold)
                    Text(
                        text = "未设置预算，点击设置后实时显示本月还剩多少钱",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                TextButton(onClick = onEditBudget) { Text("去设置") }
            }
        } else {
            val usedRatio = (uiState.totalExpense / uiState.monthlyBudget).toFloat().coerceIn(0f, 1f)
            val isOver = uiState.remainingBudget < 0.0
            val isWarning = !isOver && usedRatio >= 0.8f
            val barColor = when {
                isOver -> ExpenseRed
                isWarning -> Color(0xFFFF9800)
                else -> WeChatGreen
            }
            val dailyAllowance = if (uiState.remainingBudget > 0) {
                uiState.remainingBudget / uiState.remainingDaysInMonth
            } else {
                0.0
            }

            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "${uiState.activeLedger.name}预算 ¥${formatMoney(uiState.monthlyBudget)}",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.clickable(onClick = onEditBudget)
                    ) {
                        Icon(
                            Icons.Rounded.Edit,
                            contentDescription = "修改预算",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = "修改",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Bottom
                ) {
                    Text(
                        text = if (isOver) {
                            "已超支 ¥${formatMoney(-uiState.remainingBudget)}"
                        } else {
                            "还剩 ¥${formatMoney(uiState.remainingBudget)}"
                        },
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = if (isOver) ExpenseRed else MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "已用 ${String.format(Locale.CHINA, "%.0f%%", (uiState.totalExpense / uiState.monthlyBudget) * 100)}",
                        style = MaterialTheme.typography.labelMedium,
                        color = barColor,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                LinearProgressIndicator(
                    progress = { usedRatio },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(9.dp)
                        .clip(RoundedCornerShape(5.dp)),
                    color = barColor,
                    trackColor = MaterialTheme.colorScheme.surfaceVariant
                )

                Text(
                    text = if (isOver) {
                        "本月预算已用完，注意控制支出哦"
                    } else {
                        "本月剩余 ${uiState.remainingDaysInMonth} 天 · 日均可用 ¥${formatMoney(dailyAllowance)}"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BudgetEditDialog(
    ledgerName: String,
    currentBudget: Double,
    onDismiss: () -> Unit,
    onSave: (Double) -> Unit
) {
    var text by remember {
        mutableStateOf(
            if (currentBudget > 0) String.format(Locale.CHINA, "%.0f", currentBudget) else ""
        )
    }
    val presets = listOf(1500, 3000, 5000, 8000)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("设置「$ledgerName」月度预算") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = text,
                    onValueChange = { input ->
                        if (input.isEmpty() || input.matches(Regex("""^\d*\.?\d{0,2}$"""))) {
                            text = input
                        }
                    },
                    label = { Text("月度预算金额 (元)") },
                    prefix = { Text("¥ ") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth()
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    presets.forEach { preset ->
                        AssistChip(
                            onClick = { text = preset.toString() },
                            label = { Text("¥$preset") }
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = { onSave(text.toDoubleOrNull() ?: 0.0) }) { Text("保存") }
        },
        dismissButton = {
            Row {
                if (currentBudget > 0) {
                    TextButton(onClick = { onSave(0.0) }) {
                        Text("清除", color = ExpenseRed)
                    }
                }
                TextButton(onClick = onDismiss) { Text("取消") }
            }
        }
    )
}

@Composable
private fun PermissionBanner(
    listenerEnabled: Boolean,
    serviceConnected: Boolean,
    onOpenSettings: () -> Unit,
    onRebindService: () -> Unit
) {
    val isReady = listenerEnabled && serviceConnected
    val bgColor = if (isReady) MaterialTheme.colorScheme.primaryContainer else Color(0xFFFFF3E0)
    val contentColor = if (isReady) MaterialTheme.colorScheme.onPrimaryContainer else Color(0xFFE65100)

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
                Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = contentColor)
            }
        }
    }
}

@Composable
fun MonthSummaryCard(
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
                    text = "${uiState.activeLedger.name} · ${uiState.month.label()}",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = Color.White
                )
                IconButton(onClick = onNextMonth) {
                    Icon(Icons.Rounded.ChevronRight, contentDescription = "下月", tint = Color.White)
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            Text(
                text = if (uiState.totalRefund > 0) "本月净支出（已冲抵退款 ¥${formatMoney(uiState.totalRefund)}）" else "本月支出",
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
    val isRefund = tx.type == TransactionType.REFUND

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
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
                    .background(
                        when {
                            isIncome -> MaterialTheme.colorScheme.primaryContainer
                            isRefund -> RefundBlue.copy(alpha = 0.15f)
                            else -> MaterialTheme.colorScheme.surfaceVariant
                        }
                    ),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = if (isRefund) "退" else tx.category.take(1),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = when {
                        isIncome -> IncomeGreen
                        isRefund -> RefundBlue
                        else -> MaterialTheme.colorScheme.onSurface
                    }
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
                    val tagText = when {
                        isRefund -> "退款冲抵"
                        tx.source == TransactionSource.WECHAT_AUTO -> "微信自动"
                        tx.source == TransactionSource.SUBSCRIPTION -> "订阅"
                        else -> null
                    }
                    if (tagText != null) {
                        Spacer(modifier = Modifier.width(6.dp))
                        Surface(
                            color = if (isRefund) RefundBlue.copy(alpha = 0.15f) else MaterialTheme.colorScheme.primaryContainer,
                            shape = RoundedCornerShape(6.dp)
                        ) {
                            Text(
                                text = tagText,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (isRefund) RefundBlue else MaterialTheme.colorScheme.primary,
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

            val amountText = when {
                isIncome -> "+¥${formatMoney(tx.amount)}"
                isRefund -> "退+¥${formatMoney(tx.amount)}"
                else -> "-¥${formatMoney(tx.amount)}"
            }
            val amountColor = when {
                isIncome -> IncomeGreen
                isRefund -> RefundBlue
                else -> ExpenseRed
            }

            Text(
                text = amountText,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = amountColor
            )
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

private fun openAccessibilitySettings(context: Context) {
    val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    context.startActivity(intent)
}

fun formatMoney(value: Double): String = String.format(Locale.CHINA, "%.2f", value)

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
