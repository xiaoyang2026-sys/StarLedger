package com.autoledger.wechat.data

import android.content.Context
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.autoledger.wechat.parser.WeChatNotificationParser

/** Room wraps this upgrade in one transaction, including recovery of orphaned v2 rows. */
class Migration2To3(private val context: Context) : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("INSERT OR IGNORE INTO ledger_books VALUES (1, '默认账本', 0, 0)")
        db.execSQL(
            """INSERT OR IGNORE INTO ledger_books(id, name, monthlyBudget, createdAt)
               SELECT ledgerId, '找回的账本 ' || ledgerId, 0, 0 FROM transactions"""
        )
        db.execSQL("ALTER TABLE ledger_books RENAME TO old_books")
        db.execSQL(
            """CREATE TABLE ledger_books (
                id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                name TEXT NOT NULL, budgetFen INTEGER NOT NULL,
                createdAt INTEGER NOT NULL, uid TEXT NOT NULL
            )"""
        )
        db.execSQL(
            """INSERT INTO ledger_books SELECT id, name,
                CAST(round(monthlyBudget * 100) AS INTEGER), createdAt, lower(hex(randomblob(16)))
                FROM old_books"""
        )
        db.execSQL("CREATE UNIQUE INDEX index_ledger_books_uid ON ledger_books(uid)")
        db.execSQL("DROP TABLE old_books")
        db.execSQL("ALTER TABLE transactions RENAME TO old_transactions")
        db.execSQL(
            """CREATE TABLE transactions (
                id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, uid TEXT NOT NULL,
                amountFen INTEGER NOT NULL, type TEXT NOT NULL, category TEXT NOT NULL,
                merchant TEXT NOT NULL, note TEXT NOT NULL, source TEXT NOT NULL,
                rawNotification TEXT, timestamp INTEGER NOT NULL, ledgerId INTEGER NOT NULL,
                externalId TEXT, noticeId TEXT, screenMatched INTEGER NOT NULL,
                needsReview INTEGER NOT NULL, pending INTEGER NOT NULL,
                accountId TEXT NOT NULL, toAccountId TEXT,
                FOREIGN KEY(ledgerId) REFERENCES ledger_books(id) ON DELETE CASCADE
            )"""
        )
        db.execSQL(
            """INSERT INTO transactions SELECT id, lower(hex(randomblob(16))),
                CAST(round(amount * 100) AS INTEGER), type, category, merchant, note, source,
                rawNotification, timestamp, ledgerId, NULL, NULL, 0,
                CASE WHEN source='WECHAT_AUTO' AND category='其他' THEN 1 ELSE 0 END,
                0, CASE WHEN source='WECHAT_AUTO' THEN 'wechat' ELSE 'other' END, NULL
                FROM old_transactions"""
        )
        db.execSQL("DROP TABLE old_transactions")
        db.execSQL("CREATE INDEX index_transactions_ledgerId_timestamp ON transactions(ledgerId,timestamp)")
        db.execSQL("CREATE UNIQUE INDEX index_transactions_uid ON transactions(uid)")
        db.execSQL("CREATE UNIQUE INDEX index_transactions_ledgerId_externalId ON transactions(ledgerId,externalId)")

        db.execSQL(
            """CREATE TABLE accounts (
                ledgerId INTEGER NOT NULL, `key` TEXT NOT NULL, name TEXT NOT NULL,
                kind TEXT NOT NULL, openingFen INTEGER NOT NULL, PRIMARY KEY(ledgerId,`key`),
                FOREIGN KEY(ledgerId) REFERENCES ledger_books(id) ON DELETE CASCADE
            )"""
        )
        db.execSQL("ALTER TABLE category_budgets RENAME TO old_budgets")
        db.execSQL(
            """CREATE TABLE category_budgets (
                ledgerId INTEGER NOT NULL, category TEXT NOT NULL, limitFen INTEGER NOT NULL,
                PRIMARY KEY(ledgerId, category),
                FOREIGN KEY(ledgerId) REFERENCES ledger_books(id) ON DELETE CASCADE
            )"""
        )
        db.execSQL(
            """INSERT INTO category_budgets SELECT ledgerId, category,
                CAST(round(limitAmount * 100) AS INTEGER) FROM old_budgets
                WHERE ledgerId IN (SELECT id FROM ledger_books)"""
        )
        db.execSQL("DROP TABLE old_budgets")
        db.execSQL(
            """CREATE TABLE custom_categories (
                direction TEXT NOT NULL, name TEXT NOT NULL, PRIMARY KEY(direction, name)
            )"""
        )
        val custom = mapOf(
            TransactionType.EXPENSE to AppPrefs.getCustomExpenseCategories(context),
            TransactionType.INCOME to AppPrefs.getCustomIncomeCategories(context)
        )
        for ((direction, names) in custom) {
            for (name in names) {
                db.execSQL("INSERT OR IGNORE INTO custom_categories VALUES (?, ?)", arrayOf(direction, name))
            }
        }

        db.execSQL("ALTER TABLE merchant_rules RENAME TO old_rules")
        db.execSQL(
            """CREATE TABLE merchant_rules (
                ledgerId INTEGER NOT NULL, direction TEXT NOT NULL, merchant TEXT NOT NULL,
                category TEXT NOT NULL, updatedAt INTEGER NOT NULL,
                PRIMARY KEY(ledgerId, direction, merchant),
                FOREIGN KEY(ledgerId) REFERENCES ledger_books(id) ON DELETE CASCADE
            )"""
        )
        val incomeOnly = (WeChatNotificationParser.INCOME_CATEGORIES + custom.getValue(TransactionType.INCOME)) -
            (WeChatNotificationParser.EXPENSE_CATEGORIES + custom.getValue(TransactionType.EXPENSE)).toSet()
        db.query("SELECT merchant,category,updatedAt FROM old_rules").use { rows ->
            while (rows.moveToNext()) {
                val category = rows.getString(1)
                val direction = if (category in incomeOnly) TransactionType.INCOME else TransactionType.EXPENSE
                db.execSQL(
                    "INSERT INTO merchant_rules SELECT id, ?, ?, ?, ? FROM ledger_books",
                    arrayOf(direction, rows.getString(0), category, rows.getLong(2))
                )
            }
        }
        db.execSQL("DROP TABLE old_rules")

        // A formerly global subscription must have exactly one owner after the upgrade.
        db.execSQL("ALTER TABLE subscriptions RENAME TO old_subscriptions")
        db.execSQL(
            """CREATE TABLE subscriptions (
                id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, ledgerId INTEGER NOT NULL,
                name TEXT NOT NULL, amountFen INTEGER NOT NULL, billingDay INTEGER NOT NULL,
                category TEXT NOT NULL, enabled INTEGER NOT NULL, accountId TEXT NOT NULL, uid TEXT NOT NULL,
                FOREIGN KEY(ledgerId) REFERENCES ledger_books(id) ON DELETE CASCADE
            )"""
        )
        db.execSQL(
            """INSERT INTO subscriptions SELECT id,
                COALESCE((SELECT id FROM ledger_books WHERE id = ?), 1), name,
                CAST(round(amount * 100) AS INTEGER), billingDay, category, enabled, 'bank',
                lower(hex(randomblob(16))) FROM old_subscriptions""",
            arrayOf(AppPrefs.getActiveLedgerId(context))
        )
        db.execSQL("CREATE INDEX index_subscriptions_ledgerId ON subscriptions(ledgerId)")
        db.execSQL("CREATE UNIQUE INDEX index_subscriptions_uid ON subscriptions(uid)")
        db.execSQL("DROP TABLE old_subscriptions")
    }
}
