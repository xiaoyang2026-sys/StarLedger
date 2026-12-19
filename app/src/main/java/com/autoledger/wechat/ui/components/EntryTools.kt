package com.autoledger.wechat.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.foundation.shape.RoundedCornerShape
import com.autoledger.wechat.parser.QuickEntryParser
import com.autoledger.wechat.parser.QuickDraft
import com.autoledger.wechat.data.TransactionType
import com.autoledger.wechat.data.Accounts
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.autoledger.wechat.data.Conversion
import com.autoledger.wechat.data.EqualSplit
import com.autoledger.wechat.data.Money

private val currencies = linkedMapOf(
    "USD" to "USD 美元", "HKD" to "HKD 港元", "EUR" to "EUR 欧元", "JPY" to "JPY 日元",
    "GBP" to "GBP 英镑", "SGD" to "SGD 新加坡元", "TWD" to "TWD 新台币", "KRW" to "KRW 韩元",
    "THB" to "THB 泰铢", "AUD" to "AUD 澳元", "CAD" to "CAD 加元", "MOP" to "MOP 澳门元",
    "OTHER" to "其他币种"
)

@Composable
internal fun ConversionDialog(initial: String, close: () -> Unit, apply: (Conversion) -> Unit) {
    var currency by rememberSaveable { mutableStateOf("USD") }
    var code by rememberSaveable { mutableStateOf("") }
    var original by rememberSaveable { mutableStateOf(initial) }
    var rate by rememberSaveable { mutableStateOf("") }
    val unit = if (currency == "OTHER") code else currency
    val conversion = Conversion.of(unit, original, rate)
    InputDialog("外币折算", conversion != null, close, { conversion?.let(apply) }, "使用此金额") {
        Picker("原币种", currency, currencies) { currency = it; rate = "" }
        if (currency == "OTHER") {
            Field(code, "三位币种代码", max = 3) { code = it.uppercase() }
        }
        Field(original, "原币金额", numeric = true, max = 17) { original = it }
        Field(rate, "1 $unit 可兑换的人民币", numeric = true, max = 18) { rate = it }
        if (conversion != null) {
            Text("折合 ¥${Money.format(conversion.fen)}", fontSize = 19.sp,
                fontWeight = FontWeight.Bold, color = colors.primary)
        } else if (rate.isNotBlank() && original.isNotBlank()) {
            Caption("请检查原币金额和汇率，折算结果至少为 0.01 元。", color = colors.error)
        }
        Caption("请按实际结算汇率填写。金额按人民币入账，原币和汇率会随备注保存。")
    }
}

@Composable
internal fun SplitDialog(
    total: Long, previous: Int, advance: Boolean, close: () -> Unit, apply: (Int, Boolean) -> Unit
) {
    var people by rememberSaveable { mutableStateOf(if (previous < 2) "2" else previous.toString()) }
    var paidAll by rememberSaveable { mutableStateOf(advance) }
    val split = EqualSplit.of(total, people.toIntOrNull())
    InputDialog("AA 分摊", split != null, close, { split?.let { apply(it.people, paidAll) } }, "应用分摊") {
        Text("本次合计 ¥${Money.format(total)}", fontWeight = FontWeight.SemiBold)
        Field(people, "总人数（含自己）", numeric = true, max = 3) { people = it.filter(Char::isDigit) }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("我先垫付全款", Modifier.weight(1f), fontSize = 15.sp)
            Switch(paidAll, { paidAll = it })
        }
        if (split == null) {
            Caption("可填 2 至 999 人，每人至少分到 0.01 元。", color = colors.error)
        } else {
            Text("我的支出 ¥${Money.format(split.mine)}", color = colors.primary,
                fontWeight = FontWeight.Bold, fontSize = 18.sp)
            if (split.extraPeople > 0) {
                Caption("按分均摊，含你在内的 ${split.extraPeople} 人各多 0.01 元，其余每人 ¥${Money.format(split.base)}。")
            }
            Caption(if (paidAll) "另记应收 ¥${Money.format(split.others)}，朋友还款时可用「转账 → 收回本金」。"
                else "只记自己的份额。")
        }
    }
}

@Composable
internal fun CostDialog(
    accounts: Map<String, String>, from: String, to: String, previousFen: Long,
    previousAccount: String, wasInterest: Boolean, close: () -> Unit, apply: (Long, String, Boolean) -> Unit
) {
    var amount by rememberSaveable { mutableStateOf(if (previousFen > 0) Money.plain(previousFen) else "") }
    var interest by rememberSaveable { mutableStateOf(wasInterest) }
    var paidFrom by rememberSaveable { mutableStateOf(previousAccount.takeIf { it == from || it == to } ?: from) }
    val fen = Money.parse(amount)?.takeIf { it > 0 }
    InputDialog("转账附加费用", fen != null, close, { fen?.let { apply(it, paidFrom, interest) } }, "添加费用") {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Option("手续费", !interest, Modifier.weight(1f)) { interest = false }
            Option("利息", interest, Modifier.weight(1f)) { interest = true }
        }
        Field(amount, "费用金额（元）", numeric = true, max = 20) { amount = it }
        Picker("从哪个账户扣费", paidFrom, accounts.filterKeys { it == from || it == to }) { paidFrom = it }
        Caption("转账金额请填本金。费用另外记为一笔支出，两笔同时保存，之后可单独编辑或删除。")
    }
}

@Composable
internal fun QuickEntryDialog(close: () -> Unit, apply: (QuickDraft) -> Unit) {
    // Do not persist pasted financial text across process recreation.
    var raw by remember { mutableStateOf("") }
    val draft = remember(raw) { QuickEntryParser.parse(raw) }
    InputDialog("文字记账", draft != null, close, { draft?.let(apply) }, "填入账单") {
        Caption("输入一句话，或粘贴一条已完成的人民币交易通知。")
        OutlinedTextField(raw, { if (it.length <= 1024) raw = it },
            modifier = Modifier.fillMaxWidth().testTag("quick-entry-text"), minLines = 3, maxLines = 5,
            placeholder = { Text("昨天 买菜 38.50 微信") }, shape = RoundedCornerShape(14.dp))
        if (draft != null) {
            val tx = draft.tx
            Text("${TransactionType.labels[tx.type]}  ¥${Money.format(tx.amountFen)}",
                fontWeight = FontWeight.Bold, fontSize = 19.sp, color = colors.primary)
            val account = Accounts.names[draft.from].orEmpty() +
                (draft.to?.let { " → " + Accounts.names[it] } ?: "")
            Caption(listOfNotNull(tx.merchant.takeIf(String::isNotBlank), tx.category, account,
                draft.date?.toString()).joinToString(" · "))
        } else if (raw.isNotBlank()) {
            Caption("请只保留一笔交易的用途和金额，请勿粘贴密码或验证码。", color = colors.error)
        }
        Caption("本机识别，原文不写入账本。请核对日期、账户和金额，点保存才会入账。")
    }
}
