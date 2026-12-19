package com.autoledger.wechat.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        TransactionEntity::class,
        LedgerBookEntity::class,
        MerchantRuleEntity::class,
        CategoryBudgetEntity::class,
        SubscriptionEntity::class,
        CustomCategory::class,
        AccountEntity::class
    ],
    version = 3,
    exportSchema = false
)
abstract class LedgerDatabase : RoomDatabase() {
    abstract fun transactionDao(): TransactionDao
    abstract fun ledgerBookDao(): LedgerBookDao
    abstract fun merchantRuleDao(): MerchantRuleDao
    abstract fun categoryBudgetDao(): CategoryBudgetDao
    abstract fun subscriptionDao(): SubscriptionDao
    abstract fun accountDao(): AccountDao
    abstract fun categoryDao(): CategoryDao

    companion object {
        @Volatile
        private var INSTANCE: LedgerDatabase? = null

        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE transactions ADD COLUMN ledgerId INTEGER NOT NULL DEFAULT 1"
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS ledger_books (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        name TEXT NOT NULL,
                        monthlyBudget REAL NOT NULL DEFAULT 0.0,
                        createdAt INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "INSERT OR IGNORE INTO ledger_books (id, name, monthlyBudget, createdAt) VALUES (1, '默认账本', 0.0, 0)"
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS merchant_rules (
                        merchant TEXT NOT NULL PRIMARY KEY,
                        category TEXT NOT NULL,
                        updatedAt INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS category_budgets (
                        ledgerId INTEGER NOT NULL,
                        category TEXT NOT NULL,
                        limitAmount REAL NOT NULL,
                        PRIMARY KEY(ledgerId, category)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS subscriptions (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        name TEXT NOT NULL,
                        amount REAL NOT NULL,
                        billingDay INTEGER NOT NULL,
                        category TEXT NOT NULL,
                        enabled INTEGER NOT NULL DEFAULT 1
                    )
                    """.trimIndent()
                )
            }
        }

        fun getInstance(context: Context): LedgerDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    LedgerDatabase::class.java,
                    "wechat_auto_ledger.db"
                )
                    .addMigrations(MIGRATION_1_2, Migration2To3(context.applicationContext))
                    .addCallback(object : Callback() {
                        override fun onCreate(db: SupportSQLiteDatabase) {
                            super.onCreate(db)
                            db.execSQL(
                                "INSERT OR IGNORE INTO ledger_books (id, name, budgetFen, createdAt, uid) VALUES (1, '默认账本', 0, ${System.currentTimeMillis()}, lower(hex(randomblob(16))))"
                            )
                        }
                    })
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
