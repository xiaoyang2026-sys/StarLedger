package com.autoledger.wechat.data

import android.content.Context
import kotlin.math.roundToLong

object ThemeMode {
    const val SYSTEM = "SYSTEM"
    const val LIGHT = "LIGHT"
    const val DARK = "DARK"
}

object AppPrefs {
    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences("ledger_prefs", Context.MODE_PRIVATE)

    fun getActiveLedgerId(context: Context) = prefs(context).getLong("active_ledger_id", 1L)

    fun setActiveLedgerId(context: Context, ledgerId: Long) {
        prefs(context).edit().putLong("active_ledger_id", ledgerId).apply()
    }

    fun getThemeMode(context: Context) =
        prefs(context).getString("theme_mode", ThemeMode.SYSTEM) ?: ThemeMode.SYSTEM

    fun setThemeMode(context: Context, mode: String) {
        prefs(context).edit().putString("theme_mode", mode).apply()
    }

    fun isBiometricLockEnabled(context: Context) = prefs(context).getBoolean("biometric_lock", false)

    fun setBiometricLockEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean("biometric_lock", enabled).apply()
    }

    fun hideAmounts(context: Context) = prefs(context).getBoolean("hide_amounts", false)

    fun setHideAmounts(context: Context, hide: Boolean) {
        prefs(context).edit().putBoolean("hide_amounts", hide).apply()
    }

    fun isPrivate(context: Context) = isBiometricLockEnabled(context) || hideAmounts(context)

    fun packetReminder(context: Context) = prefs(context).getBoolean("incoming_packet_reminders", true)

    fun setPacketReminder(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean("incoming_packet_reminders", enabled).apply()
    }

    fun automationEnabled(context: Context) = prefs(context).getBoolean("automation_enabled", true)

    fun setAutomationEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean("automation_enabled", enabled).apply()
    }

    fun sources(context: Context): Set<String> =
        prefs(context).getStringSet("payment_sources", setOf("com.tencent.mm")).orEmpty().toSet()

    fun setSources(context: Context, sources: Set<String>) {
        prefs(context).edit().putStringSet("payment_sources", sources.toSet()).apply()
    }

    // Only used to import the previous versions' preferences into Room.
    private fun legacyCategories(context: Context, key: String): List<String> =
        prefs(context).getString(key, "").orEmpty().split("|").map(String::trim).filter(String::isNotEmpty)

    fun getCustomExpenseCategories(context: Context) = legacyCategories(context, "custom_expense_cats")
    fun getCustomIncomeCategories(context: Context) = legacyCategories(context, "custom_income_cats")

    fun legacyBudgetFen(context: Context): Long {
        val preferences = prefs(context)
        if (preferences.getBoolean("legacy_budget_migrated", false)) return 0
        return (preferences.getFloat("monthly_budget", 0f).toDouble() * 100).roundToLong()
    }

    fun markBudgetMigrated(context: Context) {
        prefs(context).edit().putBoolean("legacy_budget_migrated", true).apply()
    }
}
