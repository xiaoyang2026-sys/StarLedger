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
    val ignored: Int,
    val otherCurrency: Int = 0,
    val unclearDirection: Int = 0,
    val photo: ReceiptPhoto? = null
)

data class ImportPreview(
    val file: Statement,
    val ready: List<TransactionEntity>,
    val possible: List<TransactionEntity>,
    val duplicates: Int,
    val repairs: List<MerchantRepair> = emptyList()
)

data class ImportCounts(val added: Int, val repaired: Int)

class StatementFormatException(message: String) : IllegalArgumentException(message)

object StatementImport {
    private val formats = listOf("uuuu-M-d H:mm:ss", "uuuu-M-d H:mm", "uuuu-M-d", "uuuuMMdd").map {
        DateTimeFormatter.ofPattern(it).withResolverStyle(ResolverStyle.STRICT)
    }
    private val domestic = setOf("", "人民币", "人民币元", "CNY", "RMB", "¥", "￥", "元", "156")
    private val serialDate = Regex("""\d{5,6}(?:\.\d{1,16})?""")
    private val movement = Regex(
        """提现|信用卡还款|还信用卡|花呗还款|余额宝转出|转入余额宝|零钱(?:通转入|通转出|充值)|转入零钱通|转出零钱通|余额充值|取现|账户互转|偿还本金|收回本金|投资买入|投资赎回|(?:基金|理财)(?:申购|买入|赎回)"""
    )
    private val rejected = Regex("""关闭|失败|未支付|待支付|处理中|撤销|取消|已作废|未完成|待付款|退款中|待收款|待入账|已过期""")
    private val settled = Regex("""成功|已到账|已收款|已转账|已付款|已支付|已存入|对方已收钱|对方已收款|已转入|已转出|已退款|已退回|已完成|已提现|已入账|已全额退款|已部分退款|已转存|已存入零钱|已领取|扣款完成|交易完成|已扣款|已处理|正常""")

    private fun time(value: String, zone: ZoneId): Long? {
        if (value.length !in 5..32) return null
        val serial = value.takeIf { serialDate.matches(it) }?.toBigDecimalOrNull()
        if (serial != null && serial >= BigDecimal("20000") && serial <= BigDecimal("100000")) {
            val seconds = serial.multiply(BigDecimal("86400")).setScale(0, RoundingMode.HALF_UP).longValueExact()
            return LocalDate.of(1899, 12, 30).atStartOfDay().plusSeconds(seconds).atZone(zone).toInstant().toEpochMilli()
        }
        val date = value.replace('/', '-').replace('T', ' ').replace(Regex("""\s+"""), " ")
        for (pattern in formats) {
            val parsed = runCatching {
                if (' ' in date) LocalDateTime.parse(date, pattern) else LocalDate.parse(date, pattern).atStartOfDay()
            }.getOrNull()
            if (parsed != null && parsed.year in 1970..9998) return parsed.atZone(zone).toInstant().toEpochMilli()
        }
        return null
    }

