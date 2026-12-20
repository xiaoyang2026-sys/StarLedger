package com.autoledger.wechat.parser

import com.autoledger.wechat.data.Accounts
import com.autoledger.wechat.data.Money
import com.autoledger.wechat.data.TransactionType
import java.text.Normalizer
import java.time.LocalDate

data class QuickDraft(
    val tx: ParsedWeChatTransaction,
    val from: String,
    val to: String? = null,
    val date: LocalDate? = null
)

/** Only parses text deliberately entered in the editor. It never reads the clipboard or saves the original text. */
object QuickEntryParser {
    private val unsafe = Regex(
        """验证码|校验码|动态码|动态口令|密码|安全码|(?i:\bOTP\b)|失败|未付款|未成功|未支付|取消|撤销|已关闭|已过期|待支付|待确认|待收款|待付款|待还款|待领取|待入账|未到账|处理中|退款中|申请|提醒还款|最低还款|本期应还|优惠券|即将|预计|请支付|请付款|授信|剩余额度"""
    )
    private val datePattern = Regex("""(?<!\d)(\d{4})[-/年](\d{1,2})[-/月](\d{1,2})日?(?!\d)""")
    private val amount = Regex("""(?<![\d.,])([+\-])?\s*[¥]?\s*((?:\d{1,3}(?:,\d{3})+|\d+)(?:\.\d{1,2})?)(?!\d|\.\d)\s*(?:元)?""")
    private val income = Regex("""收入|入账|工资|发薪|薪水|奖金|兼职|稿费|分红|收款|收到|理财收益|利息收入|租金收入""")
    private val method = Regex("""零钱通|微信零钱|微信支付|支付宝|微信|信用卡|储蓄卡|借记卡|银行卡|现金|花呗""")
    private val labels = Regex("""^(?:收入|支出|消费|报销|退款|收到|支付|收款|转账给)\s*[:：]?\s*""")
    private val movement = Accounts.movements.keys.sortedByDescending { it.length }

    fun parse(input: String, today: LocalDate = LocalDate.now()): QuickDraft? {
        if (input.isBlank() || input.length > 1024) return null
        val text = Normalizer.normalize(input.trim(), Normalizer.Form.NFKC).replace('−', '-')
        if (unsafe.containsMatchIn(text) || WeChatNotificationParser.otherCurrency(text)) return null
        val stamp = datePattern.find(text)
        val date = when {
            stamp != null -> runCatching {
                val (year, month, day) = stamp.destructured
                LocalDate.of(year.toInt(), month.toInt(), day.toInt()).takeIf { it.year in 1970..9998 }
            }.getOrNull() ?: return null
            "前天" in text -> today.minusDays(2)
            "昨天" in text || "昨日" in text -> today.minusDays(1)
            "今天" in text || "今日" in text -> today
            else -> null
        }
        val clean = datePattern.replace(text, " ").replace(Regex("""前天|昨天|昨日|今天|今日"""), " ").trim()
        val wallet = when {
            "支付宝" in clean -> Accounts.ALIPAY
            "零钱通" in clean -> Accounts.LINGQIANTONG
            "微信" in clean || "红包" in clean -> Accounts.WECHAT
            else -> Accounts.CASH
        }
        val account = Accounts.fromText(clean, wallet)
        val structured = when {
            clean.startsWith("微信支付") || clean.startsWith("微信收款助手") ->
                WeChatNotificationParser.parse("微信", clean)
            Regex("""支付成功|付款成功|已付|已支付|已收款|收款成功|人民币|消费成功|到账|扣款|已扣|扣费|借记卡|动账|尾号|已退款|还款成功|商户名""").containsMatchIn(clean) ->
                PaymentParser.parse(null, clean, wallet == Accounts.ALIPAY)
            else -> null
        }
        if (structured != null) {
            val endpoints = if (structured.type == TransactionType.TRANSFER) {
                PaymentParser.endpoints(structured.category, if (wallet == Accounts.CASH) Accounts.BANK else wallet)
            } else null
            return QuickDraft(structured, endpoints?.first ?: account, endpoints?.second, date)
        }
        // A quick note is one short, unambiguous transaction. Never guess from a list of balances or card numbers.
        if (clean.length > 100 || '\n' in clean || Regex("""余额|可用额度|尾号|卡号|订单号|流水号|\d+折|满减|立减|优惠|手续费另""").containsMatchIn(clean)) return null
        val number = amount.findAll(clean).singleOrNull() ?: return null
        val fen = Money.parse(number.groupValues[2])?.takeIf { it > 0L } ?: return null
        val details = clean.removeRange(number.range).trim()
        if (details.isEmpty() || details.any { it.isDigit() } || !details.any { it.isLetter() }) return null
        val action = movement.firstOrNull { details.startsWith(it) }
        val direction = when {
            action != null -> TransactionType.TRANSFER
            "报销" in details -> TransactionType.REIMBURSE
            "退款" in details -> TransactionType.REFUND
            number.groupValues[1] == "-" -> TransactionType.EXPENSE
            number.groupValues[1] == "+" || income.containsMatchIn(details) -> TransactionType.INCOME
            else -> TransactionType.EXPENSE
        }
        if (action != null) {
            val ends = if (wallet != Accounts.CASH) PaymentParser.endpoints(action, wallet)
                else Accounts.movements.getValue(action)
            val name = details.removePrefix(action).trim().ifBlank { action }
            return QuickDraft(ParsedWeChatTransaction(fen, direction, name, action), ends.first, ends.second, date)
        }
        val name = labels.replace(method.replace(details, " ").trim(), "").trim(' ', ',', ':', '。')
        val category = WeChatNotificationParser.inferCategory(direction, name, details).let {
            if (it == "微信收款" && wallet != Accounts.WECHAT) "其他" else it
        }
        return QuickDraft(ParsedWeChatTransaction(fen, direction, name, category), account, date = date)
    }
}
