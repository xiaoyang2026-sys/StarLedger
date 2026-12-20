package com.autoledger.wechat.parser

import com.autoledger.wechat.data.Money
import com.autoledger.wechat.data.TransactionType
import java.text.Normalizer

data class ParsedWeChatTransaction(
    val amountFen: Long,
    val type: String,
    val merchant: String,
    val category: String,
    val note: String = ""
) {
    val amount: Double get() = amountFen / 100.0
}

object WeChatNotificationParser {
    val EXPENSE_CATEGORIES = listOf(
        "餐饮美食", "交通出行", "购物消费", "生活日用", "娱乐休闲",
        "医疗健康", "转账红包", "水电通讯", "住房物业", "学习教育", "旅行度假",
        "服饰美容", "家庭育儿", "宠物", "人情往来", "保险税费", "利息手续费", "经营成本", "投资亏损", "其他"
    )
    val INCOME_CATEGORIES = listOf("微信收款", "转账红包", "退款返现", "工资奖金", "经营收入", "兼职副业", "理财收益", "租金", "礼金", "其他")
    val genericMerchants = setOf(
        "支付宝", "支付宝收款", "支付通知", "微信支付", "微信收款", "微信退款", "手动支出", "手动收入", "退款冲抵", "报销到账",
        "订单金额", "未填写商户", "未填写来源", "未填写对象", "其他"
    )

    private val sender = Regex("""^(?:\[\d+条\]\s*)?(微信支付(?:凭证|商家助手)?|微信收款助手|微信账单|微信红包|零钱通)(?:$|[\s:（(【])""")
    private val unsuccessful = Regex(
        """失败|未成功|交易关闭|已取消|已撤销|已过期|未支付|未付款|待支付|待付款|待确认|待收款|待入账|待领取|尚未|未到账|即将|预计|将于|将自动|申请退款|退款申请|退款中|退款处理中|退款已发起|请(?:及时|尽快|确认)?(?:支付|付款|收款|转账)|请查收红包|扣费提醒|扣款提醒|预约扣款|待对方确认|未领取|待入零钱|未收款|收款码已失效|请领取|预计到账|申请已提交|验证码|动态码|处理中|付款码|待还款|应还款|借款额度"""
    )
    private val refund = Regex("""退款(?:成功|到账|已到账|入账|至|金额)|已(?:成功)?退[款回]|退回(?:到账|成功)|返现(?:到账|成功)|已返现|退款\s*[:¥\d].*到账""")
    private val income = Regex("""收款(?:到账|成功|金额|通知)|已收款|收到(?:一笔)?(?:微信)?(?:转账|付款|红包)|向你转账|转账已收款|收入到账|已到账|到账金额|^到账""")
    private val expense = Regex("""已支付|已付款|支付成功|付款成功|支付完成|交易成功|支付凭证|扣费成功|扣款成功|已扣[款费]|消费成功|[实已]付|免密支付|自动扣费|零钱支付|使用.{1,24}?支付|付款金额|支付金额|付款给|转账成功|向.{1,60}?(?:支付|付款|转账)|在.{1,60}?消费|(?:支付|付款|消费|支出|扣款)\s*[:¥\d]""")
    private val settledMovement = Regex(
        """(?:信用卡还款|还信用卡|零钱提现|零钱充值|提现|取现|偿还本金|借款到账|零钱通(?:转入|转出)|转入零钱通|转出零钱通)(?:已)?(?:成功|到账|完成|金额)|(?:已成功|已)(?:提现|取现|还信用卡|转入零钱通|转出零钱通)"""
    )
    private val foreign = Regex("""(?i)(?:美元|美金|欧元|英镑|日元|日圆|港元|港币|台币|澳元|新加坡元|加元|韩元|泰铢|卢布|澳门元|USD|HKD|EUR|GBP|JPY|AUD|TWD|KRW|SGD|CAD|[€£$])\s*[:¥]?\s*\d|\d\s*(?:美元|美金|欧元|英镑|日元|日圆|港元|港币|台币|澳元|新加坡元|加元|韩元|泰铢|卢布|澳门元|USD|HKD|EUR|GBP|JPY|AUD|TWD|KRW|SGD|CAD|[€£$])""")
    private val number = Regex("""(?<![0-9.,])(?:\d{1,3}(?:,\d{3})+|\d+)(?:\.\d{1,2})?(?!\d|[.,]\d)""")
    private val label = Regex("""(?:实付(?:金额)?|实际支付|支付(?:金额)?|付款(?:金额)?|扣款|扣费|收款|到账|转账|还款|提现|充值|取现|转入|转出|红包|退款|退回|返现|消费|支出|收入|金额)(?:成功|到账)?\s*:?\s*(?:人民币)?\s*$""")
    private val secondary = Regex("""(?:余额|积分|立减|优惠(?:券|金额)?|节省|减免|抵扣|红包抵扣|手续费|服务费|原价|已省|满|减|可用|奖励|累计|合计|总计|当日收款|今日收款|账户余额|还剩)\s*[:为]?\s*$""")
    private val actual = Regex("""(?:实际支付|实付(?:金额)?|实际付款|实际到账|实收(?:金额)?|本次支付)\s*:?\s*$""")
    private val merchantPatterns = listOf(
        Regex("""向\s*(.{1,48}?)\s*(?:付款|支付|转账)"""),
        Regex("""(?:收款方|收款商户|交易对方|商户(?:名称|全称|名)?|商家(?:名称|全称|名)?|付款给|转账给|付款方)\s*:?\s*([^,。\n:;¥]{1,48}?)(?=\s+(?:支付|付款|交易|商品|金额|订单|时间|使用|扣款|实付|已扣|账单详情)|[,。\n:;¥]|$)"""),
        Regex("""在\s*(.{1,48}?)\s*(?:消费|支付|付款)"""),
        Regex("""(?:已扣费|已支付|已付款|扣款成功)\s*:?\s*¥?\s*[\d.,]+\s*元?\s*(?:,|、|;|[-—]|\()\s*(?:收款方:|商户:)?([^,;。\n¥()]{2,45}?)(?=\s+(?:支付|使用|交易)|[,;。\n¥()]|$)"""),
        Regex("""([^,。\n:;¥]{1,36}?)\s*(?:自动扣费|免密支付|扣款成功|向你转账)""")
    )

