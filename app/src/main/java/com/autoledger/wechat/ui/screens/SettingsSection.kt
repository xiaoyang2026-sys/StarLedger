package com.autoledger.wechat.ui.screens

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.FactCheck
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
import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.autoledger.wechat.parser.PaymentParser
import com.autoledger.wechat.service.WeChatNotificationListenerService
import com.autoledger.wechat.service.WeChatPayAccessibilityService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal fun listenerAccess(context: Context) =
    context.packageName in NotificationManagerCompat.getEnabledListenerPackages(context)

private fun canNotify(context: Context): Boolean {
    if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(
        context, Manifest.permission.POST_NOTIFICATIONS
    ) != PackageManager.PERMISSION_GRANTED) return false
    return NotificationManagerCompat.from(context).areNotificationsEnabled()
}

@Composable
internal fun SettingsTab(
    vm: LedgerViewModel, report: MonthReport, pending: Int, access: Boolean,
    connected: Boolean, page: (Page) -> Unit, lock: (Boolean) -> Unit
) {
    val screen by WeChatPayAccessibilityService.isConnected.collectAsStateWithLifecycle()
    val status = when {
        !vm.automation -> "已暂停"
        vm.sources.isEmpty() -> "未选来源"
        access && connected -> "使用中"
        screen && WeChatNotificationListenerService.WECHAT_PACKAGE in vm.sources -> "页面识别中"
        !access -> "待授权"
        else -> "待连接"
    }
    LazyColumn(
        Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Row(Modifier.fillMaxWidth().padding(horizontal = 3.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text("我的", fontSize = 25.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                Caption("星账本 · ${appVersion}")
            }
        }
        item {
            Panel {
                MenuLine("自动记账", Icons.Rounded.Bolt, "微信、支付宝和自选支付应用", value = status) { page(Page.AUTOMATION) }
                MenuLine("待确认交易", Icons.AutoMirrored.Rounded.FactCheck, value = if (pending > 0) "$pending 笔" else null,
                    tint = colors.tertiary) { page(Page.INBOX) }
                MenuLine("导入与备份", Icons.Rounded.FolderOpen, "导入账单、恢复备份、导出 CSV", tint = colors.secondary) { page(Page.BACKUP) }
            }
        }
        item {
            Panel {
                MenuLine("账本管理", Icons.AutoMirrored.Rounded.MenuBook, value = report.book.name.take(10)) { page(Page.BOOKS) }
                MenuLine("预算管理", Icons.Rounded.PieChart, tint = colors.secondary) { page(Page.BUDGET) }
                MenuLine("周期账单", Icons.Rounded.EventRepeat, tint = colors.tertiary) { page(Page.SUBSCRIPTIONS) }
                MenuLine("分类管理", Icons.Rounded.Category) { page(Page.CATEGORIES) }
                MenuLine("商户记忆", Icons.Rounded.AutoAwesome, tint = colors.secondary) { page(Page.RULES) }
            }
        }
        item {
            Panel {
                TitleRow("外观与隐私")
                Spacer(Modifier.height(10.dp))
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    mapOf(ThemeMode.SYSTEM to "跟随系统", ThemeMode.LIGHT to "浅色", ThemeMode.DARK to "深色")
                        .forEach { (id, name) -> Option(name, vm.themeMode == id) { vm.changeTheme(id) } }
                }
                Spacer(Modifier.height(12.dp))
                ToggleLine("隐私锁", "回到应用时验证系统身份", vm.privacyLock, lock)
                ToggleLine("隐藏金额", "遮住总览、明细、通知和桌面组件的金额", vm.hidden) { vm.toggleHidden() }
                HorizontalDivider(color = colors.outlineVariant)
                MenuLine("关于星账本", Icons.Rounded.Info, "使用指南、权限说明与版本更新") { page(Page.ABOUT) }
            }
        }
    }
}

@Composable
private fun ToggleLine(title: String, message: String?, active: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 58.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            if (message != null) Caption(message)
        }
        Switch(active, onChange)
    }
}

