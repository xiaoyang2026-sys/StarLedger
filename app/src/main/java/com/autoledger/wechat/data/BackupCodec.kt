package com.autoledger.wechat.data

import com.autoledger.wechat.parser.WeChatNotificationParser
import org.json.JSONArray
import org.json.JSONObject

data class Archive(
    val books: List<LedgerBookEntity>,
    val transactions: List<TransactionEntity>,
    val rules: List<MerchantRuleEntity> = emptyList(),
    val budgets: List<CategoryBudgetEntity> = emptyList(),
    val subscriptions: List<SubscriptionEntity> = emptyList(),
    val categories: List<CustomCategory> = emptyList(),
    val accounts: List<AccountEntity> = emptyList(),
    val version: Int = 3
)

object BackupCodec {
    private fun <T> List<T>.objects(encode: JSONObject.(T) -> Unit): JSONArray =
        JSONArray().also { array -> for (item in this) array.put(JSONObject().apply { encode(item) }) }

    fun encode(data: Archive): String = JSONObject().apply {
        put("version", 3)
        put("exportedAt", System.currentTimeMillis())
        put("ledgerBooks", data.books.objects {
            put("id", it.id)
            put("uid", it.uid)
            put("name", it.name)
            put("budgetFen", it.budgetFen)
            put("createdAt", it.createdAt)
        })
        put("transactions", data.transactions.objects {
            put("id", it.id)
            put("uid", it.uid)
            put("amountFen", it.amountFen)
            put("type", it.type)
            put("category", it.category)
            put("merchant", it.merchant)
            put("note", it.note)
            put("source", it.source)
            put("timestamp", it.timestamp)
            put("ledgerId", it.ledgerId)
            put("externalId", it.externalId)
            put("rawNotification", it.rawNotification)
            put("needsReview", it.needsReview)
            put("screenMatched", it.screenMatched)
            put("noticeId", it.noticeId)
            put("pending", it.pending)
            put("accountId", it.accountId)
            put("toAccountId", it.toAccountId)
        })
        put("merchantRules", data.rules.objects {
            put("ledgerId", it.ledgerId)
            put("direction", it.direction)
            put("merchant", it.merchant)
            put("category", it.category)
            put("updatedAt", it.updatedAt)
        })
        put("categoryBudgets", data.budgets.objects {
            put("ledgerId", it.ledgerId)
            put("category", it.category)
            put("limitFen", it.limitFen)
        })
        put("subscriptions", data.subscriptions.objects {
            put("id", it.id)
            put("uid", it.uid)
            put("ledgerId", it.ledgerId)
            put("name", it.name)
            put("amountFen", it.amountFen)
            put("billingDay", it.billingDay)
            put("category", it.category)
            put("enabled", it.enabled)
            put("accountId", it.accountId)
        })
        put("accounts", data.accounts.objects {
            put("ledgerId", it.ledgerId)
            put("key", it.key)
            put("name", it.name)
            put("kind", it.kind)
            put("openingFen", it.openingFen)
        })
        put("categories", data.categories.objects {
            put("name", it.name)
            put("direction", it.direction)
        })
    }.toString()

    private fun JSONObject.rows(name: String): List<JSONObject> {
        val array = getJSONArray(name)
        return List(array.length()) { array.getJSONObject(it) }
    }

    private fun JSONObject.text(name: String, max: Int = 512): String =
        (get(name) as String).also { require(it.isNotBlank() && it.length <= max) }

    private fun JSONObject.optional(name: String, max: Int = 4096): String? =
        if (isNull(name)) null else (get(name) as String).also { require(it.length <= max) }

    private fun JSONObject.integer(name: String, min: Long = 1, max: Long = Long.MAX_VALUE): Long =
        (get(name) as Number).toString().toBigDecimal().longValueExact().also { require(it in min..max) }

    private fun JSONObject.direction() = text("direction").also {
        require(it == TransactionType.INCOME || it == TransactionType.EXPENSE)
    }

