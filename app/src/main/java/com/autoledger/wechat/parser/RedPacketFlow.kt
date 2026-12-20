package com.autoledger.wechat.parser

import com.autoledger.wechat.data.Accounts
import com.autoledger.wechat.data.Money
import java.text.Normalizer

/** In-memory evidence for one outgoing packet. No conversation, recipient, greeting or credential is retained. */
data class PacketBubbleState(
    val outgoing: Int,
    val lastIsOutgoing: Boolean,
    val chatId: Int,
    val incoming: Int = 0
)

data class PacketResult(val fen: Long?, val account: String, val confirmed: Boolean)

object RedPacketPage {
    private val monetary = Regex("""(?:¥\s*)?((?:\d{1,3}(?:,\d{3})+|\d+)(?:\.\d{1,2})?)\s*元?""")
    private val total = Regex("""^(?:红包总金额|总金额|总计|合计|付款金额|支付金额|实付金额|红包金额|金额)\s*:?\s*""")
    private val failed = Regex("""^(?:.*(?:支付失败|支付已取消|已取消支付|取消支付|付款失败|红包发送失败|交易关闭|发送失败|支付未完成|零钱不足|余额不足|支付密码错误|交易失败|支付已撤销).*)$""")
    private val sent = Regex("""^(?:微信)?红包(?:已发出|已发送|发送成功|发放成功|发出成功)[!。]?$|^(?:已成功发出红包|发红包成功|成功发送红包)[!。]?$""")
    private val compose = Regex("""^(?:发红包|发微信红包|发拼手气红包|发普通红包|发专属红包|发群红包)(?:\(.{1,24}\))?$""")

    fun normalize(value: String): String = Normalizer.normalize(value.trim(), Normalizer.Form.NFKC)
        .replace('\u00a0', ' ').trim()

    fun isSendButton(value: String): Boolean = value.replace(" ", "").removeSuffix("按钮")
        .trimEnd(',', '，') in listOf("塞钱进红包", "发出红包", "塞钱入红包", "确认发红包")

    fun isComposer(texts: List<String>): Boolean = texts.any(::isSendButton) ||
        (texts.any(compose::matches) && texts.any { it.startsWith("总金额") || it == "红包个数" || it == "单个金额" })

    fun isPayment(texts: List<String>, active: Boolean): Boolean {
        if (texts.any { it == "交易详情" || it == "账单详情" || it == "当前状态" || it.startsWith("交易单号") }) return false
        val payment = texts.any { it in setOf("支付方式", "付款方式", "确认支付", "立即支付", "请输入支付密码", "验证指纹", "使用密码") }
        return payment && (texts.any { it == "微信红包" || it == "发红包" || it == "群红包" } ||
            active && texts.any { it == "微信支付" || it == "请输入支付密码" || it == "确认支付" })
    }

    fun failed(texts: List<String>) = texts.any(failed::matches)
    fun sent(texts: List<String>) = texts.any(sent::matches)

    /** Restrict numbers to money fields. Never infer the sum from the packet count or a per-person amount. */
    fun amount(texts: List<String>): Long? {
        val tokens = texts.map(::normalize)
        val candidates = mutableListOf<Pair<Int, Long>>()
        for ((i, part) in tokens.withIndex()) {
            val label = total.find(part)
            var value = label?.let { part.substring(it.range.last + 1) } ?: part
            var index = i
            if (label != null && value.isEmpty()) value = tokens.getOrNull(++index) ?: continue
            if (value == "¥") value += tokens.getOrNull(++index) ?: continue
            val previous = tokens.getOrNull(i - 1).orEmpty()
            if (previous in setOf("单个金额", "红包个数", "余额", "手续费", "单个红包金额") ||
                value.startsWith("单个") || previous.contains("可用余额")) continue
            if (label == null && !value.startsWith("¥") && !value.endsWith("元")) continue
            if (tokens.getOrNull(index + 1) == "个") continue
            val raw = monetary.matchEntire(value)?.groupValues?.get(1) ?: continue
            val fen = Money.parse(raw)?.takeIf { it > 0 } ?: continue
            val rank = when {
                part.startsWith("总") || part.startsWith("红包总") || part.startsWith("合计") -> 4
                value.startsWith("¥") && previous != "单个金额" -> 3
                label != null -> 2
                else -> 1
            }
            candidates += rank to fen
        }
        val best = candidates.maxOfOrNull { it.first } ?: return null
        return candidates.filter { it.first == best }.map { it.second }.distinct().singleOrNull()
    }
}

/** Only an observed send intent plus a new outgoing bubble, or a success page, can post automatically. */
class RedPacketFlow {
    private data class Draft(
        val ledger: Long, val started: Long, val before: PacketBubbleState?,
        val amount: Long?, val account: String, val submitted: Boolean, val paying: Boolean
    )
    private var draft: Draft? = null
    private var previous: PacketBubbleState? = null
    private var previousAt = 0L
    private var previousBook = 0L

    fun clear() {
        draft = null
        previous = null
    }

    private fun current(book: Long, now: Long): Draft? {
        val seen = draft ?: return null
        if (seen.ledger != book || now - seen.started !in 0L..150_000L) {
            clear()
            return null
        }
        return seen
    }

    fun active(book: Long, now: Long) = current(book, now) != null

    fun compose(book: Long, now: Long, amount: Long?, clicked: Boolean) {
        val old = current(book, now)
        val before = previous.takeIf { previousBook == book && now - previousAt in 0L..90_000L }
        val fresh = old == null || old.paying
        val changed = amount != null && amount != old?.amount
        draft = Draft(
            book, if (fresh || clicked || changed) now else old!!.started,
            if (fresh) before else old?.before, amount ?: old?.amount.takeUnless { fresh },
            Accounts.WECHAT, clicked || (!fresh && !changed && old?.submitted == true), false
        )
    }

    fun payment(book: Long, now: Long, amount: Long?, account: String) {
        val old = current(book, now)
        val before = previous.takeIf { previousBook == book && now - previousAt in 0L..90_000L }
        draft = Draft(book, old?.started ?: now, old?.before ?: before,
            amount ?: old?.amount, account, submitted = true, paying = true)
    }

    fun sent(book: Long, now: Long, amount: Long?, account: String?): PacketResult? {
        val old = current(book, now)
        val fen = amount ?: old?.amount ?: return null
        clear()
        return PacketResult(fen, account ?: old?.account ?: Accounts.WECHAT, true)
    }

    /** The first chat frame can precede the bubble animation. Recheck after it settles. */
    fun chat(book: Long, now: Long, state: PacketBubbleState, settled: Boolean): PacketResult? {
        val old = current(book, now)
        if (old != null) {
            val before = old.before
            val sameChat = before != null && before.chatId != 0 && before.chatId == state.chatId
            val newBubble = sameChat && state.lastIsOutgoing && state.outgoing > before!!.outgoing &&
                state.incoming == before.incoming
            if (old.submitted && newBubble) {
                draft = null
                rememberChat(book, now, state)
                return PacketResult(old.amount, old.account, old.amount != null)
            }
            if (!settled) return null
            draft = null
            rememberChat(book, now, state)
            if (before != null && before.chatId != 0 && state.chatId != 0 && !sameChat) return null
            if (old.submitted || (newBubble && old.amount != null)) return PacketResult(old.amount, old.account, false)
            return null
        }
        rememberChat(book, now, state)
        return null
    }

    private fun rememberChat(book: Long, now: Long, state: PacketBubbleState) {
        previous = state
        previousAt = now
        previousBook = book
    }
}
