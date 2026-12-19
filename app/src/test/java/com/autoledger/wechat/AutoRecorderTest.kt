package com.autoledger.wechat

import com.autoledger.wechat.data.Money
import com.autoledger.wechat.data.TransactionEntity
import com.autoledger.wechat.data.TransactionSource
import com.autoledger.wechat.data.TransactionType
import com.autoledger.wechat.parser.ParsedWeChatTransaction
import com.autoledger.wechat.service.AutoRecorder
import com.autoledger.wechat.service.Capture
import com.autoledger.wechat.service.CaptureKind
import com.autoledger.wechat.service.WeChatPayAccessibilityService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoRecorderTest {
    private val payment = ParsedWeChatTransaction(1299, TransactionType.EXPENSE, "春风咖啡", "餐饮美食")
    private val success = Capture(payment, CaptureKind.SUCCESS, 10000)
    private val notice = Capture(payment, CaptureKind.NOTICE, 12000, "wechat:42")

    private fun record(next: Capture, vararg rows: TransactionEntity) =
        AutoRecorder.reconcile(1, next, rows.toList())

    @Test fun fenParserNeverAcceptsPartialAmounts() {
        assertEquals(123456L, Money.parse("￥1,234.56"))
        assertEquals(1L, Money.parse(".01"))
        assertEquals(0L, Money.parse("0.00"))
        listOf("-1", "1,2", "0.002", "3.1.4", "1e7", "NaN", "99999999999999999999999")
            .forEach { assertNull(it, Money.parse(it)) }
        assertEquals("−12,345.60", Money.format(-1234560))
    }

    @Test fun calculatorUnderstandsPrecedenceAndSplitBills() {
        assertEquals(3025L, Money.calculate("20 + 4.1 × 3 - 2.05"))
        assertEquals(3333L, Money.calculate("100÷3"))
        assertEquals(1000L, Money.calculate("10÷3×3"))
        assertEquals(1L, Money.calculate("0.01/2"))
        listOf("2++", "1/0", "3-4", "2,2", "1e3")
            .forEach { assertNull(it, Money.calculate(it)) }
    }

    @Test fun screenPrefersPaidAmountOverOrderTotalAndDiscount() {
        val info = WeChatPayAccessibilityService.parsePaySuccessTexts(
            listOf("支付成功", "春风咖啡", "订单金额", "¥38.00", "实付金额", "¥28.50", "优惠", "¥9.50", "完成")
        )
        assertEquals(2850L, info?.amountFen)
        assertEquals("春风咖啡", info?.merchant)
    }

    @Test fun bothEventOrdersMergeToTheSameRecord() {
        val generic = notice.copy(transaction = payment.copy(merchant = "微信支付", category = "其他"))
        for ((first, second) in listOf(success to generic, generic to success)) {
            val original = record(first)!!.copy(id = 42)
            val merged = record(second, original)!!
            assertEquals(42L, merged.id)
            assertEquals("春风咖啡", merged.merchant)
            assertEquals("餐饮美食", merged.category)
            assertTrue(merged.screenMatched && !merged.needsReview)
            assertNull(record(generic, merged))
            assertNull(record(success, merged))
        }
    }

    @Test fun neverConsumesAnotherBookManualRowOrDifferentShop() {
        val original = record(notice)!!.copy(id = 9)
        assertEquals(0L, record(success, original.copy(ledgerId = 10))?.id)
        assertEquals(0L, record(success, original.copy(source = TransactionSource.MANUAL))?.id)
        assertEquals(0L, record(success, original.copy(merchant = "地铁集团"))?.id)
        assertEquals(0L, record(notice.copy(noticeId = "wechat:43"), original)?.id)
        assertNull(record(notice, original))
    }

    @Test fun explicitIdentityOutlivesTheShortMatchingWindow() {
        val original = record(notice)!!.copy(id = 9)
        val replay = notice.copy(timestamp = notice.timestamp + 600_000)
        assertNull(record(replay, original))
        assertNull(record(replay, original.copy(ledgerId = 7, amountFen = 1300)))
        assertEquals(0L, record(replay.copy(noticeId = "wechat:43"), original)?.id)
    }

    @Test fun historicalReceiptsCannotCreateOrGuessAPayment() {
        val receipt = success.copy(kind = CaptureKind.RECEIPT)
        assertNull(record(receipt))
        val row = record(notice)!!.copy(id = 5, merchant = "微信支付")
        assertNull(record(receipt, row, row.copy(id = 6)))
        assertNull(record(receipt.copy(timestamp = 999999), row))
        assertEquals(5L, record(receipt, row)?.id)
    }
}