@Composable
internal fun DetailPage(
    page: Page, vm: LedgerViewModel, report: MonthReport, accounts: List<AccountBalance>,
    subscriptions: List<UpcomingBill>, custom: List<CustomCategory>, waiting: List<TransactionEntity>,
    books: List<LedgerBookEntity>, files: (LedgerFile) -> Unit, onBack: () -> Unit
) {
    BackHeader(page.title, onBack)
    when (page) {
        Page.ABOUT -> AboutPage(vm)
        Page.ANNUAL -> AnnualPage(vm, report, onBack)
        Page.AUTOMATION -> AutomationPage(vm, files)
        Page.BOOKS -> BooksPage(vm, report, books)
        Page.CATEGORIES -> CategoriesPage(vm, custom)
        Page.RULES -> RulesPage(vm, report)
        Page.SUBSCRIPTIONS -> SubscriptionsPage(vm, subscriptions, custom, accounts, report.book.id)
        Page.BUDGET -> BudgetPage(vm, report, custom)
        Page.BACKUP -> BackupPage(vm, report, files)
        Page.INBOX -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                Caption(if (waiting.isEmpty()) "暂时没有待确认的资金变动。" else
                    "这 ${waiting.size} 笔尚未计入收支。核对商户和金额后可入账，已记录的可忽略。")
            }
            items(waiting, key = { it.id }) { row ->
                Surface(shape = RoundedCornerShape(18.dp), color = colors.surface) {
                    Column {
                        Text("${row.timestamp.localDate()} · ${TransactionSource.labels[row.source]}",
                            Modifier.padding(start = 15.dp, top = 12.dp), color = colors.onSurfaceVariant, fontSize = 12.sp)
                        EntryRow(row, accounts) { vm.edit(row) }
                    }
                }
            }
        }
    }
}

