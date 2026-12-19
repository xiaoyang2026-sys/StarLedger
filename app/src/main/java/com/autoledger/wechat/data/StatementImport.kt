package com.autoledger.wechat.data

import androidx.room.withTransaction
import com.autoledger.wechat.parser.PaymentParser
import com.autoledger.wechat.parser.WeChatNotificationParser
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle
import kotlin.math.abs

data class Statement(
    val ledgerId: Long,
    val source: String,
    val rows: List<TransactionEntity>,
    val ignored: Int
)

data class ImportPreview(
    val file: Statement,
    val ready: List<TransactionEntity>,
    val possible: List<TransactionEntity>,
    val duplicates: Int
)

object StatementImport {
    private val formats = listOf("uuuu-M-d H:mm:ss", "uuuu-M-d H:mm", "uuuu-M-d").map {
        DateTimeFormatter.ofPattern(it).withResolverStyle(ResolverStyle.STRICT)
    }
    private val rejected = Regex("""关闭|失败|未支付|待支付|处理中|撤销|取消|已作废|未完成|待付款|退款中|待收款|待入账|已过期""")
    private val settled = Regex("""成功|已到账|已收款|已转账|已付款|已支付|已存入|对方已收钱|对方已收款|已转入|已转出|已退款|已退回|已完成|已提现|已入账|已全额退款|已部分退款""")

    private fun time(value: String, zone: ZoneId): Long? {
        val serial = value.toBigDecimalOrNull()
        if (serial != null && serial >= BigDecimal("20000") && serial <= BigDecimal("100000")) {
            val seconds = serial.multiply(BigDecimal("86400")).setScale(0, RoundingMode.HALF_UP).longValueExact()
            return LocalDate.of(1899, 12, 30).atStartOfDay().plusSeconds(seconds).atZone(zone).toInstant().toEpochMilli()
        }
        val date = value.replace('/', '-').replace('T', ' ')
        for (pattern in formats) {
            val parsed = runCatching {
                if (' ' in date) LocalDateTime.parse(date, pattern) else LocalDate.parse(date, pattern).atStartOfDay()
            }.getOrNull()
            if (parsed != null) return parsed.atZone(zone).toInstant().toEpochMilli()
        }
        return null
    }

    fun parse(table: List<List<String>>, ledgerId: Long, zone: ZoneId = ZoneId.systemDefault()): Statement {
        val timeLabels = setOf("交易时间", "交易日期", "交易创建时间", "交易日期时间", "时间", "记账日期")
        val headerAt = table.indexOfFirst { row ->
            row.any { it.trim().removePrefix("\uFEFF") in timeLabels } &&
                row.any { it.contains("金额") || it.trim() in listOf("收入", "支出") }
        }
        require(headerAt >= 0) { "没找到交易时间和金额列，请选择账单明细文件" }
        val header = table[headerAt].map {
            it.trim().removePrefix("\uFEFF").replace("（元）", "").replace("(元)", "").trim()
        }
        val source = when {
            "交易单号" in header || "当前状态" in header -> TransactionSource.WECHAT_FILE
            "交易订单号" in header || "交易分类" in header || "支付宝交易号" in header -> TransactionSource.ALIPAY_FILE
            else -> TransactionSource.BANK_FILE
        }
        val wallet = when (source) {
            TransactionSource.WECHAT_FILE -> Accounts.WECHAT
            TransactionSource.ALIPAY_FILE -> Accounts.ALIPAY
            else -> Accounts.BANK
        }
        val index = header.withIndex().associate { it.value to it.index }
        val timeColumn = header.indexOfFirst { it in timeLabels }
        val hasSign = header.any { it in setOf("交易金额", "发生额", "收支金额") }
        val output = mutableListOf<TransactionEntity>()
        var read = 0
        for (line in table.drop(headerAt + 1)) {
            if (line.all { it.isBlank() }) continue
            read++
            fun cell(vararg keys: String): String = keys.firstNotNullOfOrNull { key ->
                index[key]?.let(line::getOrNull)?.trim()?.takeIf { it.isNotEmpty() && it != "/" && it != "-" }
            }.orEmpty()
            val timestamp = time(line.getOrNull(timeColumn)?.trim().orEmpty(), zone) ?: continue
            val status = cell("当前状态", "交易状态", "状态")
            if (rejected.containsMatchIn(status) || (status.isNotBlank() && !settled.containsMatchIn(status))) continue
            val kind = cell("交易类型", "交易分类", "摘要", "交易摘要", "业务类型", "分类")
            val description = cell("商品", "商品说明", "交易说明", "用途", "附言", "备注")
            val direction = cell("收/支", "收支", "收支类型", "类型", "借贷标志", "收支方向")
            val merchant = cell("交易对方", "对方户名", "交易对方名称", "对方名称", "商户", "商户名称")
                .ifBlank { kind.ifBlank { description.ifBlank { "未填写对象" } } }.take(160)
            val incoming = cell("收入金额", "收入", "贷方发生额")
            val outgoing = cell("支出金额", "支出", "借方发生额")
            val incomeFen = Money.parse(incoming) ?: 0
            val expenseFen = Money.parse(outgoing.removePrefix("-")) ?: 0
            if (incomeFen > 0 && expenseFen > 0) continue
            val raw = cell("金额", "交易金额", "发生额", "收支金额", "交易金额(CNY)")
            val amount = if (raw.isEmpty()) maxOf(incomeFen, expenseFen)
                else Money.parse(raw.removePrefix("-").removePrefix("+")) ?: continue
            if (amount <= 0) continue
            val isIncome = direction in listOf("收", "收入", "贷", "贷方", "入账") || incomeFen > 0
            val isExpense = direction in listOf("支", "支出", "借", "借方", "出账") || expenseFen > 0
            val type = when {
                "退款" in kind || "退回" in kind || direction == "退款" ||
                    (!isExpense && (status == "退款成功" || status == "已退款")) -> TransactionType.REFUND
                "报销" in kind || direction == "报销" -> TransactionType.REIMBURSE
                isExpense -> TransactionType.EXPENSE
                isIncome -> TransactionType.INCOME
                direction == "转账" || listOf("提现", "信用卡还款", "转入余额宝", "余额宝转出", "零钱充值").any { it in kind } ->
                    TransactionType.TRANSFER
                hasSign && direction.isBlank() -> if (raw.startsWith("-")) TransactionType.EXPENSE else TransactionType.INCOME
                else -> continue
            }
            val category = when {
                type == TransactionType.TRANSFER -> PaymentParser.movement(kind)
                type == TransactionType.INCOME && kind in WeChatNotificationParser.INCOME_CATEGORIES -> kind
                type != TransactionType.INCOME && kind in WeChatNotificationParser.EXPENSE_CATEGORIES -> kind
                else -> WeChatNotificationParser.inferCategory(type, merchant, "$kind $description").let {
                    if (it == "微信收款" && source != TransactionSource.WECHAT_FILE) "其他" else it
                }
            }
            val payment = cell("支付方式", "收/付款方式", "付款方式", "付款账户", "账户")
            val movement = if (type == TransactionType.TRANSFER) PaymentParser.endpoints(category, wallet) else null
            val order = cell("交易单号", "交易订单号", "支付宝交易号", "交易流水号", "流水号", "订单号")
            val identity = if (order.isNotBlank() && !order.contains("E+", ignoreCase = true)) "$source:$type:${order.take(150)}" else null
            output.add(
                TransactionEntity(
                    ledgerId = ledgerId, amountFen = amount, timestamp = timestamp, type = type, category = category,
                    merchant = merchant, note = description.take(512), source = source, externalId = identity,
                    accountId = movement?.first ?: Accounts.fromText(payment, wallet), toAccountId = movement?.second,
                    needsReview = category == "其他" || type == TransactionType.TRANSFER
                )
            )
        }
        require(output.isNotEmpty()) { "没有识别到已完成的收支，请检查日期、收支方向和金额列" }
        return Statement(ledgerId, source, output, read - output.size)
    }

