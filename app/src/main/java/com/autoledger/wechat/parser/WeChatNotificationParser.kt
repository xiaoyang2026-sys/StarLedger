package com.autoledger.wechat.parser

import com.autoledger.wechat.data.TransactionType
import kotlin.math.roundToLong

data class ParsedWeChatTransaction(
    val amount: Double,
    val type: String,
    val merchant: String,
    val category: String,
    val note: String
)

object WeChatNotificationParser {

    val EXPENSE_CATEGORIES = listOf(
        "餐饮美食", "交通出行", "购物消费", "生活日用",
        "娱乐休闲", "医疗健康", "转账红包", "水电通讯", "其他"
    )

    val INCOME_CATEGORIES = listOf(
        "微信收款", "转账红包", "退款返现", "工资奖金", "其他"
    )

    private val PAY_SENDER_KEYWORDS = listOf(
        "微信支付", "微信收款助手", "微信支付凭证", "微信账单", "零钱通"
    )

    private val EXPENSE_KEYWORDS = listOf(
        "已支付", "支付成功", "付款成功", "向", "付款", "扣费成功",
        "扣款", "消费", "支出", "免密支付", "自动扣费", "零钱支付", "支付凭证"
    )

    private val INCOME_KEYWORDS = listOf(
        "收款到账", "已收款", "收款成功", "收到转账", "向你转账",
        "退款到账", "已退款", "红包", "到账", "收入", "收款"
    )

    private val REFUND_KEYWORDS = listOf("退款", "退回", "返现")

    // Matches ¥12.34, ￥12.34, 12.34元, 1,234.50元, 金额12.34
    private val AMOUNT_REGEX = Regex(
        """(?:[¥￥]\s*|金额[:：\s]*|付款[:：\s]*|支付[:：\s]*|扣费[:：\s]*|收款[:：\s]*|到账[:：\s]*|转账[:：\s]*|退款[:：\s]*)(\d{1,3}(?:,\d{3})*(?:\.\d{1,2})?|\d+(?:\.\d{1,2})?)(?:\s*元)?|(\d{1,3}(?:,\d{3})*(?:\.\d{1,2})?|\d+(?:\.\d{1,2})?)\s*元"""
    )

    private val MERCHANT_PATTERNS = listOf(
        Regex("""向\s*([^\s，。,:：；;（）()¥￥]{2,24}?)\s*(?:付款|支付|转账)"""),
        Regex("""(?:收款方|商户|商家|付款给)[:：\s]*([^\s，。,:：；;（）()¥￥]{2,24})"""),
        Regex("""在\s*([^\s，。,:：；;（）()¥￥]{2,24}?)\s*(?:消费|支付|付款)"""),
        Regex("""([^\s，。,:：；;（）()¥￥]{2,20}?)\s*(?:自动扣费|免密支付|扣款成功)""")
    )

    fun parse(title: String?, content: String?): ParsedWeChatTransaction? {
        val safeTitle = title?.trim().orEmpty()
        val safeContent = content?.trim().orEmpty()
        if (safeTitle.isEmpty() && safeContent.isEmpty()) return null

        val combined = "$safeTitle $safeContent"

        val isFromPaySender = PAY_SENDER_KEYWORDS.any { safeTitle.contains(it) || safeContent.contains(it) }
        val hasExpenseSignal = EXPENSE_KEYWORDS.any { combined.contains(it) }
        val hasIncomeSignal = INCOME_KEYWORDS.any { combined.contains(it) }

        // Avoid recording ordinary WeChat chat messages that just happen to mention a number
        if (!isFromPaySender && !hasExpenseSignal && !hasIncomeSignal) return null
        if (!isFromPaySender && !(safeContent.contains("微信支付") || safeContent.contains("收款") || safeContent.contains("已支付") || safeContent.contains("扣费") || safeContent.contains("退款"))) {
            return null
        }

        val amount = extractAmount(combined) ?: return null
        if (amount <= 0.0) return null

        val isRefund = REFUND_KEYWORDS.any { combined.contains(it) }
        val type = when {
            isRefund -> TransactionType.REFUND
            hasIncomeSignal && !combined.contains("已支付") && !combined.contains("付款成功") && !combined.contains("扣费") -> TransactionType.INCOME
            else -> TransactionType.EXPENSE
        }

        val merchant = extractMerchant(safeContent)
            ?: when (type) {
                TransactionType.REFUND -> "微信退款"
                TransactionType.INCOME -> "微信收款"
                else -> "微信支付"
            }

        val category = inferCategory(type, merchant, combined, isRefund)
        val note = if (merchant == "微信支付" || merchant == "微信收款") {
            safeContent.take(40)
        } else {
            ""
        }

        return ParsedWeChatTransaction(
            amount = (amount * 100.0).roundToLong() / 100.0,
            type = type,
            merchant = merchant,
            category = category,
            note = note
        )
    }

