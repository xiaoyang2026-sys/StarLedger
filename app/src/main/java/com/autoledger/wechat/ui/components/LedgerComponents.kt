package com.autoledger.wechat.ui.components

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ShowChart
import androidx.compose.material.icons.automirrored.rounded.CallReceived
import androidx.compose.material.icons.automirrored.rounded.CallMade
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.input.KeyboardType
import com.autoledger.wechat.parser.WeChatNotificationParser

val colors: ColorScheme @Composable get() = MaterialTheme.colorScheme

@Composable
fun cash(fen: Long, prefix: String = "¥"): String =
    if (LocalAmountsHidden.current) "••••" else prefix + Money.format(fen)

@Composable
fun amountColor(type: String) = when (type) {
    TransactionType.INCOME -> colors.primary
    TransactionType.REFUND, TransactionType.REIMBURSE -> colors.secondary
    TransactionType.TRANSFER -> colors.tertiary
    else -> colors.onSurface
}

fun categories(direction: String, custom: List<CustomCategory>): List<String> {
    if (direction == TransactionType.TRANSFER) return Accounts.movements.keys.toList()
    val income = direction == TransactionType.INCOME
    val defaults = if (income) WeChatNotificationParser.INCOME_CATEGORIES else WeChatNotificationParser.EXPENSE_CATEGORIES
    val names = custom.filter { it.direction == TransactionType.direction(direction) }.map { it.name }
    return (names + defaults).distinct()
}

fun accountName(key: String?, accounts: List<AccountBalance>): String =
    accounts.firstOrNull { it.account.key == key }?.account?.name ?: Accounts.names[key] ?: "未指定"

fun accountIcon(kind: String) = when (kind) {
    Accounts.WECHAT, Accounts.LINGQIANTONG -> Icons.Rounded.ChatBubble
    Accounts.ALIPAY -> Icons.Rounded.AccountBalanceWallet
    Accounts.BANK -> Icons.Rounded.AccountBalance
    Accounts.CREDIT -> Icons.Rounded.CreditCard
    Accounts.CASH -> Icons.Rounded.Payments
    Accounts.SAVINGS -> Icons.Rounded.Savings
    Accounts.INVESTMENT -> Icons.AutoMirrored.Rounded.ShowChart
    Accounts.RECEIVABLE -> Icons.AutoMirrored.Rounded.CallReceived
    Accounts.LOAN -> Icons.AutoMirrored.Rounded.CallMade
    else -> Icons.Rounded.MoreHoriz
}

data class Badge(val icon: ImageVector, val tint: Color)

fun badge(name: String): Badge = when (name) {
    "餐饮美食" -> Badge(Icons.Rounded.Restaurant, Color(0xFFE48336))
    "交通出行" -> Badge(Icons.Rounded.DirectionsBus, Color(0xFF427FD5))
    "购物消费" -> Badge(Icons.Rounded.ShoppingBag, Color(0xFFD96583))
    "娱乐休闲" -> Badge(Icons.Rounded.SportsEsports, Color(0xFF9163DA))
    "医疗健康" -> Badge(Icons.Rounded.MedicalServices, Color(0xFFE46369))
    "转账红包", "人情往来", "礼金" -> Badge(Icons.Rounded.CardGiftcard, Color(0xFFDB5962))
    "水电通讯" -> Badge(Icons.Rounded.Bolt, Color(0xFFE5A322))
    "住房物业" -> Badge(Icons.Rounded.Home, Color(0xFF4A8AB6))
    "学习教育" -> Badge(Icons.Rounded.School, Color(0xFF6467CF))
    "旅行度假" -> Badge(Icons.Rounded.Flight, Color(0xFF309FB8))
    "服饰美容" -> Badge(Icons.Rounded.Checkroom, Color(0xFFC0519F))
    "家庭育儿" -> Badge(Icons.Rounded.ChildCare, Color(0xFFE28965))
    "宠物" -> Badge(Icons.Rounded.Pets, Color(0xFFA4795C))
    "生活日用" -> Badge(Icons.Rounded.LocalMall, Color(0xFF0C9C93))
    "工资奖金", "兼职副业", "经营收入" -> Badge(Icons.Rounded.Work, Color(0xFF109978))
    "微信收款", "退款返现", "理财收益", "租金" -> Badge(Icons.Rounded.Savings, Color(0xFF219B80))
    "投资亏损", "经营成本", "保险税费", "利息手续费" -> Badge(Icons.Rounded.AccountBalance, Color(0xFF597C9D))
    in Accounts.movements -> Badge(Icons.Rounded.SwapHoriz, Color(0xFF4672B6))
    else -> Badge(Icons.Rounded.Category, Color(0xFF73859B))
}

@Composable
fun RoundIcon(icon: ImageVector, tint: Color = colors.primary, modifier: Modifier = Modifier) {
    val foreground = if (colors.surface.luminance() < .3f) androidx.compose.ui.graphics.lerp(tint, Color.White, .3f) else tint
    Box(
        modifier.size(42.dp).background(tint.copy(alpha = .13f), RoundedCornerShape(15.dp)),
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, null, tint = foreground, modifier = Modifier.size(22.dp))
    }
}

@Composable
fun Panel(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    Surface(modifier.fillMaxWidth(), shape = RoundedCornerShape(21.dp), color = colors.surface) {
        Column(Modifier.padding(horizontal = 17.dp, vertical = 16.dp), content = content)
    }
}

@Composable
fun TitleRow(title: String, action: String? = null, onClick: () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().heightIn(min = 36.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), fontSize = 17.sp, fontWeight = FontWeight.Bold, color = colors.onSurface)
        if (action != null) {
            Text(action, Modifier.clip(CircleShape).clickable(onClick = onClick).padding(horizontal = 8.dp, vertical = 9.dp),
                fontSize = 13.sp, fontWeight = FontWeight.Medium, color = colors.primary)
        }
    }
}