    fun parse(title: String?, content: String?): ParsedWeChatTransaction? {
        val heading = normalize(title).take(160)
        val body = normalize(content)
        // Some phones use the app as title and put the actual sender at the start of the body.
        val prefix = sender.find(heading) ?: if (heading in listOf("", "微信", "WeChat")) sender.find(body) else null
        val account = prefix?.groupValues?.get(1) ?: return null
        val text = (heading.removePrefix(account) + " " + body.removePrefix(account)).trim(' ', ':')
            .replace(Regex("""^\[\d+条]\s*(?:微信支付|微信红包|微信收款助手)?\s*:?"""), "").trim()
        if (text.isBlank() || unsuccessful.containsMatchIn(text)) return null
        val packet = account == "微信红包" || ("红包" in text &&
            !Regex("""红包抵扣|优惠红包|红包优惠|红包立减|红包抵现|红包封面|领红包|红包雨""").containsMatchIn(text))
        val packetSent = packet && Regex("""(?:红包(?:发送成功|已发出|已发送|发出成功|发放成功|支付成功)|(?:已发送|已发出|成功发送|成功发出)(?:一[个笔])?(?:微信)?红包|发红包成功|已扣费.{0,45}微信红包|微信红包.{0,15}已扣费)""").containsMatchIn(text)
        if (packet && IncomingPacket.isInvitation(text)) return null
        if (packet && !packetSent && IncomingPacket.isOutgoing(text) && !refund.containsMatchIn(text)) return null
        if (packet && Regex("""领取了你的红包|领取了你发|你发出的红包|已被领完|已被领取|已领取你的红包|红包已领完""").containsMatchIn(text) &&
            !refund.containsMatchIn(text)) return null
        val type = when {
            refund.containsMatchIn(text) -> TransactionType.REFUND
            packetSent -> TransactionType.EXPENSE
            packet && IncomingPacket.isDeposit(text) -> TransactionType.INCOME
            settledMovement.containsMatchIn(text) -> TransactionType.TRANSFER
            account == "微信红包" && "已领取" in text && !Regex("""已领取\s*\d+\s*[/个]""").containsMatchIn(text) -> TransactionType.INCOME
            account == "微信红包" && ("发出成功" in text || "已发出" in text) -> TransactionType.EXPENSE
            account == "零钱通" && ("收益到账" in text || "昨日收益" in text) -> TransactionType.INCOME
            income.containsMatchIn(text) && !text.contains("已支付") && !text.contains("付款成功") -> TransactionType.INCOME
            account.contains("收款助手") && text.contains("收款") -> TransactionType.INCOME
            expense.containsMatchIn(text) || account == "微信支付凭证" -> TransactionType.EXPENSE
            else -> return null
        }
        val claimed = if (packet && type == TransactionType.INCOME)
            IncomingPacket.receipt(listOf("微信红包", text), packetWindow = true)?.amountFen else null
        val fen = claimed ?: selectAmount(text, type) ?: return null
        if (type == TransactionType.TRANSFER) {
            val category = PaymentParser.movement(text)
            return ParsedWeChatTransaction(fen, type, category, category)
        }
        if (packet && type != TransactionType.REFUND) {
            return ParsedWeChatTransaction(fen, type, "微信红包", "转账红包")
        }
        val merchant = WeChatReceipts.parse(body.lines()).singleOrNull()?.takeIf { it.amountFen == fen }?.merchant
            ?: merchantPatterns.asSequence()
            .mapNotNull { it.find(text)?.groupValues?.get(1)?.trim() }
            .firstOrNull { it.isNotEmpty() && it !in genericMerchants && it !in listOf("零钱", "零钱通", "银行卡", "商家") &&
                !it.startsWith("使用") && !it.startsWith("支付方式") && !it.startsWith("余额") && !it.startsWith("优惠") }
            ?: when (type) {
                TransactionType.REFUND -> "微信退款"
                TransactionType.INCOME -> "微信收款"
                else -> "微信支付"
            }
        return ParsedWeChatTransaction(fen, type, merchant, inferCategory(type, merchant, text))
    }