    fun match(file: Statement, existing: List<TransactionEntity>, existingIds: Set<String>): ImportPreview {
        val ids = existingIds.toMutableSet()
        val byAmountAndMinute = existing.filter { !it.pending && it.ledgerId == file.ledgerId }
            .groupBy { Triple(it.type, it.amountFen, it.timestamp / 60_000) }
        val consumed = mutableSetOf<String>()
        val ready = mutableListOf<TransactionEntity>()
        val possible = mutableListOf<TransactionEntity>()
        var duplicates = 0
        for (row in file.rows) {
            if (row.externalId != null && !ids.add(row.externalId)) {
                duplicates++
                continue
            }
            val minute = row.timestamp / 60_000
            val match = (minute - 2..minute + 2).asSequence().flatMap {
                byAmountAndMinute[Triple(row.type, row.amountFen, it)].orEmpty().asSequence()
            }.filter {
                it.uid !in consumed && abs(it.timestamp - row.timestamp) <= 120000L &&
                    (it.merchant == row.merchant || it.merchant in WeChatNotificationParser.genericMerchants ||
                        it.source == TransactionSource.WECHAT_AUTO || it.source == TransactionSource.ALIPAY_AUTO) &&
                    !(it.source == row.source && it.externalId != null && row.externalId != null)
            }.minByOrNull { abs(it.timestamp - row.timestamp) }
            if (match == null) ready.add(row) else {
                consumed.add(match.uid)
                if (match.source == row.source && match.timestamp == row.timestamp && match.merchant == row.merchant &&
                    match.note == row.note && row.externalId == null) duplicates++
                else possible.add(row)
            }
        }
        return ImportPreview(file, ready, possible, duplicates)
    }

    suspend fun preview(db: LedgerDatabase, file: Statement): ImportPreview {
        val dao = db.transactionDao()
        val existing = dao.within(
            file.ledgerId, file.rows.minOf { it.timestamp } - 120000L, file.rows.maxOf { it.timestamp } + 120000L
        )
        return match(file, existing, dao.externalIds(file.ledgerId).toSet())
    }

    suspend fun save(db: LedgerDatabase, file: Statement, includePossible: Boolean): Int = db.withTransaction {
        requireNotNull(db.ledgerBookDao().getById(file.ledgerId))
        val preview = preview(db, file)
        val rows = if (includePossible) preview.ready + preview.possible else preview.ready
        rows.chunked(500).forEach { db.transactionDao().insertAll(it) }
        rows.size
    }
}
