package com.autoledger.wechat.parser

import com.autoledger.wechat.data.Accounts
import com.autoledger.wechat.data.Money
import java.time.LocalDate

/** The sender's greeting, group totals and other recipients' money are never ledger data. */
object IncomingPacket {
    private val invitation = Regex("""(?:^|[:：]\s*|^\[\d+条]\s*)(?:\[微信红包]|\[红包]|【微信红包】)|给你发(?:来|了)(?:一个|的)?(?:微信)?红包|收到(?:一个|一份)(?:微信)?红包[,，。!！ ]*(?:请|快|点|$)""")
    private val deposit = Regex("""(?:红包(?:金额)?)?(?:已|成功)?(?:存入|转入|放入)(?:了)?(?:你的|您的)?(?:微信)?零钱(?:通)?|红包(?:已到账|到账成功|已入账)|已收下红包|(?:你|您)(?:已|成功)?领取了.{0,42}?的红包|(?:成功领取|已领取)(?:一个)?(?:微信)?红包|领取红包成功|红包领取成功""")
    private val outbound = Regex("""微信红包[-－]发给|(?:你|您|我)(?:发出|发送|发给|发)的?红包|领取了(?:你|您|我)的红包|对方已领取|存入对方|已被对方|(?:发给|转给).{1,32}的红包|红包已发出|红包已发送|发红包成功|红包支出""")
    private val rejected = Regex("""退回|退还|退款|已失效|未支付|未领取|待领取|未到账|未成功|领取失败|支付失败|已取消|已过期|超过24小时|手慢了|未抢到|没抢到|可领取红包|红包封面|红包抵扣|立减|优惠券|验证码""")
    private val aggregate = Regex("""已领取\s*\d|已领\s*\d|共\s*\d|个红包|领取详情|领取记录|手气最佳|已抢完|已被领完|领取情况|红包总额|红包个数|领取人数|我的红包记录""")
    private val value = Regex("""^(?:[+]?\s*¥?\s*)((?:\d{1,3}(?:,\d{3})+|\d{1,8})(?:\.\d{1,2})?)\s*(?:元|人民币)?$""")
    private val explicitCredit = Regex("""^(?:微信红包[-－]?(?:来自|收到)|收到(?:的)?(?:微信)?红包|红包收入|来自.{1,32}的红包|收取红包)""")
    private val looseAmount = Regex("""(?:^|[\s:，,])([+¥]?\s*\d{1,8}(?:\.\d{1,2})?\s*元?)(?=\s*(?:[,，。]|已存入|存入|$))""")

    fun isInvitation(text: String) = "红包" in text && !outbound.containsMatchIn(text) &&
        !rejected.containsMatchIn(text) && !deposit.containsMatchIn(text) && (text.trim() == "微信红包" || invitation.containsMatchIn(text.take(280)))
    fun isDeposit(text: String) = deposit.containsMatchIn(text)
    fun isOutgoing(text: String) = outbound.containsMatchIn(text)
    fun isExpired(text: String) = rejected.containsMatchIn(text)
    fun isOpen(value: String) = value.trim(' ', ',', '，').removeSuffix("按钮").trim(' ', ',', '，') in
        setOf("开", "拆", "拆开", "开红包", "拆红包", "打开红包", "拆开红包", "领取红包")
    fun isPrompt(lines: List<String>): Boolean = lines.any(::isOpen) &&
        lines.any { it.contains("红包") || it.contains("恭喜发财") || it == "大吉大利" }

    private fun personalAmount(raw: String): Long? {
        val field = raw.trim(' ', ',', '，', '。', ':', '·', '>', '、', '\n')
        val match = value.matchEntire(field) ?: return null
        if (field.none { it in "¥+元." }) return null
        return Money.parse(match.groupValues[1])?.takeIf { it > 0 }
    }