    private fun normalize(input: String?): String =
        Normalizer.normalize(input.orEmpty().take(2048), Normalizer.Form.NFKC)
            .replace('，', '、').trim()

    internal fun otherCurrency(text: String) = foreign.containsMatchIn(text)

    internal fun selectAmount(text: String, type: String): Long? {
        if (otherCurrency(text)) return null
        var bestScore = -1
        var best: Long? = null
        for (match in number.findAll(text)) {
            val before = text.substring(maxOf(0, match.range.first - 36), match.range.first).trimEnd()
            val after = text.substring(match.range.last + 1).trimStart()
            val currency = before.endsWith('¥') || after.startsWith('元') || before.endsWith("人民币")
            val context = before.removeSuffix("¥").trimEnd()
            if (!currency && !label.containsMatchIn(context)) continue
            if (secondary.containsMatchIn(context) || after.startsWith("折") || after.startsWith("笔")) continue
            if (!currency && after.firstOrNull() in listOf('日', '月', '年', '分', ':', '-', '/')) continue
            val score = when {
                type == TransactionType.REFUND && Regex("""(?:退款|退回|返现)(?:到账|成功|金额|已到账)?\s*:?\s*$""").containsMatchIn(context) -> 6
                actual.containsMatchIn(context) -> 5
                context.endsWith("订单金额") || context.endsWith("原订单金额") -> 1
                label.containsMatchIn(context) -> 4
                else -> 2
            }
            val value = Money.parse(match.value) ?: return null
            if (score > bestScore) {
                bestScore = score
                best = value
            } else if (score == bestScore && value != best) {
                // No reliable way to distinguish two different primary amounts.
                best = null
            }
        }
        return best?.takeIf { it > 0 }
    }

