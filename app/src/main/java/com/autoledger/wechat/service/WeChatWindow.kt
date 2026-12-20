package com.autoledger.wechat.service

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import com.autoledger.wechat.data.Money
import com.autoledger.wechat.parser.PacketBubbleState
import com.autoledger.wechat.parser.IncomingPacket
import com.autoledger.wechat.parser.RedPacketPage

/** One bounded pass over the visible WeChat window. Never interact with a control. */
internal data class WeChatWindow(
    val lines: List<String>,
    val chat: PacketBubbleState?,
    val amountField: Long?,
    val claimedMessage: Boolean = false
) {
    companion object {
        private val amountLabels = setOf("总金额", "红包总金额", "单个金额", "金额", "红包金额")
        private val chatControls = setOf("切换到按住说话", "按住 说话", "按住说话", "切换到键盘", "切换到语音输入", "切换到语音")
        private val packetLabel = Regex("""^(?:\[微信红包]|微信红包|红包[,， ]微信红包|(?:微信)?红包[,， ].{0,64}|.{0,64}[,， ]微信红包)(?:[,， ](?:已领取|已被领完|已过期|按钮))?$""")
        private val number = Regex("""\d{1,7}(?:\.\d{1,2})?""")

        fun read(root: AccessibilityNodeInfo): WeChatWindow {
            val window = Rect().also(root::getBoundsInScreen)
            val width = window.width().coerceAtLeast(1)
            val height = window.height().coerceAtLeast(1)
            val lines = ArrayList<String>(60)
            val monetaryFields = mutableListOf<AccessibilityNodeInfo>()
            val bubbles = mutableListOf<Pair<Int, Boolean>>()
            var hasEditor = false
            var control = false
            var hasFace = false
            var hasMore = false
            var titleHash = 0
            var used = 0

            fun bubble(node: AccessibilityNodeInfo) {
                var current: AccessibilityNodeInfo? = node
                repeat(5) {
                    val target = current ?: return
                    val rect = Rect().also(target::getBoundsInScreen)
                    val left = (rect.left - window.left).toFloat() / width
                    val right = (rect.right - window.left).toFloat() / width
                    if (rect.width() in (width * .24f).toInt()..(width * .82f).toInt() &&
                        rect.height() in 1..(height * .40f).toInt()) {
                        val outgoing = left >= .18f && right >= .75f
                        val incoming = left <= .23f && right <= .83f
                        if (outgoing != incoming) {
                            if (bubbles.none { kotlin.math.abs(it.first - rect.centerY()) < height * .025 }) {
                                bubbles.add(rect.centerY() to outgoing)
                            }
                            return
                        }
                    }
                    current = target.parent
                }
            }

            fun collect(node: AccessibilityNodeInfo, depth: Int) {
                if (++used > 420 || depth > 30 || node.isPassword) return
                if (node.isVisibleToUser) {
                    if (node.isEditable) {
                        hasEditor = true
                        if (lines.lastOrNull() in amountLabels - "单个金额") monetaryFields += node
                    } else {
                        val value = node.text?.takeIf { it.isNotBlank() } ?: node.contentDescription
                        if (value != null && value.length in 1..512) {
                            val text = value.toString().trim()
                            if (text in chatControls) control = true
                            if (text == "表情" || text == "表情按钮") hasFace = true
                            if (text.startsWith("更多功能") || text == "发送" || text == "更多") hasMore = true
                            if (text.contains("红包") && packetLabel.matches(text)) bubble(node)
                            if (titleHash == 0 && text.length in 1..64 && !text.startsWith("返回") &&
                                text !in setOf("更多", "关闭", "微信") && text.any { it.isLetter() }) {
                                val rect = Rect().also(node::getBoundsInScreen)
                                if (rect.centerY() - window.top in 1..height / 8 && rect.centerX() - window.left in width / 5..width * 4 / 5) {
                                    titleHash = text.hashCode()
                                }
                            }
                            lines += text
                        }
                    }
                }
                for (i in 0 until node.childCount.coerceAtMost(420)) {
                    if (used >= 420) break
                    node.getChild(i)?.let { collect(it, depth + 1) }
                }
            }
            collect(root, 0)
            val isChat = control || (hasFace && (hasMore || hasEditor)) ||
                (hasEditor && hasMore && lines.none { it == "添加备注" || it == "付款金额" })
            if (isChat && !RedPacketPage.isComposer(lines) && !lines.contains("支付服务") &&
                !IncomingPacket.isPrompt(lines) && !lines.any { it == "账单详情" || it == "交易详情" }) {
                val last = bubbles.maxByOrNull { it.first }
                return WeChatWindow(emptyList(), PacketBubbleState(
                    outgoing = bubbles.count { it.second },
                    lastIsOutgoing = last != null && last.second && last.first > window.top + height / 3,
                    chatId = titleHash, incoming = bubbles.count { !it.second }
                ), null, lines.any { it.startsWith("你领取了") && it.endsWith("的红包") })
            }
            // Read only a single amount field that follows a money label in a packet form.
            val amount = if (RedPacketPage.isComposer(lines)) {
                monetaryFields.singleOrNull()?.text?.toString()?.takeIf(number::matches)?.let(Money::parse)?.takeIf { it > 0 }
            } else null
            return WeChatWindow(lines.flatMap { it.lines() }.map(String::trim).filter(String::isNotEmpty), null, amount)
        }
    }
}
