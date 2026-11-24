package com.autoledger.wechat.ui

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.autoledger.wechat.data.LedgerDatabase
import com.autoledger.wechat.data.TransactionEntity
import com.autoledger.wechat.data.TransactionSource
import com.autoledger.wechat.data.TransactionType
import com.autoledger.wechat.service.WeChatNotificationListenerService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

data class MonthKey(val year: Int, val month: Int) { // month: 1..12
    fun previous(): MonthKey = if (month == 1) MonthKey(year - 1, 12) else MonthKey(year, month - 1)
    fun next(): MonthKey = if (month == 12) MonthKey(year + 1, 1) else MonthKey(year, month + 1)
    fun label(): String = "${year}年${month}月"

    fun daysInMonth(): Int {
        val cal = Calendar.getInstance().apply {
            set(Calendar.YEAR, year)
            set(Calendar.MONTH, month - 1)
            set(Calendar.DAY_OF_MONTH, 1)
        }
        return cal.getActualMaximum(Calendar.DAY_OF_MONTH)
    }

    fun rangeMillis(): Pair<Long, Long> {
        val cal = Calendar.getInstance().apply {
            set(Calendar.YEAR, year)
            set(Calendar.MONTH, month - 1)
            set(Calendar.DAY_OF_MONTH, 1)
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val start = cal.timeInMillis
        cal.add(Calendar.MONTH, 1)
        val end = cal.timeInMillis
        return start to end
    }
}

data class CategoryStat(
    val category: String,
    val amount: Double,
    val ratio: Float,
    val count: Int
)

data class DailyExpensePoint(
    val dayOfMonth: Int,
    val amount: Double,
    val count: Int
)

data class MonthlyUiState(
    val month: MonthKey,
    val transactions: List<TransactionEntity>,
    val filteredTransactions: List<TransactionEntity>,
    val searchQuery: String,
    val totalExpense: Double,
    val totalIncome: Double,
    val monthlyBudget: Double,
    val remainingBudget: Double,
    val remainingDaysInMonth: Int,
    val expenseStats: List<CategoryStat>,
    val dailyExpenses: List<DailyExpensePoint>
)

@OptIn(ExperimentalCoroutinesApi::class)
class LedgerViewModel(application: Application) : AndroidViewModel(application) {

    private val dao = LedgerDatabase.getInstance(application).transactionDao()
    private val prefs = application.getSharedPreferences("ledger_prefs", Context.MODE_PRIVATE)

    private val _selectedMonth = MutableStateFlow(currentMonthKey())
    val selectedMonth: StateFlow<MonthKey> = _selectedMonth.asStateFlow()

    private val _monthlyBudget = MutableStateFlow(
        prefs.getFloat(KEY_MONTHLY_BUDGET, 0f).toDouble()
    )
    val monthlyBudget: StateFlow<Double> = _monthlyBudget.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _editingTransaction = MutableStateFlow<TransactionEntity?>(null)
    val editingTransaction: StateFlow<TransactionEntity?> = _editingTransaction.asStateFlow()

    private val _isCreatingNew = MutableStateFlow(false)
    val isCreatingNew: StateFlow<Boolean> = _isCreatingNew.asStateFlow()

    private val monthTransactionsFlow = _selectedMonth.flatMapLatest { monthKey ->
        val (start, end) = monthKey.rangeMillis()
        dao.observeByRange(start, end)
    }