    private fun extractAmount(text: String): Double? {
        val match = AMOUNT_REGEX.find(text) ?: return null
        val rawNumber = (match.groupValues[1].ifEmpty { match.groupValues[2] })
            .replace(",", "")
        return rawNumber.toDoubleOrNull()
    }

    private fun extractMerchant(content: String): String? {
        for (pattern in MERCHANT_PATTERNS) {
            val match = pattern.find(content)
            if (match != null) {
                val candidate = match.groupValues[1].trim()
                if (candidate.isNotEmpty() && candidate !in listOf("微信支付", "零钱", "银行卡", "商家")) {
                    return candidate
                }
            }
        }
        return null
    }

    fun inferCategory(type: String, merchant: String, text: String, isRefund: Boolean = false): String {
        if (type == TransactionType.INCOME) {
            return when {
                isRefund || text.contains("退款") -> "退款返现"
                text.contains("工资") || text.contains("薪资") || text.contains("奖金") -> "工资奖金"
                text.contains("转账") || text.contains("红包") -> "转账红包"
                else -> "微信收款"
            }
        }

        val target = "$merchant $text".lowercase()
        return when {
            listOf("瑞幸", "星巴克", "美团", "饿了么", "肯德基", "麦当劳", "奶茶", "霸王茶姬", "喜茶", "蜜雪", "咖啡", "餐", "饭", "面", "粉", "烧烤", "火锅", "外卖", "食堂", "便利店", "罗森", "全家", "7-11", "水果").any { target.contains(it) } -> "餐饮美食"
            listOf("滴滴", "打车", "地铁", "公交", "乘车码", "铁路", "12306", "高德", "曹操", "享道", "加油", "中石化", "中石油", "高速", "停车", "单车", "哈啰", "青桔").any { target.contains(it) } -> "交通出行"
            listOf("淘宝", "天猫", "京东", "拼多多", "抖音", "小红书", "得物", "唯品会", "优衣库", "超市", "盒马", "山姆", "沃尔玛", "永辉", "胖东来", "屈臣氏", "小米", "apple").any { target.contains(it) } -> "购物消费"
            listOf("电费", "水费", "燃气", "话费", "流量", "中国移动", "中国联通", "中国电信", "宽带", "物业", "房租").any { target.contains(it) } -> "水电通讯"
            listOf("医院", "药房", "药店", "诊所", "体检", "牙科", "医保", "叮当快药").any { target.contains(it) } -> "医疗健康"
            listOf("电影", "猫眼", "淘票票", "网易云", "qq音乐", "腾讯视频", "爱奇艺", "b站", "哔哩哔哩", "steam", "游戏", "天游", "王者", "点券", "和平精英", "米哈游", "网易", "ktv", "健身").any { target.contains(it) } -> "娱乐休闲"
            listOf("转账", "红包", "群收款").any { target.contains(it) } -> "转账红包"
            listOf("洗衣", "理发", "快递", "顺丰", "菜鸟", "丰巢", "家政", "日用").any { target.contains(it) } -> "生活日用"
            else -> "其他"
        }
    }
}