@Composable
fun Caption(text: String, modifier: Modifier = Modifier, color: Color = colors.onSurfaceVariant) {
    Text(text, modifier, color = color, fontSize = 12.sp, lineHeight = 18.sp)
}

@Composable
fun ActionIcon(icon: ImageVector, label: String, modifier: Modifier = Modifier, tint: Color = colors.onSurface, action: () -> Unit) {
    IconButton(onClick = action, modifier = modifier) {
        Icon(icon, label, tint = tint, modifier = Modifier.size(23.dp))
    }
}

@Composable
fun BackHeader(title: String, onBack: () -> Unit, end: @Composable RowScope.() -> Unit = {}) {
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        ActionIcon(Icons.AutoMirrored.Rounded.ArrowBack, "返回", action = onBack)
        Text(title, Modifier.weight(1f), fontWeight = FontWeight.Bold, fontSize = 20.sp)
        end()
    }
}

@Composable
fun Option(
    label: String, active: Boolean, modifier: Modifier = Modifier, icon: ImageVector? = null,
    compact: Boolean = false, onClick: () -> Unit
) {
    val foreground = if (active) colors.onPrimaryContainer else colors.onSurfaceVariant
    Row(
        modifier.clip(CircleShape).background(if (active) colors.primaryContainer else colors.surfaceVariant)
            .semantics { selected = active }.clickable(onClick = onClick).padding(horizontal = if (compact) 4.dp else 13.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center
    ) {
        if (icon != null) {
            Icon(icon, null, Modifier.size(16.dp), tint = foreground)
            Spacer(Modifier.width(5.dp))
        }
        Text(label, color = foreground, fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
            fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun MenuLine(
    title: String,
    icon: ImageVector,
    subtitle: String? = null,
    value: String? = null,
    tint: Color = colors.primary,
    onClick: () -> Unit
) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable(onClick = onClick)
            .heightIn(min = 60.dp).padding(vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(11.dp)
    ) {
        RoundIcon(icon, tint, Modifier.size(37.dp))
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            if (subtitle != null) Caption(subtitle)
        }
        if (value != null) Caption(value, color = colors.primary)
        Icon(Icons.Rounded.ChevronRight, null, tint = colors.outline, modifier = Modifier.size(19.dp))
    }
}

@Composable
fun Track(fraction: Float, color: Color = colors.primary, track: Color = colors.surfaceVariant) {
    Box(Modifier.fillMaxWidth().height(7.dp).clip(CircleShape).background(track)) {
        Box(Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).fillMaxHeight().clip(CircleShape).background(color))
    }
}

@Composable
fun Confirm(title: String, message: String, confirm: String, onDismiss: () -> Unit, danger: Boolean = false, action: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, fontWeight = FontWeight.Bold, fontSize = 19.sp) },
        text = { Text(message, fontSize = 15.sp, lineHeight = 23.sp) },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
        confirmButton = {
            TextButton(onClick = action) { Text(confirm, color = if (danger) colors.error else colors.primary) }
        }
    )
}

@Composable
fun Field(
    value: String, label: String, modifier: Modifier = Modifier,
    numeric: Boolean = false, max: Int = 100, onChange: (String) -> Unit
) {
    OutlinedTextField(
        value, { if (it.length <= max) onChange(it) }, modifier.fillMaxWidth(),
        label = { Text(label) }, singleLine = true, shape = RoundedCornerShape(14.dp),
        keyboardOptions = KeyboardOptions(keyboardType = if (numeric) KeyboardType.Decimal else KeyboardType.Text)
    )
}

@Composable
fun InputDialog(
    title: String, valid: Boolean, discard: () -> Unit, save: () -> Unit,
    confirmLabel: String = "保存", content: @Composable ColumnScope.() -> Unit
) {
    AlertDialog(
        onDismissRequest = discard, title = { Text(title, fontWeight = FontWeight.Bold, fontSize = 19.sp) },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                content()
            }
        },
        dismissButton = { TextButton(onClick = discard) { Text("取消") } },
        confirmButton = { Button(onClick = save, enabled = valid) { Text(confirmLabel) } }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Sheet(
    title: String, onDismiss: () -> Unit,
    content: @Composable ColumnScope.() -> Unit
) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(true),
        modifier = Modifier.statusBarsPadding(), containerColor = colors.surface) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(title, fontSize = 21.sp, fontWeight = FontWeight.Bold)
            content()
        }
    }
}

@Composable
fun Picker(
    label: String, choice: String, options: Map<String, String>, modifier: Modifier = Modifier,
    icon: ImageVector? = null, onSelect: (String) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    Box(modifier) {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(colors.surfaceVariant)
                .clickable { expanded = true }.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (icon != null) {
                Icon(icon, null, Modifier.size(20.dp), colors.primary)
                Spacer(Modifier.width(8.dp))
            }
            Column(Modifier.weight(1f)) {
                Caption(label)
                Text(options[choice] ?: choice, fontWeight = FontWeight.Medium, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Icon(Icons.Rounded.KeyboardArrowDown, null, Modifier.size(18.dp), tint = colors.onSurfaceVariant)
        }
        DropdownMenu(expanded, { expanded = false }, modifier = Modifier.heightIn(max = 320.dp)) {
            options.forEach { (key, text) ->
                DropdownMenuItem(
                    text = { Text(text, color = if (key == choice) colors.primary else colors.onSurface) },
                    onClick = { expanded = false; onSelect(key) }
                )
            }
        }
    }
}