    fun parse(table: List<List<String>>, ledgerId: Long, zone: ZoneId = ZoneId.systemDefault()): Statement {
        val timeLabels = setOf("交易时间", "交易日期", "交易创建时间", "交易日期时间", "时间", "记账日期", "入账时间", "记账时间", "日期", "入账日期")
        val headerAt = table.indexOfFirst { row ->
            row.any { it.trim().removePrefix("\uFEFF") in timeLabels } &&
                row.any { it.contains("金额") || it.contains("发生额") || it.trim() in listOf("收入", "支出", "借方", "贷方") }
        }
        if (headerAt < 0) throw StatementFormatException("未找到日期和金额列，请选择 CSV 或 XLSX 账单明细")
        val header = table[headerAt].map {
            it.trim().removePrefix("\uFEFF").replace('（', '(').replace('）', ')')
                .replace("(元)", "").replace("(人民币)", "").replace("(CNY)", "", ignoreCase = true)
                .replace('／', '/').trim()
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
        val clock = Regex("""\d{1,2}:\d{2}(?::\d{2})?""")
        val dateAndTime = "交易日期" in header && "交易时间" in header
        var otherCurrency = 0
        var unclear = 0
        val output = mutableListOf<TransactionEntity>()
        var read = 0
        for (line in table.drop(headerAt + 1)) {
            if (line.all { it.isBlank() }) continue
            read++
            fun cell(vararg keys: String): String = keys.firstNotNullOfOrNull { key ->
                index[key]?.let(line::getOrNull)?.trim()?.takeIf { it.isNotEmpty() && it != "/" && it != "-" }
            }.orEmpty()
            val currency = cell("币种", "货币", "交易币种", "账户币种", "币别", "货币代码").uppercase()
            if (currency !in domestic) {
                otherCurrency++
                continue
            }
            val stamp = when {
                dateAndTime && clock.matches(cell("交易时间")) -> cell("交易日期") + " " + cell("交易时间")
                dateAndTime && cell("交易时间").length >= 10 -> cell("交易时间")
                else -> line.getOrNull(timeColumn)?.trim().orEmpty()
            }
            val timestamp = time(stamp, zone) ?: continue
            val status = cell("当前状态", "交易状态", "状态")
            if (rejected.containsMatchIn(status) || (status.isNotBlank() && !settled.containsMatchIn(status))) continue
            val kind = cell("交易类型", "交易分类", "摘要", "交易摘要", "业务类型", "分类")
            val description = cell("商品", "商品说明", "交易说明", "用途", "附言", "备注")
            val direction = cell("收/支", "收支", "收支类型", "类型", "借贷标志", "收支方向")
            val merchant = cell("交易对方", "对方户名", "交易对方名称", "对方名称", "商户", "商户名称")
                .ifBlank { kind.ifBlank { description.ifBlank { "未填写对象" } } }.take(160)
            val incoming = cell("收入金额", "收入", "贷方发生额", "贷方金额", "贷方", "存入金额")
            val outgoing = cell("支出金额", "支出", "借方发生额", "借方金额", "借方", "支取金额")
            val incomeFen = if (incoming.isEmpty()) 0L else Money.parse(incoming.removePrefix("+")) ?: continue
            val expenseFen = if (outgoing.isEmpty()) 0L else Money.parse(outgoing.removePrefix("-")) ?: continue
            if (incomeFen > 0 && expenseFen > 0) continue
            val raw = cell("金额", "交易金额", "发生额", "收支金额", "发生金额", "入账金额")
                .replace('−', '-').replace('－', '-').replace('＋', '+')
                .removePrefix("¥").removePrefix("￥").trim()
            val amount = if (raw.isEmpty()) maxOf(incomeFen, expenseFen)
                else Money.parse(raw.removePrefix("-").removePrefix("+")) ?: continue
            if (amount <= 0 || (maxOf(incomeFen, expenseFen) > 0 && amount != maxOf(incomeFen, expenseFen))) continue
            val isIncome = direction in listOf("收", "收入", "贷", "贷方", "入账") || incomeFen > 0
            val isExpense = direction in listOf("支", "支出", "借", "借方", "出账") || expenseFen > 0
            if (isIncome && isExpense) {
                unclear++
                continue
            }
            val type = when {
                "退款" in kind || "退回" in kind || direction == "退款" ||
                    (!isExpense && (status == "退款成功" || status == "已退款")) -> TransactionType.REFUND
                (!isExpense && "报销" in kind) || direction == "报销" -> TransactionType.REIMBURSE
                direction == "转账" || movement.containsMatchIn(kind) -> TransactionType.TRANSFER
                isExpense -> TransactionType.EXPENSE
                isIncome -> TransactionType.INCOME
                direction.isBlank() && raw.startsWith("-") -> TransactionType.EXPENSE
                direction.isBlank() && raw.startsWith("+") -> TransactionType.INCOME
                else -> {
                    unclear++
                    continue
                }
            }
            val category = when {
                type in setOf(TransactionType.INCOME, TransactionType.EXPENSE) && "红包" in kind && "抵扣" !in kind -> "转账红包"
                type == TransactionType.TRANSFER -> PaymentParser.movement(kind)
                type == TransactionType.INCOME && kind in WeChatNotificationParser.INCOME_CATEGORIES -> kind
                type != TransactionType.INCOME && kind in WeChatNotificationParser.EXPENSE_CATEGORIES -> kind
                else -> WeChatNotificationParser.inferCategory(type, merchant, "$kind $description").let {
                    if (it == "微信收款" && source != TransactionSource.WECHAT_FILE) "其他" else it
                }
            }
            val payment = cell("支付方式", "收/付款方式", "付款方式", "付款账户", "账户")
            val endpoints = if (type == TransactionType.TRANSFER) {
                val initial = PaymentParser.endpoints(category, wallet)
                val from = Accounts.fromText(payment, initial.first)
                val destination = Accounts.fromText(cell("转入账户"), initial.second)
                if (from != destination) from to destination else initial
            } else null
            val order = cell("交易单号", "交易订单号", "支付宝交易号", "交易流水号", "流水号", "订单号")
            val identity = if (order.isNotBlank() && !order.contains("E+", ignoreCase = true)) "$source:$type:${order.take(150)}" else null
            output.add(
                TransactionEntity(
                    ledgerId = ledgerId, amountFen = amount, timestamp = timestamp, type = type, category = category,
                    merchant = merchant, note = description.take(512), source = source, externalId = identity,
                    accountId = endpoints?.first ?: Accounts.fromText(payment, wallet), toAccountId = endpoints?.second,
                    needsReview = category == "其他" || type == TransactionType.TRANSFER
                )
            )
        }
        if (output.isEmpty()) throw StatementFormatException(when {
            otherCurrency > 0 -> "没有可导入的人民币交易，已跳过 $otherCurrency 行其他币种"
            unclear > 0 -> "无法确定收支方向，请提供收支列、借贷列或带正负号的金额"
            else -> "没有识别到已完成的收支，请检查日期、交易状态和金额列"
        })
        return Statement(ledgerId, source, output, read - output.size, otherCurrency, unclear)
    }

    fun match(file: Statement, existing: List<TransactionEntity>, existingIds: Set<String>): ImportPreview {
        val ids = existingIds.toMutableSet()
        val byAmountAndMinute = existing.filter { (!it.pending || it.source == TransactionSource.WECHAT_AUTO) && it.ledgerId == file.ledgerId }
            .groupBy { Triple(it.type, it.amountFen, it.timestamp / 60_000) }
        val consumed = mutableSetOf<String>()
        val ready = mutableListOf<TransactionEntity>()
        val possible = mutableListOf<TransactionEntity>()
        val repairs = mutableListOf<MerchantRepair>()
        val incoming = if (file.source == TransactionSource.WECHAT_FILE)
            file.rows.distinctBy { it.externalId ?: it.uid }.groupBy { Triple(it.type, it.amountFen, it.timestamp / 60_000) }
            else emptyMap()
        var duplicates = 0
        for (row in file.rows) {
            if (row.externalId != null && !ids.add(row.externalId)) {
                duplicates++
                continue
            }
            val minute = row.timestamp / 60_000
            val candidates = (minute - 2..minute + 2).asSequence().flatMap {
                byAmountAndMinute[Triple(row.type, row.amountFen, it)].orEmpty().asSequence()
            }.filter {
                abs(it.timestamp - row.timestamp) <= 120000L &&
                    (it.merchant == row.merchant || it.merchant in WeChatNotificationParser.genericMerchants ||
                        it.source == TransactionSource.WECHAT_AUTO || it.source == TransactionSource.ALIPAY_AUTO) &&
                    !(it.source == row.source && it.externalId != null && row.externalId != null)
            }.toList()
            val match = candidates.filter { it.uid !in consumed }.minByOrNull { abs(it.timestamp - row.timestamp) }
            if (match == null && candidates.isNotEmpty() && (file.photo != null || row.externalId == null)) possible.add(row)
            else if (match == null) ready.add(row) else {
                consumed.add(match.uid)
                val repair = if (candidates.size == 1 && !match.pending) WeChatReconciliation.repair(match, row) else null
                val at = match.timestamp / 60_000
                if (repair != null && (at - 2..at + 2).asSequence().flatMap {
                        incoming[Triple(match.type, match.amountFen, it)].orEmpty()
                    }.filter { abs(it.timestamp - match.timestamp) <= 120000L }.take(2).count() == 1) {
                    repairs += repair
                } else if (file.photo != null && match.source == TransactionSource.WECHAT_AUTO &&
                    match.merchant == row.merchant && !match.pending) duplicates++
                else if (match.source == row.source && match.timestamp == row.timestamp && match.merchant == row.merchant &&
                    match.note == row.note && row.externalId == null) duplicates++
                else possible.add(row)
            }
        }
        return ImportPreview(file, ready, possible, duplicates, repairs)
    }

    suspend fun preview(db: LedgerDatabase, file: Statement): ImportPreview {
        val dao = db.transactionDao()
        val existing = dao.within(
            file.ledgerId, file.rows.minOf { it.timestamp } - 120000L, file.rows.maxOf { it.timestamp } + 120000L
        )
        return match(file, existing, dao.externalIds(file.ledgerId).toSet())
    }

    /** Only include explicit selections. A new collision since the preview must not become a duplicate. */
    suspend fun save(
        db: LedgerDatabase,
        original: ImportPreview,
        excluded: Set<String> = emptySet(),
        approved: Set<String> = emptySet()
    ): Int = applySelection(db, original, excluded, approved).added

    suspend fun applySelection(
        db: LedgerDatabase,
        original: ImportPreview,
        excluded: Set<String> = emptySet(),
        approved: Set<String> = emptySet()
    ): ImportCounts = db.withTransaction {
        val file = original.file
        requireNotNull(db.ledgerBookDao().getById(file.ledgerId))
        val selected = original.ready.mapTo(hashSetOf()) { it.uid }.apply { removeAll(excluded) }
        val current = preview(db, file)
        val rows = current.ready.filter { it.uid in selected || it.uid in approved } +
            current.possible.filter { it.uid in approved }
        rows.chunked(500).forEach { db.transactionDao().insertAll(it) }
        val requested = original.repairs.filter { it.from.uid !in excluded }.associateBy { it.from.uid }
        var filled = 0
        for (update in current.repairs) {
            if (requested[update.from.uid] != update) continue
            val updated = update.changed
            val rule = if (update.old.category == "其他")
                db.merchantRuleDao().category(file.ledgerId, updated.type, updated.merchant) else null
            val row = if (rule != null) updated.copy(category = rule, needsReview = false) else updated
            check(db.transactionDao().update(row) == 1)
            filled++
        }
        ImportCounts(rows.size, filled)
    }
}
