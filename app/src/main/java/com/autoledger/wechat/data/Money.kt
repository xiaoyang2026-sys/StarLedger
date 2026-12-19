package com.autoledger.wechat.data

import java.math.BigDecimal
import java.math.RoundingMode

/** All persisted amounts and all sums are in fen. Yuan only crosses the UI / file boundary. */
object Money {
    const val MAX_FEN = 9_999_999_999_999L
    private val decimal = Regex("""(?:\d{1,3}(?:,\d{3})+|\d+)(?:\.\d{0,2})?|\.\d{1,2}""")

    fun parse(input: String): Long? {
        val raw = input.trim().removePrefix("¥").removePrefix("￥").trim()
        if (raw.length > 24 || !decimal.matches(raw)) return null
        return fromYuan(raw.replace(",", "").toBigDecimalOrNull() ?: return null)
    }

    fun fromYuan(value: BigDecimal): Long? = try {
        value.movePointRight(2).longValueExact().takeIf { it in 0..MAX_FEN }
    } catch (_: ArithmeticException) {
        null
    }

    fun plain(fen: Long): String = BigDecimal.valueOf(fen, 2).toPlainString()

    fun format(fen: Long): String {
        val number = plain(fen).removePrefix("-")
        val integer = number.substringBefore('.')
        val grouped = if (integer.length < 4) integer else integer.reversed()
            .chunked(3).joinToString(",").reversed()
        return (if (fen < 0) "−" else "") + grouped + "." + number.substringAfter('.')
    }

    /** A short expression, with standard precedence. Fractions round once, at the end. */
    fun calculate(input: String): Long? {
        val text = input.trim().replace('×', '*').replace('÷', '/').replace('−', '-')
        if (text.isEmpty() || text.length > 80) return null
        if (text.none { it in "+-*/" }) return parse(text)
        var total = BigDecimal.ZERO
        var term = BigDecimal.ZERO
        var operation = '+'
        var start = 0
        for (i in 0..text.length) {
            if (i < text.length && text[i] !in "+-*/") continue
            val value = BigDecimal.valueOf(parse(text.substring(start, i)) ?: return null, 2)
            when (operation) {
                '+', '-' -> {
                    total += term
                    term = if (operation == '+') value else -value
                }
                '*' -> term *= value
                '/' -> {
                    if (value.signum() == 0) return null
                    term = term.divide(value, 16, RoundingMode.HALF_UP)
                }
            }
            if (i < text.length) operation = text[i]
            start = i + 1
        }
        return fromYuan((total + term).setScale(2, RoundingMode.HALF_UP))
    }
}
