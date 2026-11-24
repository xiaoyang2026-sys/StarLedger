package com.autoledger.wechat.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Upload
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.autoledger.wechat.data.LedgerBookEntity
import com.autoledger.wechat.data.MerchantRuleEntity
import com.autoledger.wechat.data.SubscriptionEntity
import com.autoledger.wechat.data.ThemeMode
import com.autoledger.wechat.parser.WeChatNotificationParser
import com.autoledger.wechat.service.NotificationLogEntry
import com.autoledger.wechat.ui.SubscriptionUiItem
import com.autoledger.wechat.ui.theme.ExpenseRed

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsTab(
    listenerEnabled: Boolean,
    serviceConnected: Boolean,
    accessibilityConnected: Boolean,
    postNotifGranted: Boolean,
    themeMode: String,
    biometricLockEnabled: Boolean,
    ledgers: List<LedgerBookEntity>,
    activeLedgerId: Long,
    expenseCategories: List<String>,
    subscriptions: List<SubscriptionUiItem>,
    merchantRules: List<MerchantRuleEntity>,
    recentLogs: List<NotificationLogEntry>,
    onOpenListenerSettings: () -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
    onRebindService: () -> Unit,
    onRequestPostNotif: () -> Unit,
    onThemeModeChange: (String) -> Unit,
    onBiometricLockChange: (Boolean) -> Unit,
    onCreateLedger: (name: String, budget: Double) -> Unit,
    onDeleteLedger: (LedgerBookEntity) -> Unit,
    onAddCategory: (name: String) -> Unit,
    onRemoveCategory: (name: String) -> Unit,
    onAddSubscription: (name: String, amount: Double, day: Int, category: String) -> Unit,
    onDeleteSubscription: (SubscriptionEntity) -> Unit,
    onRecordSubscriptionNow: (SubscriptionEntity) -> Unit,
    onDeleteMerchantRule: (MerchantRuleEntity) -> Unit,
    onSimulatePayment: () -> Unit,
    onExportCsv: () -> Unit,
    onExportJson: () -> Unit,
    onImportJson: () -> Unit
) {
    var showAddCategoryDialog by remember { mutableStateOf(false) }
    var showAddSubDialog by remember { mutableStateOf(false) }
    var showCreateLedgerDialog by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Text(
                text = "设置与管理",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 4.dp)
            )
        }

        // 1. Core Permissions
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text("自动记账权限", fontWeight = FontWeight.Bold)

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
                                    listenerEnabled -> "权限已开启，但服务未连接（点重连或关开一次开关）"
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
                        OutlinedButton(onClick = onRebindService, modifier = Modifier.fillMaxWidth()) {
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
                            Text("2. 识别“付给了谁”（无障碍）", fontWeight = FontWeight.SemiBold)
                            Text(
                                text = if (accessibilityConnected) {
                                    "已开启：微信支付时自动抓取真实商户名"
                                } else {
                                    "推荐开启：自动抓出微信支付的真实商户/商品名"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Button(onClick = onOpenAccessibilitySettings) {
                            Text(if (accessibilityConnected) "已开启" else "去开启")
                        }
                    }

                    HorizontalDivider()

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("3. 记账提醒通知权限", fontWeight = FontWeight.SemiBold)
                            Text(
                                text = if (postNotifGranted) "已开启，入账后弹轻提示可点改" else "开启后入账可弹通知快速改分类",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        OutlinedButton(onClick = onRequestPostNotif, enabled = !postNotifGranted) {
                            Icon(Icons.Rounded.NotificationsActive, null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(if (postNotifGranted) "已授权" else "授权")
                        }
                    }
                }
            }
        }

        // 2. Appearance & Privacy Lock
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Text("外观与隐私安全", fontWeight = FontWeight.Bold)

                    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                        SegmentedButton(
                            selected = themeMode == ThemeMode.SYSTEM,
                            onClick = { onThemeModeChange(ThemeMode.SYSTEM) },
                            shape = SegmentedButtonDefaults.itemShape(0, 3)
                        ) { Text("跟随系统") }
                        SegmentedButton(
                            selected = themeMode == ThemeMode.LIGHT,
                            onClick = { onThemeModeChange(ThemeMode.LIGHT) },
                            shape = SegmentedButtonDefaults.itemShape(1, 3)
                        ) { Text("浅色") }
                        SegmentedButton(
                            selected = themeMode == ThemeMode.DARK,
                            onClick = { onThemeModeChange(ThemeMode.DARK) },
                            shape = SegmentedButtonDefaults.itemShape(2, 3)
                        ) { Text("深色") }
                    }

                    HorizontalDivider()

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("指纹 / 面容隐私锁", fontWeight = FontWeight.SemiBold)
                            Text(
                                text = "打开微记账时需验证指纹、面容或锁屏密码",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = biometricLockEnabled,
                            onCheckedChange = onBiometricLockChange
                        )
                    }
                }
            }
        }

        // 3. Multi-Ledger Management
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("多账本管理", fontWeight = FontWeight.Bold)
                        TextButton(onClick = { showCreateLedgerDialog = true }) {
                            Icon(Icons.Rounded.Add, null, modifier = Modifier.size(16.dp))
                            Text("新建账本")
                        }
                    }
                    ledgers.forEach { book ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = if (book.id == activeLedgerId) "${book.name}（当前使用）" else book.name,
                                fontWeight = if (book.id == activeLedgerId) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (book.id == activeLedgerId) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                            )
                            if (book.id != 1L) {
                                IconButton(onClick = { onDeleteLedger(book) }) {
                                    Icon(Icons.Rounded.Delete, "删除账本", tint = ExpenseRed)
                                }
                            }
                        }
                    }
                }
            }
        }

        // 4. Custom Categories
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("自定义支出分类", fontWeight = FontWeight.Bold)
                        TextButton(onClick = { showAddCategoryDialog = true }) {
                            Icon(Icons.Rounded.Add, null, modifier = Modifier.size(16.dp))
                            Text("新增分类")
                        }
                    }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        expenseCategories.forEach { cat ->
                            val isBuiltIn = cat in WeChatNotificationParser.EXPENSE_CATEGORIES
                            InputChip(
                                selected = false,
                                onClick = { if (!isBuiltIn) onRemoveCategory(cat) },
                                label = { Text(cat) },
                                trailingIcon = if (!isBuiltIn) {
                                    { Icon(Icons.Rounded.Close, "删除", modifier = Modifier.size(14.dp)) }
                                } else null
                            )
                        }
                    }
                }
            }
        }

        // 5. Subscription / Auto-Renewal Manager
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("自动续费 / 订阅管家", fontWeight = FontWeight.Bold)
                        TextButton(onClick = { showAddSubDialog = true }) {
                            Icon(Icons.Rounded.Add, null, modifier = Modifier.size(16.dp))
                            Text("添加订阅")
                        }
                    }
                    if (subscriptions.isEmpty()) {
                        Text(
                            text = "可添加话费、房租、视频/音乐会员等每月固定扣费，到期前 2 天会在首页提醒。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        subscriptions.forEach { item ->
                            val sub = item.entity
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("${sub.name} · ¥${formatMoney(sub.amount)}", fontWeight = FontWeight.SemiBold)
                                    Text(
                                        text = "每月${sub.billingDay}日扣费 · 距下次还有 ${item.daysUntilDue} 天 (${sub.category})",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (item.daysUntilDue <= 2) ExpenseRed else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                TextButton(onClick = { onRecordSubscriptionNow(sub) }) {
                                    Text("记一笔")
                                }
                                IconButton(onClick = { onDeleteSubscription(sub) }) {
                                    Icon(Icons.Rounded.Delete, "删除", tint = ExpenseRed, modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                    }
                }
            }
        }

        // 6. Learned Merchant Rules
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("商户记忆规则（已学习 ${merchantRules.size} 条）", fontWeight = FontWeight.Bold)
                    if (merchantRules.isEmpty()) {
                        Text(
                            text = "当你修改任意账单的分类时，App 会自动记住该商户的分类习惯，下次付款直接归类。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        merchantRules.take(15).forEach { rule ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = "${rule.merchant}  →  ${rule.category}",
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.weight(1f)
                                )
                                IconButton(onClick = { onDeleteMerchantRule(rule) }) {
                                    Icon(Icons.Rounded.Close, "删除规则", modifier = Modifier.size(16.dp))
                                }
                            }
                        }
                    }
                }
            }
        }

        // 7. Backup, Restore & Tools
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text("数据备份与测试工具", fontWeight = FontWeight.Bold)

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(onClick = onExportJson, modifier = Modifier.weight(1f)) {
                            Icon(Icons.Rounded.Download, null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("JSON 备份")
                        }
                        OutlinedButton(onClick = onImportJson, modifier = Modifier.weight(1f)) {
                            Icon(Icons.Rounded.Upload, null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("恢复备份")
                        }
                    }

                    OutlinedButton(onClick = onExportCsv, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Rounded.Download, null)
                        Spacer(Modifier.width(6.dp))
                        Text("导出全部账单为 Excel CSV")
                    }

                    OutlinedButton(onClick = onSimulatePayment, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Rounded.PlayArrow, null)
                        Spacer(Modifier.width(6.dp))
                        Text("模拟一条微信付款通知（测试）")
                    }
                }
            }
        }

        // 8. Debug Logs
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("微信通知与无障碍抓包日志（最近 20 条）", fontWeight = FontWeight.Bold)
                    if (recentLogs.isEmpty()) {
                        Text(
                            text = "暂未收到记录。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        recentLogs.forEach { log ->
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
                                    .padding(8.dp)
                            ) {
                                Text(
                                    text = "[${log.time}] ${log.status}",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.primary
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
    }

    if (showAddCategoryDialog) {
        var catName by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showAddCategoryDialog = false },
            title = { Text("新增自定义支出分类") },
            text = {
                OutlinedTextField(
                    value = catName,
                    onValueChange = { catName = it },
                    label = { Text("分类名称") },
                    placeholder = { Text("例如：游戏充值、奶茶、宠物") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(onClick = {
                    if (catName.isNotBlank()) onAddCategory(catName)
                    showAddCategoryDialog = false
                }) { Text("添加") }
            },
            dismissButton = {
                TextButton(onClick = { showAddCategoryDialog = false }) { Text("取消") }
            }
        )
    }

    if (showCreateLedgerDialog) {
        CreateLedgerDialog(
            onDismiss = { showCreateLedgerDialog = false },
            onCreate = { name, budget ->
                onCreateLedger(name, budget)
                showCreateLedgerDialog = false
            }
        )
    }

    if (showAddSubDialog) {
        AddSubscriptionDialog(
            categories = expenseCategories,
            onDismiss = { showAddSubDialog = false },
            onSave = { name, amount, day, cat ->
                onAddSubscription(name, amount, day, cat)
                showAddSubDialog = false
            }
        )
    }
}

@Composable
fun CreateLedgerDialog(
    onDismiss: () -> Unit,
    onCreate: (name: String, budget: Double) -> Unit
) {
    var name by remember { mutableStateOf("") }
    var budgetText by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("新建独立账本") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("账本名称") },
                    placeholder = { Text("例如：云南旅游、装修专项") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = budgetText,
                    onValueChange = { if (it.isEmpty() || it.matches(Regex("""^\d*\.?\d{0,2}$"""))) budgetText = it },
                    label = { Text("月度预算（可选）") },
                    prefix = { Text("¥ ") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(onClick = {
                if (name.isNotBlank()) {
                    onCreate(name, budgetText.toDoubleOrNull() ?: 0.0)
                }
            }) { Text("创建") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}

@Composable
private fun AddSubscriptionDialog(
    categories: List<String>,
    onDismiss: () -> Unit,
    onSave: (name: String, amount: Double, billingDay: Int, category: String) -> Unit
) {
    var name by remember { mutableStateOf("") }
    var amountText by remember { mutableStateOf("") }
    var dayText by remember { mutableStateOf("1") }
    var selectedCategory by remember { mutableStateOf(categories.firstOrNull { it == "水电通讯" } ?: categories.firstOrNull() ?: "其他") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("添加自动续费 / 周期账单") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("项目名称") },
                    placeholder = { Text("例如：腾讯视频会员、房租、话费") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = amountText,
                    onValueChange = { if (it.isEmpty() || it.matches(Regex("""^\d*\.?\d{0,2}$"""))) amountText = it },
                    label = { Text("每月金额 (元)") },
                    prefix = { Text("¥ ") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = dayText,
                    onValueChange = { if (it.isEmpty() || it.matches(Regex("""^\d{1,2}$"""))) dayText = it },
                    label = { Text("每月扣费日 (1~31)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth()
                )
                Text(
                    text = "分类：$selectedCategory",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            Button(onClick = {
                val amt = amountText.toDoubleOrNull() ?: 0.0
                val day = (dayText.toIntOrNull() ?: 1).coerceIn(1, 31)
                if (name.isNotBlank() && amt > 0.0) {
                    onSave(name, amt, day, selectedCategory)
                }
            }) { Text("保存") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}
