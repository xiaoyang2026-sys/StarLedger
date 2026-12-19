package com.autoledger.wechat.parser

import com.autoledger.wechat.data.Accounts
import com.autoledger.wechat.data.TransactionType
import java.text.Normalizer

/** Only used for payment sources explicitly enabled by the owner. */
object PaymentParser {
    const val ALIPAY = "com.eg.android.AlipayGphone"
    private val ignore = Regex(
        """交易关闭|失败|取消|未成功|未支付|尚未|待入账|待支付|待付款|待还款|待收款|待领取|将于|即将|预约|提醒还款|账单日|还款日|本期应还|最低还款|预计|申请|处理中|优惠券|验证码|动态码|请勿|请支付|请付款|请确认|可领取|授信额度|逾期|已冻结"""
    )
    private val refund = Regex("""退款成功|退款到账|已退款|已退回|退货入账|退款已到账|退回成功""")
    private val transfer = Regex("""微信.*提现|账户互转|转入余额宝|余额宝转出|信用卡还款成功|还款成功|提现成功|充值成功|转账成功|转出成功|取现成功""")
    private val expense = Regex("""付款成功|支付成功|消费成功|已(?:成功)?(?:支付|付款|扣款)|成功(?:付款|支付|扣款)|扣费成功|扣款成功|快捷支付|(?:消费|支出|扣款|付款|转出)(?:人民币|金额|[:¥\s\d])""")
    private val income = Regex("""收到.*?(?:转账|货款|红包)|收款成功|已收款|成功收款|收款到账|工资入账|工资到账|已到账|入账(?:人民币|金额|[:¥\s\d])|收入(?:人民币|金额|[:¥\s\d])|转入(?:人民币|金额|[:¥\s\d])|到账[:¥\s\d]""")
    private val merchant = listOf(
        Regex("""(?:你|您)?向\s*([^,:。;\n¥]{1,45}?)\s*(?:成功付款|成功支付|付款|支付|转账)"""),
        Regex("""(?:收款方|商户(?:名称)?|交易对方|付款给|转账给|对方账户)\s*:?\s*([^,;。\n¥]{1,45})"""),
        Regex("""(?:你|您)在([^,:。;\n¥]{1,45}?)(?:消费|支付|付款)""")
    )

    fun parse(title: String?, body: String?, alipay: Boolean): ParsedWeChatTransaction? {
        val text = Normalizer.normalize("${title.orEmpty()} ${body.orEmpty()}".take(2048), Normalizer.Form.NFKC)
        if (ignore.containsMatchIn(text)) return null
        val type = when {
            refund.containsMatchIn(text) -> TransactionType.REFUND
            transfer.containsMatchIn(text) -> TransactionType.TRANSFER
            expense.containsMatchIn(text) -> TransactionType.EXPENSE
            income.containsMatchIn(text) -> TransactionType.INCOME
            else -> return null
        }
        val amount = WeChatNotificationParser.selectAmount(text, type) ?: return null
        val fallback = when {
            !alipay -> "支付通知"
            type == TransactionType.INCOME -> "支付宝收款"
            else -> "支付宝"
        }
        val name = merchant.firstNotNullOfOrNull { it.find(text)?.groupValues?.get(1)?.trim() }
            ?.takeUnless(String::isBlank) ?: fallback
        val category = when {
            type == TransactionType.TRANSFER -> movement(text)
            type == TransactionType.INCOME && text.contains("工资") -> "工资奖金"
            type == TransactionType.INCOME -> "其他"
            else -> WeChatNotificationParser.inferCategory(type, name, text)
        }
        return ParsedWeChatTransaction(amount, type, name, category)
    }

    fun movement(text: String): String = when {
        "还款" in text || "还信用卡" in text -> "信用卡还款"
        "提现" in text -> "提现"
        "充值" in text -> "充值"
        "取现" in text -> "取现"
        "赎回" in text || "余额宝转出" in text -> "投资赎回"
        "买入" in text || "转入余额宝" in text -> "投资买入"
        else -> "账户互转"
    }

    fun endpoints(category: String, wallet: String): Pair<String, String> = when (category) {
        "充值" -> Accounts.BANK to wallet
        "提现" -> wallet to Accounts.BANK
        else -> Accounts.movements.getValue(category)
    }
}