    fun decode(content: String): Archive {
        val root = JSONObject(content.removePrefix("\uFEFF"))
        val version = root.integer("version", 2, 3).toInt()
        val old = version == 2
        fun JSONObject.money(field: String, legacy: String, min: Long = 1L): Long {
            if (!old) return integer(field, min, Money.MAX_FEN)
            val numeric = (get(legacy) as Number).toString().toBigDecimal()
            return requireNotNull(Money.fromYuan(numeric)).also { require(it >= min) }
        }

        val books = root.rows("ledgerBooks").map {
            val id = it.integer("id")
            val created = it.integer("createdAt", 0)
            LedgerBookEntity(
                id = id, name = it.text("name"), budgetFen = it.money("budgetFen", "monthlyBudget", 0),
                createdAt = created, uid = if (old) "legacy-book-$id-$created" else it.text("uid", 128)
            )
        }
        require(books.isNotEmpty() && books.distinctBy { it.uid }.size == books.size)
        val bookIds = books.map { it.id }.toSet()
        require(bookIds.size == books.size)
        fun JSONObject.ledger() = integer("ledgerId").also { require(it in bookIds) }

        val accounts = if (old) emptyList() else root.rows("accounts").map {
            AccountEntity(
                it.ledger(), it.text("key", 128), it.text("name"), it.text("kind").also { kind ->
                    require(kind in Accounts.names)
                }, it.integer("openingFen", -Money.MAX_FEN, Money.MAX_FEN)
            )
        }
        val keys = accounts.map { it.ledgerId to it.key }.toSet()
        require(keys.size == accounts.size)
        fun known(book: Long, key: String) = key in Accounts.names || (book to key) in keys
        val transactions = root.rows("transactions").map {
            val id = it.integer("id")
            val time = it.integer("timestamp", 0, 253402300799999L)
            val book = it.ledger()
            TransactionEntity(
                id = id, uid = if (old) "legacy-tx-$book-$id-$time" else it.text("uid", 128),
                ledgerId = book, timestamp = time, amountFen = it.money("amountFen", "amount"),
                type = it.text("type").also { type -> require(type in TransactionType.labels) },
                category = it.text("category"), merchant = it.text("merchant"),
                note = it.optional("note", 16384).orEmpty(),
                source = it.text("source").also { source -> require(source in TransactionSource.labels) },
                rawNotification = it.optional("rawNotification", 65536),
                externalId = it.optional("externalId"), noticeId = it.optional("noticeId"),
                needsReview = it.optBoolean("needsReview"), screenMatched = it.optBoolean("screenMatched"),
                pending = it.optBoolean("pending"),
                accountId = if (old) {
                    if (it.getString("source") == TransactionSource.WECHAT_AUTO) Accounts.WECHAT else Accounts.OTHER
                } else it.text("accountId", 128),
                toAccountId = it.optional("toAccountId", 128)
            ).also { row ->
                require(known(book, row.accountId))
                val target = row.toAccountId
                if (row.type == TransactionType.TRANSFER) {
                    require(target != null && target != row.accountId && known(book, target))
                } else require(target == null)
            }
        }
        require(transactions.distinctBy { it.uid }.size == transactions.size)
        require(transactions.distinctBy { it.id }.size == transactions.size)
        val categories = if (old) {
            listOf(TransactionType.EXPENSE to "customExpenseCategories", TransactionType.INCOME to "customIncomeCategories")
                .flatMap { (direction, key) ->
                    val array = root.getJSONArray(key)
                    List(array.length()) { index ->
                        CustomCategory(direction, array.getString(index).also { require(it.isNotBlank() && it.length <= 512) })
                    }
                }
        } else root.rows("categories").map { CustomCategory(it.direction(), it.text("name")) }
        val legacyRules = root.rows("merchantRules")
        val rules = legacyRules.flatMap {
            val category = it.text("category")
            val direction = if (old) {
                if (category in WeChatNotificationParser.INCOME_CATEGORIES &&
                    category !in WeChatNotificationParser.EXPENSE_CATEGORIES) TransactionType.INCOME
                else TransactionType.EXPENSE
            } else it.direction()
            (if (old) bookIds else listOf(it.ledger())).map { book ->
                MerchantRuleEntity(book, direction, it.text("merchant"), category, it.integer("updatedAt", 0))
            }
        }
        val budgets = root.rows("categoryBudgets").mapNotNull {
            // v2 did not remove caps when a book was deleted.
            if (old && it.integer("ledgerId") !in bookIds) return@mapNotNull null
            CategoryBudgetEntity(it.ledger(), it.text("category"), it.money("limitFen", "limitAmount"))
        }
        val subscriptions = root.rows("subscriptions").map {
            val id = it.integer("id")
            val name = it.text("name")
            SubscriptionEntity(
                id, if (old) books.first().id else it.ledger(), name, it.money("amountFen", "amount"),
                it.integer("billingDay", 1, 31).toInt(), it.text("category"), it.getBoolean("enabled"),
                if (old) Accounts.BANK else it.text("accountId", 128),
                if (old) "legacy-sub-$id-${books.first().createdAt}" else it.text("uid", 128)
            )
        }
        require(subscriptions.all { known(it.ledgerId, it.accountId) })
        require(subscriptions.distinctBy { it.uid }.size == subscriptions.size)
        return Archive(books, transactions, rules, budgets, subscriptions, categories, accounts, version)
    }
}
