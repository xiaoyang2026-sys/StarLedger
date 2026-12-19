package com.autoledger.wechat

import com.autoledger.wechat.data.*
import com.autoledger.wechat.ui.totals
import org.junit.Assert.*
import org.junit.Test

class EntryToolsTest {
    @Test fun conversionUsesOnlyTheProvidedRateAndRoundsFinalCnyOnce() {
        val precise = Conversion.of("jpy", "1250", "0.047823")!!
        assertEquals(5978L, precise.fen)
        assertEquals("JPY 1250 × 0.047823", precise.detail)
        assertEquals(101L, Conversion.of("USD", "1.005", "1")?.fen)
        assertEquals(1L, Conversion.of("EUR", ".01", ".5")?.fen)
        for (bad in listOf("-1", "1e5", "0", "10.000000001", "12,5", "NaN")) {
            assertNull(Conversion.of("USD", "140", bad))
            assertNull(Conversion.of("USD", bad, "7"))
        }
        assertNull(Conversion.of("CNY", "12", "1"))
        assertNull(Conversion.of("R", "12", "4"))
        assertNull(Conversion.of("EUR", "999999999999", "999999"))
    }

    @Test fun equalSplitConservesEveryCentAndAllocatesTheRemainder() {
        assertNull(EqualSplit.of(1, 2))
        assertNull(EqualSplit.of(200, 1))
        assertNull(EqualSplit.of(2000, 1000))
        val three = EqualSplit.of(10000L, 3)!!
        assertEquals(3334L, three.mine)
        assertEquals(6666L, three.others)
        for (n in 2..999) {
            for (total in listOf(n.toLong(), 2303L, 33333L, 101000L, Money.MAX_FEN)) {
                val split = EqualSplit.of(total, n)!!
                assertEquals(total, split.mine + split.others)
                assertEquals(total, split.base * n + split.extraPeople)
                assertTrue(split.mine - split.base in 0L..1L)
            }
        }
    }

    @Test fun advanceChangesAssetsWithoutInflatingNetExpenses() {
        val expense = TransactionEntity(amountFen = 3334, accountId = Accounts.WECHAT, merchant = "聚餐")
        val advance = CompanionPosting.Advance(EqualSplit.of(10000, 3)!!)
        val second = advance.entryFor(expense)
        assertEquals(Accounts.RECEIVABLE, second.toAccountId)
        assertEquals(Accounts.WECHAT, second.accountId)
        assertEquals(6666L, second.amountFen)
        assertEquals(3334L, listOf(expense, second).totals().net)
        assertTrue(runCatching { advance.entryFor(expense.copy(accountId = Accounts.RECEIVABLE)) }.isFailure)
    }
}
