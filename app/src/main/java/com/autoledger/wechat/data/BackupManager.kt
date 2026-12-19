package com.autoledger.wechat.data

import androidx.room.withTransaction
import java.io.Writer
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

data class RestorePlan(
    val archive: Archive,
    val targets: Map<Long, LedgerBookEntity?>,
    val adoptDefault: Boolean,
    val newRows: List<TransactionEntity>
) {
    val skipped get() = archive.transactions.size - newRows.size
}

object BackupManager {
    private suspend fun snapshot(db: LedgerDatabase) = Archive(
        db.ledgerBookDao().getAllOnce(), db.transactionDao().getAllOnce(),
        db.merchantRuleDao().getAllOnce(), db.categoryBudgetDao().getAllOnce(),
        db.subscriptionDao().getAllOnce(), db.categoryDao().getAllOnce(), db.accountDao().getAllOnce()
    )

    suspend fun exportJson(db: LedgerDatabase): String =
        BackupCodec.encode(db.withTransaction { snapshot(db) })

    suspend fun preview(db: LedgerDatabase, file: Archive): RestorePlan =
        plan(db.withTransaction { snapshot(db) }, file)

    /** Numeric primary keys are local to one installation. Never REPLACE a row by its file ID. */
    fun plan(local: Archive, file: Archive): RestorePlan {
        val initial = local.books.singleOrNull()
        val emptyDefault = initial?.id == 1L && initial.name == "默认账本" && initial.budgetFen == 0L &&
            local.transactions.isEmpty() && local.budgets.isEmpty() && local.rules.isEmpty() &&
            local.subscriptions.isEmpty() && local.accounts.isEmpty() && file.books.none { it.uid == initial.uid }
        val existing = local.books.associateBy { it.uid }
        val targets = file.books.associate { book ->
            book.id to when {
                emptyDefault && book == file.books.first() -> initial
                book.uid in existing -> existing.getValue(book.uid)
                file.version == 2 -> local.books.find {
                    it.id == book.id && it.createdAt == book.createdAt && it.name == book.name
                }
                else -> null
            }
        }
        val ids = local.transactions.mapTo(mutableSetOf()) { it.uid }
        val keys = local.transactions.mapNotNullTo(mutableSetOf()) { tx -> tx.externalId?.let { tx.ledgerId to it } }
        val legacy = if (file.version == 2) local.transactions.associateBy { it.id } else emptyMap()
        val newRows = file.transactions.filter { row ->
            val book = targets[row.ledgerId]
            val prior = legacy[row.id]
            val migrated = prior != null && prior.ledgerId == book?.id && prior.timestamp == row.timestamp
            val external = row.externalId
            !migrated && ids.add(row.uid) && (external == null || keys.add((book?.id ?: -row.ledgerId) to external))
        }
        return RestorePlan(file, targets, emptyDefault, newRows)
    }

    suspend fun restore(db: LedgerDatabase, file: Archive): RestorePlan = db.withTransaction {
        // A notification may have arrived while the preview was displayed. Reconcile again under the write lock.
        val local = snapshot(db)
        val plan = plan(local, file)
        val books = db.ledgerBookDao()
        val names = local.books.mapTo(mutableSetOf()) { it.name }
        val ids = file.books.associate { book ->
            val target = plan.targets[book.id]
            val id = when {
                plan.adoptDefault && book == file.books.first() -> {
                    books.update(book.copy(id = 1))
                    1L
                }
                target == null -> {
                    var name = book.name
                    var number = 1
                    while (!names.add(name)) {
                        name = "${book.name}（导入${number++}）"
                    }
                    books.insert(book.copy(id = 0, name = name))
                }
                else -> target.id
            }
            book.id to id
        }
        val accounts = local.accounts.mapTo(mutableSetOf()) { it.ledgerId to it.key }
        for (account in file.accounts) {
            val id = ids.getValue(account.ledgerId)
            if (accounts.add(id to account.key)) db.accountDao().save(account.copy(ledgerId = id))
        }
        plan.newRows.chunked(500).forEach { batch ->
            db.transactionDao().insertAll(batch.map { it.copy(id = 0, ledgerId = ids.getValue(it.ledgerId)) })
        }
        val rules = local.rules.mapTo(mutableSetOf()) { Triple(it.ledgerId, it.direction, it.merchant) }
        for (rule in file.rules) {
            val id = ids.getValue(rule.ledgerId)
            if (rules.add(Triple(id, rule.direction, rule.merchant))) {
                db.merchantRuleDao().upsert(rule.copy(ledgerId = id))
            }
        }
        val limits = local.budgets.mapTo(mutableSetOf()) { it.ledgerId to it.category }
        for (limit in file.budgets) {
            val id = ids.getValue(limit.ledgerId)
            if (limits.add(id to limit.category)) db.categoryBudgetDao().upsert(limit.copy(ledgerId = id))
        }
        val subscriptions = local.subscriptions.mapTo(mutableSetOf()) { it.uid }
        for (sub in file.subscriptions) {
            val id = ids.getValue(sub.ledgerId)
            val migrated = file.version == 2 && local.subscriptions.any {
                it.id == sub.id && it.name == sub.name && it.amountFen == sub.amountFen
            }
            if (!migrated && subscriptions.add(sub.uid)) {
                db.subscriptionDao().insert(sub.copy(id = 0, ledgerId = id))
            }
        }
        db.categoryDao().insert(file.categories)
        plan
    }

    fun csvField(value: String): String {
        val dangerous = value.trimStart().firstOrNull() in listOf('=', '+', '-', '@', '＝', '＋', '－', '＠')
        val plain = if (dangerous) "'$value" else value
        return "\"" + plain.replace("\"", "\"\"") + "\""
    }

    suspend fun exportCsv(db: LedgerDatabase, writer: Writer) {
        val data = db.withTransaction { snapshot(db) }
        val books = data.books.associateBy { it.id }
        val accounts = data.accounts.associate { (it.ledgerId to it.key) to it.name }
        fun name(book: Long, key: String) = accounts[book to key] ?: Accounts.names[key].orEmpty()
        val format = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneId.systemDefault())
        writer.write("\uFEFF账本,时间,类型,分类,商户,金额,来源,备注,账户,转入账户\r\n")
        for (tx in data.transactions) {
            if (tx.pending) continue
            val fields = listOf(
                books.getValue(tx.ledgerId).name, format.format(Instant.ofEpochMilli(tx.timestamp)),
                TransactionType.labels.getValue(tx.type), tx.category, tx.merchant,
                Money.plain(tx.amountFen), TransactionSource.labels.getValue(tx.source), tx.note,
                name(tx.ledgerId, tx.accountId), tx.toAccountId?.let { name(tx.ledgerId, it) }.orEmpty()
            )
            writer.write(fields.joinToString(",", transform = ::csvField))
            writer.write("\r\n")
        }
    }
}
