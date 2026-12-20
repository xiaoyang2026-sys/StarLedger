package com.autoledger.wechat.parser

import com.autoledger.wechat.data.Accounts
import com.autoledger.wechat.data.Money
import com.autoledger.wechat.data.TransactionEntity
import com.autoledger.wechat.data.TransactionSource
import com.autoledger.wechat.data.TransactionType
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/** A visible voucher, independent of the time at which someone opened it. */
data class WeChatSlip(
    val merchant: String, val amountFen: Long, val date: LocalDate?, val time: LocalTime?,
    val account: String?, val packet: Boolean = false, val order: String? = null, val incoming: Boolean = false
) {
    fun asRow(book: Long, fallback: LocalDate, zone: ZoneId, fallbackTime: LocalTime = LocalTime.NOON): TransactionEntity {
        val type = if (incoming) TransactionType.INCOME else TransactionType.EXPENSE
        val category = if (packet) "转账红包"
            else WeChatNotificationParser.inferCategory(TransactionType.EXPENSE, merchant, merchant)
        return TransactionEntity(
            ledgerId = book, amountFen = amountFen, type = type, merchant = merchant, category = category,
            accountId = account ?: Accounts.WECHAT, source = TransactionSource.WECHAT_FILE,
            timestamp = (date ?: fallback).atTime(time ?: fallbackTime).atZone(zone).toInstant().toEpochMilli(),
            externalId = order?.let { "WECHAT_FILE:$type:$it" }, needsReview = category == "其他"
        )
    }
}

/** Parse each WeChat card as its own unit. Never borrow an amount or a merchant from the next card. */
object WeChatReceipts {
    private val clock = Regex("""(?<!\d)([01]?\d|2[0-3]):([0-5]\d)(?::([0-5]\d))?(?!\d)""")
    private val date = Regex("""(?<!\d)(?:(20\d\d)[年./-])?(\d{1,2})[月./-](\d{1,2})日?(?!\d)""")
    private val method = Regex("""使用\s*([^¥\n,;]{1,28}?)\s*(?:支付|付款|扣款)""")
    private val money = Regex("""(?<![\d.:])(?:[¥]\s*|-\s*[¥]?\s*)?((?:\d{1,3}(?:,\d{3})+|\d{1,10})(?:\.\d{1,2})?)(?!\d|[.,]\d|:)""")
    private val paid = Regex("""(?:已支付|支付成功|支付完成|对方已领取|已被领取|已被领完|已全部领取|已发出|发出成功|已发送|等待对方领取|待对方领取|对方已收钱|已存入对方零钱)""")
    private val outbound = Regex("""(?:发给|发出|发送给|发放给|发红包|给.{1,30}?(?:发了|发送|发的)红包|塞进红包|红包支出)""")
    private val invalid = Regex("""(?:已退款|退回|退款|撤销|已关闭|已取消|已过期|未支付|未付款|待支付|待付款|失败|红包抵扣|优惠券|收到的红包|领到红包|收到红包|领取了你的红包|红包封面|支付中|处理中)""")
    private val labels = Regex("""^(?:商户全称|商家全称|商户名称|商家名称|收款商户|收款方|交易对方|商户|商家|付款给)\s*:?\s*""")
    private val order = Regex("""(?:交易单号|交易订单号|微信支付单号)\s*:?\s*([a-zA-Z0-9]{12,64})(?!\w)""")
    private val timeHeader = Regex("""^(?:(?:今天|昨天|前天|星期[一二三四五六日]|周[一二三四五六日]|(?:20\d\d[年./-])?\d{1,2}[月./-]\d{1,2}日?)\s*)?(?:上午|下午|晚上|中午|凌晨|早上)?\s*\d{1,2}:\d\d(?::\d\d)?\s*""")
    private val skipNames = setOf(
        "微信支付", "微信支付凭证", "支付成功", "已支付", "支付完成", "付款成功", "微信", "支付服务", "我的账单", "优惠",
        "交易详情", "账单详情", "查看详情", "点击查看详情", "查看账单详情", "当前状态", "支付方式", "交易时间", "二维码收款",
        "支付时间", "微信收款助手", "完成", "返回", "更多", "服务通知", "昨天", "前天", "今天", "零钱通", "零钱", "银行卡",
        "收款方", "收款商户", "商户全称", "商品", "付款金额", "付款方式", "支付金额", "交易金额", "微信红包", "转账"
    )
    private fun cleanName(raw: String): String? {
        val name = raw.trim(' ', ',', ':', ';', '。', '>', '·', '|', '、')
            .removePrefix("微信支付凭证").trim(' ', ':', ',')
            .replace(timeHeader, "").replace(labels, "").trim(' ', ',', ':', '、', '|')
        if (name.length !in 2..64 || name in skipNames || name in WeChatNotificationParser.genericMerchants) return null
        if (name.none { it.isLetter() } || name.contains('¥') || name.contains("支付方式") || name.startsWith("使用") ||
            name.endsWith("详情") || name.endsWith("金额") || name.contains("账单详情") || name.contains("优惠券") ||
            name.contains("转账成功") || name.contains("扣费") || clock.containsMatchIn(name) || name.matches(Regex("""\d+月\d+日"""))) return null
        return name
    }