@Composable
private fun AutomationPage(vm: LedgerViewModel, files: (LedgerFile) -> Unit) {
    val context = LocalContext.current
    val connected by WeChatNotificationListenerService.isConnected.collectAsStateWithLifecycle()
    val screen by WeChatPayAccessibilityService.isConnected.collectAsStateWithLifecycle()
    val logs by WeChatNotificationListenerService.recentLogs.collectAsStateWithLifecycle()
    var access by remember { mutableStateOf(listenerAccess(context)) }
    var notify by remember { mutableStateOf(canNotify(context)) }
    var showSources by remember { mutableStateOf(false) }
    var notificationRequested by rememberSaveable { mutableStateOf(false) }
    val postPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        notify = it
        notificationRequested = true
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        access = listenerAccess(context)
        notify = canNotify(context)
    }
    fun settings(action: String) {
        try {
            val intent = Intent(action)
            if (action == Settings.ACTION_APP_NOTIFICATION_SETTINGS) intent.putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            context.startActivity(intent)
        } catch (_: android.content.ActivityNotFoundException) {
            vm.show("请在手机系统设置里查看对应权限")
        }
    }
    val wechat = WeChatNotificationListenerService.WECHAT_PACKAGE
    val alipay = PaymentParser.ALIPAY
    val extra = vm.sources - setOf(wechat, alipay)
    LazyColumn(
        Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Panel {
                ToggleLine("自动记录收支", "记入当前账本。手动记账和导入账单无需开启。", vm.automation, vm::toggleAutomation)
                HorizontalDivider(Modifier.padding(vertical = 8.dp), color = colors.outlineVariant)
                MenuLine("通知读取权限", Icons.Rounded.NotificationsActive,
                    if (!access) "授权后，星账本只处理所选应用的通知" else if (connected) "监听服务已连接" else "等待系统连接",
                    if (access) "查看" else "去开启") { settings(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS) }
                if (access && !connected) {
                    TextButton({ WeChatNotificationListenerService.triggerRebind(context); vm.show("已申请重新连接") }) {
                        Text("重新连接")
                    }
                }
                MenuLine("记账提醒", Icons.Rounded.NotificationsNone, "点按提醒可直接核对本笔账单",
                    if (notify) "已允许" else "授权", colors.secondary) {
                    if (Build.VERSION.SDK_INT >= 33 && !notify && !notificationRequested &&
                        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                        postPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                    } else settings(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                }
            }
        }
        item {
            Panel {
                TitleRow("支付来源")
                ToggleLine("微信支付", "付款、收款、扣费和已到账退款", wechat in vm.sources) { vm.source(wechat, it) }
                ToggleLine("支付宝", "按通知中的付款、到账和退款信息识别", alipay in vm.sources) { vm.source(alipay, it) }
                MenuLine("银行及其他支付应用", Icons.Rounded.AccountBalance,
                    "识别后先放入待确认，避免重复记账", "已选 ${extra.size}") { showSources = true }
                if (wechat in vm.sources) {
                    MenuLine("微信红包与商户识别", Icons.Rounded.Visibility, "可选。读取微信可见的支付与红包信息，仅在本机匹配",
                        if (screen) "已连接" else "去设置", colors.secondary) {
                        settings(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                    }
                }
                Spacer(Modifier.height(6.dp))
                Caption("通知隐藏金额时，可手动补记或导入账单。")
            }
        }
        if (wechat in vm.sources) item {
            Panel {
                TitleRow("微信红包与账单补全")
                ToggleLine("收红包提醒", "需允许记账提醒。未拆开的红包只提醒，不计收入。", vm.packetReminder, vm::setIncomingReminder)
                Caption("领取后，在显示本人到账金额的页面停留片刻。群红包只记自己领到的金额。")
                Spacer(Modifier.height(8.dp))
                Caption("发出后返回聊天页。若账本中没有记录，先查看「待确认交易」。")
                Spacer(Modifier.height(8.dp))
                Caption("商户只显示“微信支付”时，打开对应的付款卡片或选择截图补全。")
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(vm::addReceivedPacket, Modifier.weight(1f)) { Text("补记收红包") }
                    OutlinedButton(vm::addPacket, Modifier.weight(1f)) { Text("补记发红包") }
                }
                TextButton({ files(LedgerFile.PHOTO) }, Modifier.fillMaxWidth(), enabled = !vm.fileBusy) { Text("识别微信支付或红包截图") }
            }
        }
        item {
            Panel {
                TitleRow("最近的处理结果", if (logs.isNotEmpty()) "清空" else null) {
                    WeChatNotificationListenerService.clearLogs()
                }
                if (logs.isEmpty()) Caption("还没有处理记录")
                logs.forEach { Caption("${it.time}    ${it.status}", Modifier.padding(vertical = 3.dp)) }
            }
        }
    }
    if (showSources) {
        val options by produceState<Map<String, String>?>(null) {
            value = withContext(Dispatchers.IO) {
                val manager = context.packageManager
                val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                val paymentName = Regex("银行|信用卡|钱包|支付|银联|云闪付|金融|掌上生活|数字人民币|bank|wallet|pay", RegexOption.IGNORE_CASE)
                @Suppress("DEPRECATION")
                manager.queryIntentActivities(intent, 0)
                    .associate { it.activityInfo.packageName to it.loadLabel(manager).toString() }
                    .filter { (pkg, label) -> pkg !in setOf(wechat, alipay, context.packageName) &&
                        (paymentName.containsMatchIn(label) || pkg in extra) }
            }
        }
        Sheet("选择支付应用", { showSources = false }) {
            Caption("仅选择你信任的支付或银行客户端。选中的通知由本机识别。")
            val labels = options
            if (labels == null) LinearProgressIndicator(Modifier.fillMaxWidth())
            else {
                val available = (extra + labels.keys).sortedBy { labels[it] ?: it }
                if (available.isEmpty()) Caption("这台设备上未找到其他银行或支付应用。")
                available.forEach { pkg ->
                    ToggleLine(labels[pkg] ?: pkg, pkg, pkg in extra) { vm.source(pkg, it) }
                }
            }
            Button({ showSources = false }, Modifier.fillMaxWidth()) { Text("完成") }
        }
    }
}