    /** Explicit proof of the user's share is required even when the rest of the group finished claiming. */
    fun receipt(
        raw: List<String>, today: LocalDate = LocalDate.now(), packetWindow: Boolean = false
    ): WeChatSlip? {
        val lines = raw.asSequence().take(300).flatMap { it.lineSequence() }
            .map { RedPacketPage.normalize(it.take(450)).replace('−', '-') }
            .filter { it.isNotBlank() }.take(360).toList()
        if (lines.isEmpty() || (!packetWindow && lines.none { "红包" in it })) return null
        val anchor = lines.indexOfFirst { isDeposit(it) && !isOutgoing(it) }
        val detail = lines.any { it == "账单详情" || it == "交易详情" || it == "红包详情" ||
            it.startsWith("交易单号") || it.startsWith("收款时间") || it.startsWith("到账时间") }
        val signedBill = detail && lines.any { explicitCredit.containsMatchIn(it) } && lines.any { it.startsWith("+") }
        if (anchor < 0 && !signedBill) return null
        val top = lines.take(if (anchor >= 0) anchor + 1 else lines.size).joinToString("\n")
        if (isOutgoing(top) || isExpired(top) || WeChatNotificationParser.otherCurrency(top) ||
            lines.any { it.startsWith("-") && it.drop(1).trimStart().firstOrNull()?.isDigit() == true }) return null
        if (detail && lines.any { isExpired(it) && !aggregate.containsMatchIn(it) }) return null
        val candidates = linkedSetOf<Long>()
        if (signedBill) {
            lines.filter { it.startsWith("+") }.mapNotNullTo(candidates, ::personalAmount)
        }
        if (anchor >= 0) {
            val found = deposit.find(lines[anchor]) ?: return null
            val before = lines[anchor].take(found.range.first)
            val after = lines[anchor].drop(found.range.last + 1)
            if (!aggregate.containsMatchIn(before)) {
                personalAmount(before)?.let(candidates::add)
                looseAmount.find(before)?.groupValues?.get(1)?.let(::personalAmount)?.let(candidates::add)
            }
            if (!aggregate.containsMatchIn(after)) personalAmount(after)?.let(candidates::add)
            val nearby = lines.take(anchor).takeLast(if (detail) 5 else 3)
            for ((index, part) in nearby.withIndex()) {
                if (aggregate.containsMatchIn(part) || "余额" in part || "手续费" in part || "合计" in part) continue
                val next = nearby.getOrNull(index + 1)
                val previous = nearby.getOrNull(index - 1)
                if (previous != null && (aggregate.containsMatchIn(previous) || previous.contains("余额") || previous.contains("合计"))) continue
                val field = when {
                    next == "元" -> part + "元"
                    previous == "¥" || previous == "+" -> previous + part
                    else -> part
                }
                personalAmount(field)?.let(candidates::add)
            }
        }
        val amount = candidates.singleOrNull() ?: return null
        val marked = lines.indexOfFirst { it.startsWith("收款时间") || it.startsWith("交易时间") ||
            it.startsWith("领取时间") || it.startsWith("到账时间") }
        val stamp = if (marked >= 0) lines.drop(marked).take(3).joinToString(" ") else ""
        val method = lines.indexOfFirst { it.startsWith("收款方式") || it.startsWith("入账方式") || it.startsWith("存入位置") }
        val account = if (lines.getOrNull(anchor)?.contains("零钱通") == true ||
            method >= 0 && lines.drop(method).take(2).any { "零钱通" in it }) Accounts.LINGQIANTONG else Accounts.WECHAT
        return WeChatSlip("微信红包", amount, WeChatReceipts.readDate(stamp, today), WeChatReceipts.readTime(stamp),
            account, packet = true, order = WeChatReceipts.orderNumber(lines), incoming = true)
    }
}

/** Short lived transition state. Never persist any chat title or text. */
class IncomingPacketFlow {
    private var conversation: PacketBubbleState? = null
    private var chatAt = 0L
    private var bookId = 0L
    private var openedAt: Long? = null
    private var lastReceipt: WeChatSlip? = null
    private var lastSeenAt = 0L

    fun clear() {
        bookId = 0L
        openedAt = null
        conversation = null
        lastReceipt = null
    }

    private fun select(book: Long) {
        if (bookId != book) {
            clear()
            bookId = book
        }
    }

    fun chat(book: Long, now: Long, bubbles: PacketBubbleState): Boolean {
        select(book)
        val prior = conversation
        val fresh = prior != null && bubbles.chatId != 0 && bubbles.chatId == prior.chatId &&
            now - chatAt in 0..120_000L && bubbles.incoming > prior.incoming && !bubbles.lastIsOutgoing
        conversation = bubbles
        chatAt = now
        if (openedAt?.let { now - it > 2_500L } == true) openedAt = null
        return fresh
    }

    fun open(book: Long, now: Long) {
        select(book)
        openedAt = now
    }

    fun justOpened(book: Long, now: Long) = bookId == book && openedAt?.let { now - it in 0..75_000L } == true

    enum class Decision { POST, REVIEW, IGNORE }

    fun decide(book: Long, now: Long, slip: WeChatSlip, recentInvite: Boolean): Decision {
        select(book)
        if (!slip.incoming) return Decision.IGNORE
        val clicked = justOpened(book, now)
        val repeated = lastReceipt == slip && now - lastSeenAt in 0L..180_000L
        if (!clicked && repeated) return Decision.IGNORE
        lastReceipt = slip
        lastSeenAt = now
        openedAt = null
        return if ((clicked || recentInvite && !repeated) && slip.time == null && slip.order == null)
            Decision.POST else Decision.REVIEW
    }
}