    fun explicitMerchant(lines: List<String>): String? {
        for ((i, line) in lines.withIndex()) {
            val label = labels.find(line) ?: continue
            val tail = line.substring(label.range.last + 1).trim()
            val name = cleanName(tail.ifEmpty { lines.getOrNull(i + 1).orEmpty() })
            if (name != null) return name
        }
        return null
    }

    internal fun orderNumber(lines: List<String>) = order.find(lines.joinToString("\n"))?.groupValues?.get(1)

    internal fun readTime(line: String): LocalTime? {
        val match = clock.find(line) ?: return null
        var hour = match.groupValues[1].toInt()
        if (hour < 12 && (line.contains("下午") || line.contains("晚上") || line.contains("中午") && hour < 6)) hour += 12
        if (hour == 12 && line.contains("凌晨")) hour = 0
        return LocalTime.of(hour, match.groupValues[2].toInt(), match.groupValues[3].toIntOrNull() ?: 0)
    }

    internal fun readDate(line: String, today: LocalDate): LocalDate? {
        if ("昨天" in line) return today.minusDays(1)
        if ("前天" in line) return today.minusDays(2)
        if ("今天" in line) return today
        val match = date.find(line) ?: return null
        val (y, m, d) = match.destructured
        return runCatching {
            val value = LocalDate.of(y.toIntOrNull() ?: today.year, m.toInt(), d.toInt())
            if (y.isEmpty() && value > today.plusDays(1)) value.minusYears(1) else value
        }.getOrNull()
    }