@Composable
private fun BooksPage(vm: LedgerViewModel, report: MonthReport, books: List<LedgerBookEntity>) {
    var create by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<LedgerBookEntity?>(null) }
    var deleting by remember { mutableStateOf<LedgerBookEntity?>(null) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Caption("自动记账和桌面组件使用当前账本。每个账本独立计算收支、账户与预算。")
        }
        items(books, key = { it.id }) { book ->
            Panel {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).clickable { vm.selectBook(book.id) }.padding(vertical = 5.dp)) {
                        Text(book.name, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                        Caption(if (book.id == report.book.id) "正在使用" else "点按切换", color = colors.primary)
                    }
                    ActionIcon(Icons.Rounded.Edit, "编辑账本") { editing = book }
                    if (book.id != 1L) ActionIcon(Icons.Rounded.DeleteOutline, "删除账本", tint = colors.error) { deleting = book }
                }
            }
        }
        item { Button({ create = true }, Modifier.fillMaxWidth()) { Text("新建账本") } }
    }
    if (create || editing != null) BookDialog(editing, vm) { editing = null; create = false }
    deleting?.let { book ->
        Confirm("删除「${book.name}」？", "该账本内的全部流水、账户、预算、订阅和商户记忆都会永久删除。", "删除账本",
            { deleting = null }, true) {
            vm.deleteBook(book)
            deleting = null
        }
    }
}

@Composable
internal fun BookDialog(book: LedgerBookEntity?, vm: LedgerViewModel, close: () -> Unit) {
    var name by rememberSaveable { mutableStateOf(book?.name.orEmpty()) }
    var budget by rememberSaveable { mutableStateOf(book?.budgetFen?.takeIf { it > 0 }?.let(Money::plain).orEmpty()) }
    val amount = if (budget.isBlank()) 0L else Money.parse(budget)
    val books by vm.ledgers.collectAsStateWithLifecycle()
    val exists = books.any { it.id != book?.id && it.name == name.trim() }
    InputDialog(if (book == null) "新建账本" else "编辑账本", name.isNotBlank() && amount != null && !exists, close, {
        vm.saveBook(book, name, amount!!)
        close()
    }) {
        Field(name, "账本名称", max = 24) { name = it }
        if (exists) Caption("名称已被使用", color = colors.error)
        Field(budget, "每月预算（可选）", numeric = true, max = 24) { budget = it }
        if (amount == null) Caption("请输入有效金额", color = colors.error)
    }
}

@Composable
private fun RulesPage(vm: LedgerViewModel, report: MonthReport) {
    val rules by vm.rules.collectAsStateWithLifecycle()
    var deleting by remember { mutableStateOf<MerchantRuleEntity?>(null) }
    val list = rules.filter { it.ledgerId == report.book.id }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Caption("在「${report.book.name}」编辑账单时勾选记住分类，下一次自动匹配同名商户。收入与支出分别记忆。")
            if (list.isEmpty()) Text("还没有商户记忆", Modifier.padding(top = 24.dp), fontWeight = FontWeight.SemiBold)
        }
        items(list) { rule ->
            Panel {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(rule.merchant, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                        Caption("${TransactionType.labels[rule.direction]} · ${rule.category}")
                    }
                    ActionIcon(Icons.Rounded.DeleteOutline, "忘记分类", tint = colors.error) { deleting = rule }
                }
            }
        }
    }
    deleting?.let { rule ->
        Confirm("忘记这个分类？", "「${rule.merchant}」以后的交易将重新识别分类。", "忘记", { deleting = null }) {
            vm.forget(rule)
            deleting = null
        }
    }
}

@Composable
private fun CategoriesPage(vm: LedgerViewModel, custom: List<CustomCategory>) {
    var income by rememberSaveable { mutableStateOf(false) }
    var create by remember { mutableStateOf(false) }
    var delete by remember { mutableStateOf<CustomCategory?>(null) }
    val direction = if (income) TransactionType.INCOME else TransactionType.EXPENSE
    val names = categories(direction, custom)
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Option("支出", !income) { income = false }
                Option("收入", income) { income = true }
                Spacer(Modifier.weight(1f))
                TextButton({ create = true }) { Text("新增分类") }
            }
        }
        items(names, key = { it }) { name ->
            val category = custom.find { it.direction == direction && it.name == name }
            val icon = badge(name)
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(colors.surface)
                .padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                RoundIcon(icon.icon, icon.tint, Modifier.size(36.dp))
                Text(name, Modifier.weight(1f).padding(horizontal = 12.dp), fontSize = 15.sp)
                if (category != null) ActionIcon(Icons.Rounded.DeleteOutline, "移除分类") { delete = category }
            }
        }
    }
    if (create) {
        var name by rememberSaveable { mutableStateOf("") }
        InputDialog("新增${TransactionType.labels[direction]}分类", name.isNotBlank() && name.trim() !in names, { create = false }, {
            vm.addCategory(direction, name)
            create = false
        }) {
            Field(name, "分类名称", max = 16) { name = it }
            if (name.trim() in names) Caption("分类已存在", color = colors.error)
        }
    }
    delete?.let { cat ->
        Confirm("移除「${cat.name}」？", "从新建账单的选项中移除，历史记录仍会保留。", "移除", { delete = null }) {
            vm.removeCategory(cat)
            delete = null
        }
    }
}

