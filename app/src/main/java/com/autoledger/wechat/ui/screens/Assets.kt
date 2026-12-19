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
import java.util.UUID
import kotlin.math.abs

@Composable
internal fun AssetsTab(
    vm: LedgerViewModel, report: MonthReport, accounts: List<AccountBalance>, bills: List<UpcomingBill>,
    page: (Page) -> Unit
) {
    var editing by remember { mutableStateOf<AccountEntity?>(null) }
    var showAll by rememberSaveable { mutableStateOf(false) }
    val assets = accounts.sumOf { it.balance.coerceAtLeast(0L) }
    val debt = accounts.sumOf { it.balance.coerceAtMost(0L) }
    val negativeAssets = accounts.any { it.balance < 0 && it.account.kind !in listOf(Accounts.CREDIT, Accounts.LOAN) }
    val activeBills = bills.filter { it.subscription.enabled }
    val used = accounts.filter {
        it.balance != 0L || it.account.key in listOf(Accounts.CASH, Accounts.WECHAT, Accounts.ALIPAY, Accounts.BANK, Accounts.CREDIT) ||
            it.account.key !in Accounts.names || it.account.name != Accounts.names[it.account.key]
    }
    val list = if (showAll) accounts else used
    LazyColumn(
        Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 22.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            val planet = roomForPlanet(assets + debt)
            NightCard(artwork = planet) {
                StarAmount(assets + debt, "账本净资产", vm::toggleHidden, planet)
                Spacer(Modifier.height(16.dp))
                Row(Modifier.fillMaxWidth()) {
                    StarValue("总资产", assets, Mint)
                    StarValue(if (negativeAssets && !vm.hidden) "负余额合计" else "总负债", abs(debt), Gold)
                }
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button({ vm.create(report.today, account = Accounts.BANK, transfer = true) },
                    Modifier.weight(1f).heightIn(min = 47.dp), shape = RoundedCornerShape(16.dp)) {
                    Icon(Icons.Rounded.SwapHoriz, null, Modifier.size(20.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("转账 / 还款")
                }
                OutlinedButton({ page(Page.BUDGET) }, Modifier.weight(1f).heightIn(min = 47.dp), shape = RoundedCornerShape(16.dp)) {
                    Icon(Icons.Rounded.PieChart, null, Modifier.size(19.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("预算管理")
                }
            }
        }
        item {
            Panel {
                TitleRow("我的账户", "＋ 添加") {
                    editing = AccountEntity(report.book.id, UUID.randomUUID().toString(), "", Accounts.BANK)
                }
                Caption("期初金额加全部已入账流水。余额不符时，点账户右侧菜单校准。")
                Spacer(Modifier.height(8.dp))
                list.forEach { item ->
                    val account = item.account
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable {
                            vm.filter(SearchFilter(account = account.key))
                        }.heightIn(min = 61.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RoundIcon(accountIcon(account.kind), when (account.kind) {
                            Accounts.BANK, Accounts.ALIPAY -> colors.secondary
                            Accounts.CREDIT, Accounts.LOAN -> colors.tertiary
                            else -> colors.primary
                        }, Modifier.size(38.dp))
                        Spacer(Modifier.width(11.dp))
                        Column(Modifier.weight(1f)) {
                            Text(account.name, fontWeight = FontWeight.Medium, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (account.openingFen != 0L) Caption("期初 ${cash(account.openingFen)}")
                        }
                        Text(cash(item.balance), fontWeight = FontWeight.SemiBold, fontSize = 15.sp,
                            color = if (item.balance < 0 && !vm.hidden) colors.error else colors.onSurface)
                        ActionIcon(Icons.Rounded.MoreHoriz, "管理${account.name}", Modifier.width(38.dp), colors.onSurfaceVariant) {
                            editing = account
                        }
                    }
                }
                if (accounts.size > used.size) {
                    TextButton({ showAll = !showAll }, Modifier.fillMaxWidth()) {
                        Text(if (showAll) "收起零余额账户" else "查看全部 ${accounts.size} 个账户")
                    }
                }
            }
        }
        item {
            Panel {
                TitleRow("周期账单", "管理") { page(Page.SUBSCRIPTIONS) }
                Caption("每月固定支出  ${cash(activeBills.sumOf { it.subscription.amountFen })}")
                if (activeBills.isEmpty()) {
                    MenuLine("添加第一笔周期账单", Icons.Rounded.EventRepeat, "房租、会员或其他按月支出") { page(Page.SUBSCRIPTIONS) }
                }
                activeBills.take(3).forEach { bill ->
                    MenuLine(bill.subscription.name, Icons.Rounded.EventRepeat, "下次 ${bill.due.monthValue} 月 ${bill.due.dayOfMonth} 日",
                        cash(bill.subscription.amountFen)) { page(Page.SUBSCRIPTIONS) }
                }
            }
        }
    }
    editing?.let { account ->
        AccountDialog(vm, account, accounts) { editing = null }
    }
}

@Composable
private fun AccountDialog(vm: LedgerViewModel, account: AccountEntity, all: List<AccountBalance>, close: () -> Unit) {
    var name by rememberSaveable { mutableStateOf(account.name) }
    var kind by rememberSaveable { mutableStateOf(account.kind) }
    var debt by rememberSaveable { mutableStateOf(account.openingFen < 0 || (account.openingFen == 0L && kind in listOf(Accounts.CREDIT, Accounts.LOAN))) }
    var opening by rememberSaveable { mutableStateOf(if (account.openingFen == 0L) "" else Money.plain(abs(account.openingFen))) }
    val balance = all.find { it.account.key == account.key }?.balance ?: account.openingFen
    val delta = balance - account.openingFen
    var calibrate by rememberSaveable { mutableStateOf(false) }
    var current by rememberSaveable { mutableStateOf("") }
    var owed by rememberSaveable { mutableStateOf(balance < 0) }
    val value = if (calibrate) Money.parse(current) else if (opening.isBlank()) 0L else Money.parse(opening)
    val initial = value?.let { amount ->
        if (calibrate) (if (owed) -amount else amount) - delta else if (debt) -amount else amount
    }?.takeIf { it in -Money.MAX_FEN..Money.MAX_FEN }
    val duplicate = all.any { it.account.key != account.key && it.account.name == name.trim() }
    val new = account.name.isBlank()
    InputDialog(if (new) "添加账户" else "管理账户", initial != null && name.isNotBlank() && !duplicate, close, {
        vm.saveAccount(account.copy(name = name.trim(), kind = kind, openingFen = initial!!),
            if (calibrate) delta else null)
        close()
    }) {
        Field(name, "账户名称", max = 30) { name = it }
        if (duplicate) Caption("账户名称已存在", color = colors.error)
        if (account.key !in Accounts.names) {
            Picker("账户类型", kind, Accounts.names - Accounts.OTHER) {
                kind = it
                if (opening.isBlank()) debt = kind == Accounts.LOAN || kind == Accounts.CREDIT
            }
        }
        if (!new) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Option("设置期初", !calibrate, Modifier.weight(1f), compact = true) { calibrate = false }
                Option("余额校准", calibrate, Modifier.weight(1f), compact = true) { calibrate = true }
            }
        }
        if (calibrate) {
            Caption("账面余额 ${cash(balance)}，入账变动 ${cash(delta)}。输入实际余额后倒推期初，不会新增或删除交易。")
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Option("当前余额", !owed) { owed = false }
                Option("当前欠款", owed) { owed = true }
            }
            Field(current, "实际金额（元）", numeric = true, max = 24) { current = it }
            if (initial != null) Caption("期初将设为 ${cash(initial)}", color = colors.primary)
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Option("期初余额", !debt) { debt = false }
                Option("期初欠款", debt) { debt = true }
            }
            Field(opening, "记第一笔之前的金额（元）", numeric = true, max = 24) { opening = it }
        }
        if (initial == null && (!calibrate || current.isNotEmpty())) {
            Caption("请输入有效金额，最多两位小数", color = colors.error)
        }
        if (!new) {
            TextButton({ close(); vm.create(LocalDate.now(), account = account.key) }) { Text("用这个账户记一笔") }
            TextButton({ close(); vm.create(LocalDate.now(), account = account.key, transfer = true) }) { Text("从这个账户转出") }
        }
    }
}

