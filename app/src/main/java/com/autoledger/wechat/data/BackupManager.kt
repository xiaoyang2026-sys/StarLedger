package com.autoledger.wechat.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

object BackupManager {

    suspend fun exportJson(context: Context): String {
        val db = LedgerDatabase.getInstance(context)
        val root = JSONObject()
        root.put("version", 2)
        root.put("exportedAt", System.currentTimeMillis())

        val booksArr = JSONArray()
        db.ledgerBookDao().getAllOnce().forEach { b ->
            booksArr.put(
                JSONObject().apply {
                    put("id", b.id)
                    put("name", b.name)
                    put("monthlyBudget", b.monthlyBudget)
                    put("createdAt", b.createdAt)
                }
            )
        }
        root.put("ledgerBooks", booksArr)

        val txArr = JSONArray()
        db.transactionDao().getAllOnce().forEach { tx ->
            txArr.put(
                JSONObject().apply {
                    put("id", tx.id)
                    put("amount", tx.amount)
                    put("type", tx.type)
                    put("category", tx.category)
                    put("merchant", tx.merchant)
                    put("note", tx.note)
                    put("source", tx.source)
                    put("rawNotification", tx.rawNotification ?: JSONObject.NULL)
                    put("timestamp", tx.timestamp)
                    put("ledgerId", tx.ledgerId)
                }
            )
        }
        root.put("transactions", txArr)

        val rulesArr = JSONArray()
        db.merchantRuleDao().getAllOnce().forEach { r ->
            rulesArr.put(
                JSONObject().apply {
                    put("merchant", r.merchant)
                    put("category", r.category)
                    put("updatedAt", r.updatedAt)
                }
            )
        }
        root.put("merchantRules", rulesArr)

        val catBudgetsArr = JSONArray()
        db.categoryBudgetDao().getAllOnce().forEach { cb ->
            catBudgetsArr.put(
                JSONObject().apply {
                    put("ledgerId", cb.ledgerId)
                    put("category", cb.category)
                    put("limitAmount", cb.limitAmount)
                }
            )
        }
        root.put("categoryBudgets", catBudgetsArr)

        val subsArr = JSONArray()
        db.subscriptionDao().getAllOnce().forEach { s ->
            subsArr.put(
                JSONObject().apply {
                    put("id", s.id)
                    put("name", s.name)
                    put("amount", s.amount)
                    put("billingDay", s.billingDay)
                    put("category", s.category)
                    put("enabled", s.enabled)
                }
            )
        }
        root.put("subscriptions", subsArr)

        root.put("customExpenseCategories", JSONArray(AppPrefs.getCustomExpenseCategories(context)))
        root.put("customIncomeCategories", JSONArray(AppPrefs.getCustomIncomeCategories(context)))

        return root.toString(2)
    }

    suspend fun importJson(context: Context, jsonText: String): Int {
        val db = LedgerDatabase.getInstance(context)
        val root = JSONObject(jsonText)

        root.optJSONArray("ledgerBooks")?.let { arr ->
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                db.ledgerBookDao().insert(
                    LedgerBookEntity(
                        id = obj.optLong("id", 0L),
                        name = obj.optString("name", "默认账本"),
                        monthlyBudget = obj.optDouble("monthlyBudget", 0.0),
                        createdAt = obj.optLong("createdAt", System.currentTimeMillis())
                    )
                )
            }
        }

        var importedTxCount = 0
        root.optJSONArray("transactions")?.let { arr ->
            val list = mutableListOf<TransactionEntity>()
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                list.add(
                    TransactionEntity(
                        id = obj.optLong("id", 0L),
                        amount = obj.optDouble("amount", 0.0),
                        type = obj.optString("type", TransactionType.EXPENSE),
                        category = obj.optString("category", "其他"),
                        merchant = obj.optString("merchant", "微信支付"),
                        note = obj.optString("note", ""),
                        source = obj.optString("source", TransactionSource.MANUAL),
                        rawNotification = if (obj.isNull("rawNotification")) null else obj.optString("rawNotification"),
                        timestamp = obj.optLong("timestamp", System.currentTimeMillis()),
                        ledgerId = obj.optLong("ledgerId", 1L)
                    )
                )
            }
            if (list.isNotEmpty()) {
                db.transactionDao().insertAll(list)
                importedTxCount = list.size
            }
        }

        root.optJSONArray("merchantRules")?.let { arr ->
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val merchant = obj.optString("merchant")
                val category = obj.optString("category")
                if (merchant.isNotBlank() && category.isNotBlank()) {
                    db.merchantRuleDao().upsert(
                        MerchantRuleEntity(
                            merchant = merchant,
                            category = category,
                            updatedAt = obj.optLong("updatedAt", System.currentTimeMillis())
                        )
                    )
                }
            }
        }

        root.optJSONArray("categoryBudgets")?.let { arr ->
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                db.categoryBudgetDao().upsert(
                    CategoryBudgetEntity(
                        ledgerId = obj.optLong("ledgerId", 1L),
                        category = obj.optString("category", "其他"),
                        limitAmount = obj.optDouble("limitAmount", 0.0)
                    )
                )
            }
        }

        root.optJSONArray("subscriptions")?.let { arr ->
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                db.subscriptionDao().insert(
                    SubscriptionEntity(
                        id = obj.optLong("id", 0L),
                        name = obj.optString("name", "订阅"),
                        amount = obj.optDouble("amount", 0.0),
                        billingDay = obj.optInt("billingDay", 1).coerceIn(1, 31),
                        category = obj.optString("category", "水电通讯"),
                        enabled = obj.optBoolean("enabled", true)
                    )
                )
            }
        }

        root.optJSONArray("customExpenseCategories")?.let { arr ->
            val cats = (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { s -> s.isNotBlank() } }
            if (cats.isNotEmpty()) AppPrefs.setCustomExpenseCategories(context, cats)
        }
        root.optJSONArray("customIncomeCategories")?.let { arr ->
            val cats = (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { s -> s.isNotBlank() } }
            if (cats.isNotEmpty()) AppPrefs.setCustomIncomeCategories(context, cats)
        }

        return importedTxCount
    }
}