    val monthlyState: StateFlow<MonthlyUiState> = combine(
        _selectedMonth,
        monthTransactionsFlow,
        _monthlyBudget,
        _searchQuery
    ) { monthKey, list, budget, query ->
        val expenseList = list.filter { it.type == TransactionType.EXPENSE }
        val totalExpense = expenseList.sumOf { it.amount }
        val totalIncome = list.filter { it.type == TransactionType.INCOME }.sumOf { it.amount }

        val stats = expenseList
            .groupBy { it.category }
            .map { (cat, items) ->
                val sum = items.sumOf { it.amount }
                CategoryStat(
                    category = cat,
                    amount = sum,
                    ratio = if (totalExpense > 0) (sum / totalExpense).toFloat() else 0f,
                    count = items.size
                )
            }
            .sortedByDescending { it.amount }

        val daysCount = monthKey.daysInMonth()
        val cal = Calendar.getInstance()
        val dayBuckets = Array(daysCount + 1) { 0.0 to 0 }
        for (tx in expenseList) {
            cal.timeInMillis = tx.timestamp
            val day = cal.get(Calendar.DAY_OF_MONTH)
            if (day in 1..daysCount) {
                val (prevSum, prevCnt) = dayBuckets[day]
                dayBuckets[day] = (prevSum + tx.amount) to (prevCnt + 1)
            }
        }
        val dailyExpenses = (1..daysCount).map { day ->
            DailyExpensePoint(
                dayOfMonth = day,
                amount = dayBuckets[day].first,
                count = dayBuckets[day].second
            )
        }

        val q = query.trim().lowercase()
        val filtered = if (q.isEmpty()) {
            list
        } else {
            list.filter { tx ->
                tx.merchant.lowercase().contains(q) ||
                    tx.category.lowercase().contains(q) ||
                    tx.note.lowercase().contains(q)
            }
        }

        val nowCal = Calendar.getInstance()
        val isCurrentMonth = nowCal.get(Calendar.YEAR) == monthKey.year &&
            (nowCal.get(Calendar.MONTH) + 1) == monthKey.month
        val remainingDays = if (isCurrentMonth) {
            (daysCount - nowCal.get(Calendar.DAY_OF_MONTH) + 1).coerceAtLeast(1)
        } else {
            daysCount
        }

        MonthlyUiState(
            month = monthKey,
            transactions = list,
            filteredTransactions = filtered,
            searchQuery = query,
            totalExpense = totalExpense,
            totalIncome = totalIncome,
            monthlyBudget = budget,
            remainingBudget = budget - totalExpense,
            remainingDaysInMonth = remainingDays,
            expenseStats = stats,
            dailyExpenses = dailyExpenses
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = MonthlyUiState(
            month = currentMonthKey(),
            transactions = emptyList(),
            filteredTransactions = emptyList(),
            searchQuery = "",
            totalExpense = 0.0,
            totalIncome = 0.0,
            monthlyBudget = _monthlyBudget.value,
            remainingBudget = _monthlyBudget.value,
            remainingDaysInMonth = 1,
            expenseStats = emptyList(),
            dailyExpenses = emptyList()
        )
    )

    fun setMonthlyBudget(amount: Double) {
        val safe = amount.coerceAtLeast(0.0)
        prefs.edit().putFloat(KEY_MONTHLY_BUDGET, safe.toFloat()).apply()
        _monthlyBudget.value = safe
    }

    fun updateSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun previousMonth() {
        _selectedMonth.value = _selectedMonth.value.previous()
    }

    fun nextMonth() {
        _selectedMonth.value = _selectedMonth.value.next()
    }

    fun openCreateSheet() {
        _editingTransaction.value = null
        _isCreatingNew.value = true
    }

    fun openEditSheet(transaction: TransactionEntity) {
        _isCreatingNew.value = false
        _editingTransaction.value = transaction
    }

    fun openEditById(id: Long) {
        if (id <= 0L) return
        viewModelScope.launch(Dispatchers.IO) {
            val found = dao.getById(id) ?: return@launch
            val cal = Calendar.getInstance().apply { timeInMillis = found.timestamp }
            _selectedMonth.value = MonthKey(cal.get(Calendar.YEAR), cal.get(Calendar.MONTH) + 1)
            _isCreatingNew.value = false
            _editingTransaction.value = found
        }
    }

    fun dismissSheet() {
        _isCreatingNew.value = false
        _editingTransaction.value = null
    }

    fun saveTransaction(
        existing: TransactionEntity?,
        amount: Double,
        type: String,
        category: String,
        merchant: String,
        note: String
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            if (existing == null) {
                dao.insert(
                    TransactionEntity(
                        amount = amount,
                        type = type,
                        category = category,
                        merchant = merchant.ifBlank { if (type == TransactionType.INCOME) "手动收入" else "手动支出" },
                        note = note.trim(),
                        source = TransactionSource.MANUAL,
                        timestamp = System.currentTimeMillis()
                    )
                )
            } else {
                dao.update(
                    existing.copy(
                        amount = amount,
                        type = type,
                        category = category,
                        merchant = merchant.ifBlank { existing.merchant },
                        note = note.trim()
                    )
                )
            }
        }
        dismissSheet()
    }

    fun deleteTransaction(transaction: TransactionEntity) {
        viewModelScope.launch(Dispatchers.IO) {
            dao.delete(transaction)
        }
        dismissSheet()
    }

    fun simulateWeChatPayment(onResult: (String) -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            val samples = listOf(
                "微信支付" to "微信支付凭证：向瑞幸咖啡付款15.90元",
                "微信支付" to "微信支付凭证：向美团外卖付款32.50元",
                "微信支付" to "微信支付凭证：向滴滴出行付款24.00元",
                "微信收款助手" to "收款到账66.60元"
            )
            val (title, text) = samples.random()
            val saved = WeChatNotificationListenerService.processWeChatNotification(
                getApplication(),
                title,
                text
            )
            if (saved != null) {
                onResult("模拟入账成功：${saved.category} ¥${String.format(Locale.CHINA, "%.2f", saved.amount)}")
            } else {
                onResult("15秒内重复通知已自动去重，请稍后再试")
            }
        }
    }

    suspend fun buildCsvContent(): String {
        val all = dao.getAllOnce()
        val df = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA)
        val sb = StringBuilder()
        sb.append('\uFEFF')
        sb.appendLine("时间,类型,分类,商户,金额,来源,备注")
        for (tx in all) {
            val timeStr = df.format(Date(tx.timestamp))
            val typeStr = if (tx.type == TransactionType.INCOME) "收入" else "支出"
            val srcStr = if (tx.source == TransactionSource.WECHAT_AUTO) "微信自动" else "手动记账"
            val amountStr = String.format(Locale.CHINA, "%.2f", tx.amount)
            sb.appendLine(
                listOf(timeStr, typeStr, tx.category, tx.merchant, amountStr, srcStr, tx.note)
                    .joinToString(",") { escapeCsv(it) }
            )
        }
        return sb.toString()
    }

    private fun escapeCsv(value: String): String {
        val escaped = value.replace("\"", "\"\"")
        return "\"$escaped\""
    }

    private fun currentMonthKey(): MonthKey {
        val cal = Calendar.getInstance()
        return MonthKey(cal.get(Calendar.YEAR), cal.get(Calendar.MONTH) + 1)
    }

    companion object {
        private const val KEY_MONTHLY_BUDGET = "monthly_budget"
    }
}
