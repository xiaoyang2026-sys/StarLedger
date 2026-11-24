package com.autoledger.wechat.data

import android.content.Context
import com.autoledger.wechat.parser.WeChatNotificationParser

object ThemeMode {
    const val SYSTEM = "SYSTEM"
    const val LIGHT = "LIGHT"
    const val DARK = "DARK"
}

object AppPrefs {
    private const val PREFS_NAME = "ledger_prefs"
    private const val KEY_ACTIVE_LEDGER_ID = "active_ledger_id"
    private const val KEY_THEME_MODE = "theme_mode"
    private const val KEY_BIOMETRIC_LOCK = "biometric_lock"
    private const val KEY_CUSTOM_EXPENSE_CATS = "custom_expense_cats"
    private const val KEY_CUSTOM_INCOME_CATS = "custom_income_cats"
    private const val KEY_LEGACY_MONTHLY_BUDGET = "monthly_budget"
    private const val KEY_LEGACY_MIGRATED = "legacy_budget_migrated"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun getActiveLedgerId(context: Context): Long =
        prefs(context).getLong(KEY_ACTIVE_LEDGER_ID, 1L)

    fun setActiveLedgerId(context: Context, ledgerId: Long) {
        prefs(context).edit().putLong(KEY_ACTIVE_LEDGER_ID, ledgerId).apply()
    }

    fun getThemeMode(context: Context): String =
        prefs(context).getString(KEY_THEME_MODE, ThemeMode.SYSTEM) ?: ThemeMode.SYSTEM

    fun setThemeMode(context: Context, mode: String) {
        prefs(context).edit().putString(KEY_THEME_MODE, mode).apply()
    }

    fun isBiometricLockEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_BIOMETRIC_LOCK, false)

    fun setBiometricLockEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_BIOMETRIC_LOCK, enabled).apply()
    }

    fun getCustomExpenseCategories(context: Context): List<String> {
        val raw = prefs(context).getString(KEY_CUSTOM_EXPENSE_CATS, "").orEmpty()
        return raw.split("|").map { it.trim() }.filter { it.isNotEmpty() }
    }

    fun setCustomExpenseCategories(context: Context, categories: List<String>) {
        prefs(context).edit()
            .putString(KEY_CUSTOM_EXPENSE_CATS, categories.distinct().joinToString("|"))
            .apply()
    }

    fun getCustomIncomeCategories(context: Context): List<String> {
        val raw = prefs(context).getString(KEY_CUSTOM_INCOME_CATS, "").orEmpty()
        return raw.split("|").map { it.trim() }.filter { it.isNotEmpty() }
    }

    fun setCustomIncomeCategories(context: Context, categories: List<String>) {
        prefs(context).edit()
            .putString(KEY_CUSTOM_INCOME_CATS, categories.distinct().joinToString("|"))
            .apply()
    }

    fun getAllExpenseCategories(context: Context): List<String> =
        (WeChatNotificationParser.EXPENSE_CATEGORIES + getCustomExpenseCategories(context)).distinct()

    fun getAllIncomeCategories(context: Context): List<String> =
        (WeChatNotificationParser.INCOME_CATEGORIES + getCustomIncomeCategories(context)).distinct()

    fun consumeLegacyBudget(context: Context): Double? {
        val p = prefs(context)
        if (p.getBoolean(KEY_LEGACY_MIGRATED, false)) return null
        val legacy = p.getFloat(KEY_LEGACY_MONTHLY_BUDGET, 0f).toDouble()
        p.edit().putBoolean(KEY_LEGACY_MIGRATED, true).apply()
        return if (legacy > 0.0) legacy else null
    }
}