@Composable
private fun SubscriptionsPage(
    vm: LedgerViewModel, bills: List<UpcomingBill>, custom: List<CustomCategory>,
    accounts: List<AccountBalance>, ledgerId: Long
) {
    var editing by remember { mutableStateOf<SubscriptionEntity?>(null) }
    var deleting by remember { mutableStateOf<SubscriptionEntity?>(null) }
    var recording by remember { mutableStateOf<SubscriptionEntity?>(null) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            TitleRow("每月 ${cash(bills.filter { it.subscription.enabled }.sumOf { it.subscription.amountFen })}", "新增") {
                editing = SubscriptionEntity(ledgerId = ledgerId, amountFen = 0, name = "", billingDay = LocalDate.now().dayOfMonth)
            }
            Caption("到期前两天在首页提醒。实际支付后再记账，同一项目每月可从这里记一次。")
        }
        items(bills, key = { it.subscription.id }) { item ->
            val bill = item.subscription
            Panel {
                ToggleLine(bill.name, "每月 ${bill.billingDay} 日 · ${cash(bill.amountFen)}", bill.enabled) {
                    vm.saveBill(bill.copy(enabled = it))
                }
                if (bill.enabled) Caption("下次 ${item.due.monthValue} 月 ${item.due.dayOfMonth} 日 · ${accountName(bill.accountId, accounts)}")
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    ActionIcon(Icons.Rounded.Edit, "编辑周期账单") { editing = bill }
                    ActionIcon(Icons.Rounded.DeleteOutline, "删除周期账单", tint = colors.error) { deleting = bill }
                    Spacer(Modifier.weight(1f))
                    TextButton({ recording = bill }, enabled = bill.enabled && !item.recordedThisMonth) {
                        Text(if (item.recordedThisMonth) "本月已记" else "记入本月")
                    }
                }
            }
        }
    }
    editing?.let { item ->
        var name by rememberSaveable { mutableStateOf(item.name) }
        var cost by rememberSaveable { mutableStateOf(if (item.amountFen > 0) Money.plain(item.amountFen) else "") }
        var day by rememberSaveable { mutableStateOf(item.billingDay.toString()) }
        var category by rememberSaveable { mutableStateOf(item.category) }
        var account by rememberSaveable { mutableStateOf(item.accountId) }
        val amount = Money.parse(cost)
        val number = day.toIntOrNull() ?: 0
        InputDialog(if (item.id == 0L) "添加周期账单" else "编辑周期账单",
            (amount ?: 0) > 0 && number in 1..31 && name.isNotBlank(), { editing = null }, {
                vm.saveBill(item.copy(name = name.trim(), amountFen = amount!!, billingDay = number, category = category, accountId = account))
                editing = null
            }) {
            Field(name, "项目名称", max = 40) { name = it }
            Field(cost, "每月金额（元）", numeric = true, max = 24) { cost = it }
            Field(day, "扣费日（1–31）", numeric = true, max = 2) { day = it }
            Caption("当月没有对应日期时，按月末计算。")
            Picker("分类", category, categories(TransactionType.EXPENSE, custom).associateWith { it }) { category = it }
            Picker("付款账户", account, accounts.associate { it.account.key to it.account.name }) { account = it }
        }
    }
    deleting?.let { item ->
        Confirm("删除周期账单？", "将停止「${item.name}」的后续提醒。", "删除", { deleting = null }, true) {
            vm.deleteBill(item)
            deleting = null
        }
    }
    recording?.let { item ->
        Confirm("记入本月？", "请核对 ${item.name} ${cash(item.amountFen)} 是否已自动入账，避免再记一次。", "确认记账", { recording = null }) {
            vm.recordBill(item)
            recording = null
        }
    }
}
