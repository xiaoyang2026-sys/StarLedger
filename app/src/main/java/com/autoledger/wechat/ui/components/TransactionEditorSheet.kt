package com.autoledger.wechat.ui.components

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
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.KeyboardType
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.autoledger.wechat.parser.WeChatNotificationParser
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val editorTime = DateTimeFormatter.ofPattern("HH:mm")
private val editorDate = DateTimeFormatter.ofPattern("yyyy/MM/dd")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TransactionEditorSheet(
    vm: LedgerViewModel, editor: EditorSession, report: MonthReport,
    accounts: List<AccountBalance>, custom: List<CustomCategory>
) {
    val seed = editor.seed
    val existing = editor.original
    val context = LocalContext.current
    val focus = LocalFocusManager.current
    val zone = ZoneId.systemDefault()
    var type by rememberSaveable { mutableStateOf(seed.type) }
    val amountFocus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    var input by rememberSaveable(stateSaver = TextFieldValue.Saver) {
        val initial = if (seed.amountFen > 0) Money.plain(seed.amountFen) else ""
        mutableStateOf(TextFieldValue(initial, TextRange(initial.length)))
    }
    val expression = input.text
    fun setAmount(value: String) {
        input = TextFieldValue(value, TextRange(value.length))
    }
    var merchant by rememberSaveable { mutableStateOf(seed.merchant) }
    var note by rememberSaveable { mutableStateOf(seed.note) }
    var category by rememberSaveable { mutableStateOf(seed.category) }
    var stamp by rememberSaveable { mutableLongStateOf(seed.timestamp) }
    var account by rememberSaveable { mutableStateOf(seed.accountId) }
    var target by rememberSaveable { mutableStateOf(seed.toAccountId ?: Accounts.BANK) }
    var expanded by rememberSaveable { mutableStateOf(false) }
    var customSelection by rememberSaveable { mutableStateOf(existing != null || seed.amountFen > 0L) }
    var learn by rememberSaveable { mutableStateOf(true) }
    var deleting by remember { mutableStateOf(false) }
    var showExpression by rememberSaveable { mutableStateOf(false) }
    var tool by rememberSaveable { mutableStateOf("") }
    var convertedNote by rememberSaveable { mutableStateOf("") }
    var convertedAmount by rememberSaveable { mutableLongStateOf(0L) }
    var people by rememberSaveable { mutableIntStateOf(0) }
    var advance by rememberSaveable { mutableStateOf(false) }
    var feeAmount by rememberSaveable { mutableLongStateOf(0L) }
    var feeAccount by rememberSaveable { mutableStateOf("") }
    var feeInterest by rememberSaveable { mutableStateOf(false) }
    val rules by vm.rules.collectAsStateWithLifecycle()
    val options = accounts.associate { it.account.key to it.account.name }.ifEmpty { Accounts.names }
    val choices = categories(type, custom)
    val isTransfer = type == TransactionType.TRANSFER
    val dateTime = Instant.ofEpochMilli(stamp).atZone(zone)
    val amount = remember(expression) { Money.calculate(expression) }
    val split = EqualSplit.of(amount, people)
    val hasFee = isTransfer && feeAmount > 0L
    val feeMatches = !hasFee || feeAccount == account || feeAccount == target
    val canSplit = existing == null && type == TransactionType.EXPENSE
    val splitValid = people == 0 || (split != null && (!advance || account != Accounts.RECEIVABLE))
    val valid = amount != null && amount > 0 && (!isTransfer || account != target) && feeMatches && splitValid && !vm.saving
    fun showTool(name: String) {
        focus.clearFocus()
        tool = name
    }
    val exactRule = rules.find { it.ledgerId == seed.ledgerId && it.merchant == merchant.trim() &&
        it.direction == TransactionType.direction(type) }
    val suggested = if (!isTransfer && merchant.isNotBlank()) {
        exactRule?.category ?: WeChatNotificationParser.inferCategory(type, merchant, merchant)
            .takeIf { it !in listOf("其他", "微信收款") && it in choices }
    } else null
    val selected = if (customSelection || suggested == null) category else suggested
    val shown = if (expanded || choices.size <= 8) (choices + selected).distinct()
        else if (selected in choices.take(8)) choices.take(8) else choices.take(7) + selected
    fun setMovement(name: String) {
        category = name
        val movement = Accounts.movements[name] ?: return
        account = movement.first
        target = movement.second
    }

    fun save(again: Boolean) {
        if (!valid) return
        val name = merchant.trim().ifEmpty {
            when (type) {
                TransactionType.INCOME -> "手动收入"
                TransactionType.TRANSFER -> selected
                TransactionType.REFUND -> "退款冲抵"
                TransactionType.REIMBURSE -> "报销到账"
                else -> "手动支出"
            }
        }
        val details = buildList {
            if (note.isNotBlank()) add(note.trim())
            if (amount == convertedAmount && convertedNote.isNotBlank()) add(convertedNote)
            if (split != null) add("AA ${split.people} 人，合计 ¥${Money.plain(split.total)}")
        }
        val extra = when {
            split != null && advance -> CompanionPosting.Advance(split)
            hasFee -> CompanionPosting.Cost(feeAmount, feeAccount, feeInterest)
            else -> null
        }
        val row = seed.copy(
            amountFen = split?.mine ?: amount, type = type, category = selected, merchant = name,
            note = details.joinToString(" · "),
            accountId = account, toAccountId = if (isTransfer) target else null, timestamp = stamp
        )
        focus.clearFocus()
        vm.save(row, learn, again, extra)
    }

    ModalBottomSheet(
        onDismissRequest = vm::dismissEditor, sheetState = rememberModalBottomSheetState(true),
        modifier = Modifier.statusBarsPadding(),
        containerColor = colors.surface, dragHandle = null
    ) {
        Column(Modifier.fillMaxWidth().imePadding().padding(horizontal = 18.dp)) {
            Row(Modifier.fillMaxWidth().heightIn(min = 55.dp), verticalAlignment = Alignment.CenterVertically) {
                val title = when {
                    seed.pending -> "核对后入账"
                    existing != null -> "编辑账单"
                    else -> "记一笔"
                }
                Text(title, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.width(12.dp))
                Text(report.book.name, Modifier.weight(1f), fontSize = 13.sp, color = colors.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (existing == null && expression.isBlank() && merchant.isBlank() && note.isBlank() && !isTransfer && people == 0) {
                    TextButton({ showTool("text") }) { Text("文字记账") }
                }
                if (existing != null) ActionIcon(Icons.Rounded.DeleteOutline, "删除账单", tint = colors.error) { deleting = true }
                ActionIcon(Icons.Rounded.Close, "关闭编辑", action = vm::dismissEditor)
            }
            Column(
                Modifier.weight(1f, fill = false).fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(Modifier.fillMaxWidth().padding(top = 3.dp), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    TransactionType.labels.forEach { (id, label) ->
                        Option(label, type == id, Modifier.weight(1f), compact = true) {
                            if (id != type) {
                                focus.clearFocus()
                                val before = type
                                type = id
                                people = 0
                                advance = false
                                feeAmount = 0
                                feeAccount = ""
                                feeInterest = false
                                expanded = false
                                customSelection = false
                                if (id == TransactionType.TRANSFER) {
                                    setMovement("账户互转")
                                } else {
                                    if (before == TransactionType.TRANSFER) account = seed.accountId
                                    val available = categories(id, custom)
                                    if (category !in available) {
                                        category = if (id == TransactionType.INCOME) "其他" else available.first()
                                    }
                                }
                            }
                        }
                    }
                }
                if (seed.pending) {
                    Caption("这笔交易还未计入收支。请核对是否已从其他渠道记录。", color = colors.tertiary)
                }
                OutlinedTextField(
                    input, { next ->
                        if (next.text.length <= 80) {
                            val clean = next.text.replace("￥", "").replace("¥", "")
                            if (clean == next.text) input = next else setAmount(clean)
                        }
                    },
                    modifier = Modifier.fillMaxWidth().focusRequester(amountFocus), prefix = { Text("¥ ", fontSize = 21.sp) },
                    textStyle = TextStyle(fontSize = if (expression.length > 13) 21.sp else 30.sp,
                        fontWeight = FontWeight.SemiBold, color = colors.onSurface),
                    placeholder = { Text("0.00", fontSize = 28.sp, color = colors.outline) },
                    trailingIcon = {
                        ActionIcon(Icons.Rounded.Calculate, "金额计算器", tint = colors.primary) {
                            showExpression = !showExpression
                        }
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true, shape = RoundedCornerShape(18.dp),
                    isError = expression.isNotBlank() && (amount == null || amount <= 0L)
                )
                if (showExpression) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        listOf("+", "−", "×", "÷", "清空").forEach { op ->
                            Option(op, false, Modifier.weight(1f), compact = true) {
                                when {
                                    op == "清空" -> setAmount("")
                                    expression.lastOrNull() in listOf('+', '−', '×', '÷', '-', '*', '/') ->
                                        setAmount(expression.dropLast(1) + op)
                                    expression.isNotBlank() && expression.length < 80 -> setAmount(expression + op)
                                }
                                amountFocus.requestFocus()
                                keyboard?.show()
                            }
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Option("外币折算", convertedAmount == amount && convertedNote.isNotEmpty(),
                            Modifier.weight(1f), icon = Icons.Rounded.CurrencyExchange) { showTool("currency") }
                        if (canSplit) {
                            Option("AA 分摊", people > 0, Modifier.weight(1f), icon = Icons.Rounded.Groups) {
                                if (amount == null || amount < 2) amountFocus.requestFocus() else showTool("split")
                            }
                        }
                    }
                    if (canSplit && (amount == null || amount < 2)) Caption("先输入整笔金额，再选择 AA 分摊。")
                }
                if (amount == convertedAmount && convertedNote.isNotBlank()) {
                    DetailNote(convertedNote) { convertedNote = "" }
                }
                if (people > 0) {
                    val message = when {
                        split == null -> "金额不足以按 $people 人分摊"
                        advance && account == Accounts.RECEIVABLE -> "请使用实际付款账户，不能从应收借款垫付"
                        else -> "AA $people 人 · 自付 ¥${Money.format(split.mine)}" +
                            if (advance) " · 垫付 ¥${Money.format(split.others)}" else ""
                    }
                    DetailNote(message, !splitValid) { people = 0; advance = false }
                }
                if (expression.any { it in "+-*×÷/−" } && amount != null && amount > 0) {
                    Caption("= ¥${Money.format(amount)}", color = colors.primary)
                } else if (expression.isNotBlank() && (amount == null || amount == 0L)) {
                    Caption("请输入正数，金额最多两位小数，或补全算式", color = colors.error)
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    val date = dateTime.toLocalDate()
                    Option(if (date == LocalDate.now()) "今天" else date.format(editorDate), false, icon = Icons.Rounded.CalendarMonth) {
                        focus.clearFocus()
                        val dialog = DatePickerDialog(context, { _, y, m, d ->
                            stamp = LocalDate.of(y, m + 1, d).atTime(dateTime.toLocalTime()).atZone(zone).toInstant().toEpochMilli()
                        }, date.year, date.monthValue - 1, date.dayOfMonth)
                        dialog.datePicker.minDate = 0L
                        dialog.show()
                    }
                    Spacer(Modifier.width(7.dp))
                    Option(dateTime.format(editorTime), false, icon = Icons.Rounded.Schedule) {
                        focus.clearFocus()
                        TimePickerDialog(context, { _, hour, minute ->
                            stamp = date.atTime(hour, minute).atZone(zone).toInstant().toEpochMilli()
                        }, dateTime.hour, dateTime.minute, true).show()
                    }
                    Spacer(Modifier.weight(1f))
                    if (date != LocalDate.now().minusDays(1)) {
                        TextButton({
                            stamp = LocalDate.now().minusDays(1).atTime(dateTime.toLocalTime()).atZone(zone).toInstant().toEpochMilli()
                        }) { Text("昨天") }
                    }
                }
                if (!isTransfer && existing == null && report.shortcuts.any { it.type == type }) {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                        report.shortcuts.filter { it.type == type }.forEach { recent ->
                            Option(recent.merchant.take(12), false, icon = Icons.Rounded.History) {
                                merchant = recent.merchant
                                category = recent.category
                                account = recent.accountId
                                customSelection = true
                                if (expression.isBlank()) setAmount(Money.plain(recent.amountFen))
                            }
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(if (isTransfer) "资金用途" else "分类", fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                    if (suggested != null && !customSelection) Caption("  已匹配 $suggested", color = colors.primary)
                    Spacer(Modifier.weight(1f))
                    if (choices.size > 8) Text(
                        if (expanded) "收起" else "全部 ${choices.size} 项",
                        Modifier.clip(CircleShape).clickable { expanded = !expanded }.padding(7.dp),
                        color = colors.primary, fontSize = 13.sp
                    )
                }
                CategoryGrid(shown, selected) {
                    customSelection = true
                    if (isTransfer) setMovement(it) else category = it
                }
                if (isTransfer) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Picker("转出账户", account, options, Modifier.weight(1f)) { account = it }
                        ActionIcon(Icons.Rounded.SwapHoriz, "交换账户") {
                            val previous = target
                            target = account
                            account = previous
                        }
                        Picker("转入账户", target, options, Modifier.weight(1f)) { target = it }
                    }
                    if (account == target) Caption("请选择两个不同的账户", color = colors.error)
                    else if (existing == null || seed.pending) {
                        if (hasFee) {
                            DetailNote(if (feeMatches) "${options[feeAccount]} · ${if (feeInterest) "利息" else "手续费"} ¥${Money.format(feeAmount)}"
                                else "扣费账户已变动，请重新选择", !feeMatches) { feeAmount = 0 }
                        }
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Caption("本金只影响账户余额。", Modifier.weight(1f))
                            TextButton({ showTool("fee") }) { Text(if (hasFee) "修改费用" else "另记手续费或利息") }
                        }
                    } else Caption("本金只影响账户余额，费用可在明细中单独修改。")
                } else {
                    Picker(if (type == TransactionType.EXPENSE) "付款账户" else "收款账户",
                        account, options, icon = Icons.Rounded.AccountBalanceWallet) { account = it }
                    if (TransactionType.isOffset(type)) Caption("按到账日期冲减所选分类的支出。")
                }
                Field(merchant, if (isTransfer) "对象或用途（选填）" else "商户或对象（选填）", max = 160) {
                    merchant = it
                }
                if (merchant.isNotBlank() && merchant !in WeChatNotificationParser.genericMerchants &&
                    type in listOf(TransactionType.EXPENSE, TransactionType.INCOME)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(learn, { learn = it })
                        Text("以后在这个账本用同一分类", fontSize = 13.sp, color = colors.onSurfaceVariant)
                    }
                }
                Field(note, "备注（选填）", max = 512) { note = it }
                if (existing != null) {
                    Caption("来源  ${TransactionSource.labels[existing.source]}")
                    if (!existing.pending) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton({ vm.create(LocalDate.now(), existing) }) { Text("再记一笔") }
                            if (existing.type == TransactionType.EXPENSE) {
                                OutlinedButton({ vm.create(LocalDate.now(), existing, offset = true) }) { Text("登记退款") }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(4.dp))
            }
            Row(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (existing == null) {
                    OutlinedButton({ save(true) }, Modifier.height(49.dp), enabled = valid) { Text("保存再记") }
                } else if (existing.pending) {
                    OutlinedButton({ vm.delete(existing) }, Modifier.height(49.dp), enabled = !vm.saving) { Text("忽略") }
                }
                Button({ save(false) }, modifier = Modifier.weight(1f).height(49.dp), enabled = valid) {
                    Text(if (seed.pending) "确认入账" else "保存", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
    val closeTool = { tool = "" }
    when (tool) {
        "text" -> QuickEntryDialog(closeTool) { draft ->
            val tx = draft.tx
            type = tx.type
            category = tx.category
            merchant = tx.merchant.takeUnless { it in WeChatNotificationParser.genericMerchants }.orEmpty()
            account = draft.from
            target = draft.to ?: Accounts.BANK
            customSelection = false
            stamp = draft.date?.atTime(dateTime.toLocalTime())?.atZone(zone)?.toInstant()?.toEpochMilli() ?: stamp
            setAmount(Money.plain(tx.amountFen))
            convertedNote = ""
            showExpression = false
            closeTool()
        }
        "currency" -> ConversionDialog(amount?.let(Money::plain).orEmpty(), closeTool) { conversion ->
            setAmount(Money.plain(conversion.fen))
            convertedNote = conversion.detail
            convertedAmount = conversion.fen
            closeTool()
        }
        "split" -> if (amount != null) SplitDialog(amount, people, advance, closeTool) { count, paid ->
            advance = paid
            people = count
            closeTool()
        }
        "fee" -> CostDialog(options, account, target, feeAmount, feeAccount, feeInterest, closeTool) { fen, key, interest ->
            feeAmount = fen
            feeAccount = key
            feeInterest = interest
            closeTool()
        }
    }
    if (deleting && existing != null) {
        Confirm("删除这笔账单？", "删除后会同步更新余额和统计。", "删除", { deleting = false }, true) {
            deleting = false
            vm.delete(existing)
        }
    }
}

@Composable
private fun DetailNote(text: String, error: Boolean = false, remove: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
        .background(if (error) colors.errorContainer else colors.primaryContainer).padding(start = 12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(text, Modifier.weight(1f), fontSize = 13.sp,
            color = if (error) colors.onErrorContainer else colors.onPrimaryContainer)
        ActionIcon(Icons.Rounded.Close, "移除附加信息", Modifier.size(38.dp), action = remove)
    }
}

@Composable
private fun CategoryGrid(names: List<String>, current: String, select: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
        names.chunked(4).forEach { group ->
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                group.forEach { name ->
                    val badge = badge(name)
                    val active = name == current
                    Column(
                        Modifier.weight(1f).clip(RoundedCornerShape(14.dp))
                            .background(if (active) colors.primaryContainer else colors.surfaceVariant.copy(alpha = .58f))
                            .clickable { select(name) }.padding(vertical = 9.dp, horizontal = 3.dp),
                        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Icon(if (active) Icons.Rounded.CheckCircle else badge.icon, null,
                            Modifier.size(21.dp), if (active) colors.primary else badge.tint)
                        Text(name, fontSize = 12.sp, color = if (active) colors.onPrimaryContainer else colors.onSurface,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                            overflow = TextOverflow.Ellipsis, maxLines = 1)
                    }
                }
                repeat(4 - group.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}