    /** One date/time header, merchant, payment method, price, then the details link. */
    fun parse(input: List<String>, today: LocalDate = LocalDate.now(), screenshot: Boolean = false): List<WeChatSlip> {
        val lines = input.take(420).flatMap { value ->
            RedPacketPage.normalize(value.take(512)).replace('−', '-').replace("﹣", "-")
                .replace(Regex("""(?<=\d)\s*:\s*(?=\d{2}(?:\D|$))"""), ":")
                .split('\n', '\r', '\t')
        }.map { it.trim() }.filter { it.isNotBlank() }.take(500)
        if (lines.any { "红包" in it }) IncomingPacket.receipt(lines, today)?.let { return listOf(it) }
        val matches = mutableListOf<WeChatSlip>()
        var start = 0
        for ((i, line) in lines.withIndex()) {
            val anchor = method.find(line) ?: continue
            val title = line.substring(0, anchor.range.first)
            val following = mutableListOf(line.substring(anchor.range.last + 1))
            for (j in i + 1..minOf(i + 6, lines.lastIndex)) {
                if (method.containsMatchIn(lines[j]) || timeHeader.containsMatchIn(lines[j])) break
                following += lines[j]
                if ("账单详情" in lines[j]) break
            }
            val tail = following.joinToString(" ").substringBefore("账单详情").substringBefore("查看详情")
            val prior = lines.subList(maxOf(start, i - 7), i) + title
            val context = prior.filter { it.isNotBlank() }
            start = i + 1
            if (!screenshot && following.none { "账单详情" in it || "查看详情" in it } &&
                lines.none { it == "微信支付凭证" || it == "支付成功" || it == "付款成功" }) continue
            if (invalid.containsMatchIn(tail) || WeChatNotificationParser.otherCurrency(tail)) continue
            val price = money.findAll(tail).filter {
                '¥' in it.value || it.value.contains('.') || tail.substring(it.range.last + 1).trimStart().startsWith("元")
            }.singleOrNull() ?: continue
            val amount = Money.parse(price.groupValues[1])?.takeIf { it > 0 } ?: continue
            val name = explicitMerchant(following) ?: context.asReversed().take(4).mapNotNull(::cleanName).firstOrNull() ?: continue
            val stamp = context.lastOrNull { timeHeader.containsMatchIn(it) }
            val time = stamp?.let(::readTime)
            val day = stamp?.let { readDate(it, today) } ?: context.lastOrNull { it in listOf("昨天", "前天", "今天") }?.let { readDate(it, today) }
            matches += WeChatSlip(name, amount, day, time, Accounts.fromText(anchor.groupValues[1], Accounts.WECHAT))
        }
        if (matches.isNotEmpty()) return matches.distinct()
        val full = lines.joinToString("\n")
        if ("红包" in full && full.length < 4500 && !RedPacketPage.isComposer(lines)) {
            // A bill with an explicit debit and transaction metadata is useful even if no notification arrived.
            packetDetail(lines, today)?.let { return listOf(it) }
        }
        return emptyList()
    }

    private fun packetDetail(lines: List<String>, today: LocalDate): WeChatSlip? {
        val full = lines.joinToString("\n")
        if (invalid.containsMatchIn(full) || WeChatNotificationParser.otherCurrency(full)) return null
        if (lines.none { it.contains("账单详情") || it.contains("交易详情") || it.contains("交易单号") ||
                it.contains("支付时间") || it == "红包详情" }) return null
        val outgoing = outbound.containsMatchIn(full)
        val debit = lines.any { it.matches(Regex("""^-\s*¥?\s*\d[\d,.]*\s*元?$""")) }
        if (!debit && (!outgoing || !paid.containsMatchIn(full))) return null
        if (lines.any { it.startsWith("+") || it.contains("已存入零钱") || it.contains("存入了你的零钱") }) return null
        val amounts = lines.mapNotNull {
            val field = it.removePrefix("红包金额").removePrefix("支付金额").trimStart(':', ' ')
            val match = money.matchEntire(field.removeSuffix("元")) ?: return@mapNotNull null
            if (!field.startsWith('-') && !field.startsWith("¥") && !field.endsWith("元") && !field.contains('.')) return@mapNotNull null
            Money.parse(match.groupValues[1])?.takeIf { amount -> amount > 0 }
        }.distinct()
        val fen = amounts.singleOrNull() ?: return null
        val orderNo = order.find(full)?.groupValues?.get(1)
        val timeAt = lines.indexOfFirst { it.startsWith("支付时间") || it.startsWith("交易时间") || it.startsWith("发出时间") }
        val whenText = if (timeAt >= 0) lines.drop(timeAt).take(3).joinToString(" ")
            else lines.firstOrNull { readDate(it, today) != null && readTime(it) != null }.orEmpty()
        val dateValue = readDate(whenText, today)
        val timeValue = readTime(whenText)
        if (timeValue == null && orderNo == null) return null
        val payIndex = lines.indexOfFirst { it.startsWith("支付方式") || it.startsWith("付款方式") }
        val payment = if (payIndex >= 0) lines.drop(payIndex).take(2).joinToString(" ") else ""
        return WeChatSlip("微信红包", fen, dateValue, timeValue, Accounts.fromText(payment, Accounts.WECHAT), true, orderNo)
    }
}