@Composable
internal fun BudgetPage(vm: LedgerViewModel, report: MonthReport, custom: List<CustomCategory>) {
    var edit by remember { mutableStateOf<String?>(null) }
    val limit = report.book.budgetFen
    val spent = report.totals.net
    val netByName = report.categories.associate { it.name to it.amount }
    val names = (report.budgets.keys + netByName.keys + categories(TransactionType.EXPENSE, custom)).distinct()
    LazyColumn(
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 30.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Panel {
                TitleRow("${report.month.monthValue} 月预算", if (limit > 0) "修改" else "设置预算") { edit = "" }
                if (limit > 0) {
                    Text(cash(limit), fontWeight = FontWeight.Bold, fontSize = 27.sp)
                    Spacer(Modifier.height(14.dp))
                    if (!vm.hidden) Track(spent.toFloat() / limit, if (spent <= limit) colors.primary else colors.error)
                    Spacer(Modifier.height(11.dp))
                    Caption("净支出 ${cash(spent)}   ${if (report.remaining < 0) "超出" else "剩余"} ${cash(abs(report.remaining))}")
                    if (report.isCurrent) Caption("还剩 ${report.daysLeft} 天，平均每天可用 ${cash(report.dailyAllowance)}")
                } else Caption("给「${report.book.name}」设置每月支出上限。")
                Caption("预算按月重复使用。退款和报销会冲减支出。")
            }
        }
        item {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween) {
                Text("分类预算", fontSize = 17.sp, fontWeight = FontWeight.Bold)
                Caption("已设 ${report.budgets.size} 项")
            }
        }
        items(names, key = { it }) { name ->
            val amount = netByName[name] ?: 0L
            val budget = report.budgets[name] ?: 0L
            val badge = badge(name)
            Panel(Modifier.clip(RoundedCornerShape(20.dp)).clickable { edit = name }) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    RoundIcon(badge.icon, badge.tint, Modifier.size(36.dp))
                    Column(Modifier.weight(1f)) {
                        Text(name, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                        Caption(if (budget > 0) "${cash(amount)} / ${cash(budget)}" else "净支出 ${cash(amount)}")
                    }
                    if (budget == 0L) Caption("设置", color = colors.primary)
                    else if (!vm.hidden) Caption(
                        if (amount > budget) "超出 ${cash(amount - budget)}" else "剩余 ${cash(budget - amount)}",
                        color = if (amount > budget) colors.error else colors.primary
                    )
                    Icon(Icons.Rounded.ChevronRight, null, Modifier.size(18.dp), tint = colors.outline)
                }
                if (budget > 0L && !vm.hidden) {
                    Spacer(Modifier.height(12.dp))
                    Track(amount.toFloat() / budget, if (amount > budget) colors.error else badge.tint)
                }
            }
        }
    }
    edit?.let { name ->
        val existing = if (name.isEmpty()) limit else report.budgets[name] ?: 0L
        var raw by rememberSaveable(name) { mutableStateOf(if (existing == 0L) "" else Money.plain(existing)) }
        val amount = Money.parse(raw)
        InputDialog(if (name.isEmpty()) "设置月预算" else "$name · 分类预算", amount != null, { edit = null }, {
            vm.budget(report.book.id, name.ifEmpty { null }, amount!!)
            edit = null
        }) {
            Field(raw, "每月预算（元）", numeric = true, max = 24) { raw = it }
            Caption("输入 0 可取消这项预算。")
        }
    }
}