    fun inferCategory(type: String, merchant: String, text: String, isRefund: Boolean = false): String {
        if (type == TransactionType.INCOME) {
            return when {
                isRefund || text.contains("退款") -> "退款返现"
                text.contains("工资") || text.contains("薪资") || text.contains("奖金") -> "工资奖金"
                text.contains("利息") || text.contains("分红") || text.contains("收益") -> "理财收益"
                text.contains("兼职") || text.contains("稿费") -> "兼职副业"
                text.contains("租金") -> "租金"
                text.contains("转账") || text.contains("红包") -> "转账红包"
                else -> "微信收款"
            }
        }

        val target = "$merchant $text".lowercase()
        return when {
            listOf("宠物", "猫粮", "狗粮", "兽医").any { target.contains(it) } -> "宠物"
            listOf("奶粉", "纸尿裤", "幼儿园", "母婴").any { target.contains(it) } -> "家庭育儿"
            listOf("酒店", "民宿", "景区", "机票", "住宿").any { target.contains(it) } -> "旅行度假"
            listOf("手续费", "利息支出", "服务费").any { merchant.contains(it) } -> "利息手续费"
            listOf("医保缴费", "保险费", "个税").any { target.contains(it) } -> "保险税费"
            listOf("理发", "美甲", "美发", "美容", "服饰", "服装", "化妆").any { target.contains(it) } -> "服饰美容"
            listOf("瑞幸", "星巴克", "美团", "饿了么", "肯德基", "麦当劳", "奶茶", "霸王茶姬", "喜茶", "蜜雪", "咖啡", "餐", "饭", "面馆", "拉面", "米粉", "午饭", "午餐", "早饭", "早餐", "晚饭", "晚餐", "夜宵", "烧烤", "火锅", "外卖", "食堂", "便利店", "罗森", "全家", "7-11", "水果", "买菜", "蔬菜", "菜场", "菜市场", "夜市", "饭店").any { target.contains(it) } -> "餐饮美食"
            listOf("滴滴", "打车", "地铁", "公交", "乘车码", "铁路", "12306", "高德", "曹操", "享道", "加油", "中石化", "中石油", "高速", "停车", "单车", "哈啰", "青桔").any { target.contains(it) } -> "交通出行"
            listOf("淘宝", "天猫", "京东", "拼多多", "抖音", "小红书", "得物", "唯品会", "优衣库", "超市", "盒马", "山姆", "沃尔玛", "永辉", "胖东来", "屈臣氏", "小米", "apple").any { target.contains(it) } -> "购物消费"
            listOf("电费", "水费", "燃气", "话费", "流量", "中国移动", "中国联通", "中国电信", "宽带").any { target.contains(it) } -> "水电通讯"
            listOf("物业", "房租", "租房", "房贷", "公寓").any { target.contains(it) } -> "住房物业"
            listOf("课程", "学费", "教材", "书店", "培训", "辅导").any { target.contains(it) } -> "学习教育"
            listOf("医院", "药房", "药店", "诊所", "体检", "牙科", "医保", "叮当快药").any { target.contains(it) } -> "医疗健康"
            listOf("电影", "猫眼", "淘票票", "网易云", "qq音乐", "腾讯视频", "爱奇艺", "b站", "哔哩哔哩", "steam", "游戏", "天游", "王者", "点券", "和平精英", "米哈游", "网易", "ktv", "健身").any { target.contains(it) } -> "娱乐休闲"
            listOf("转账", "红包", "群收款").any { target.contains(it) } -> "转账红包"
            listOf("洗衣", "理发", "快递", "顺丰", "菜鸟", "丰巢", "家政", "日用").any { target.contains(it) } -> "生活日用"
            else -> "其他"
        }
    }
}
