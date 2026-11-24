package com.autoledger.wechat.ui

import android.app.Application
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
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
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

data class MonthlyUiState(
    val month: MonthKey,
    val transactions: List<TransactionEntity>,
    val totalExpense: Double,
    val totalIncome: Double,
    val expenseStats: List<CategoryStat>
)

@OptIn(ExperimentalCoroutinesApi::class)
class LedgerViewModel(application: Application) : AndroidViewModel(application) {

    private val dao = LedgerDatabase.getInstance(application).transactionDao()

    private val _selectedMonth = MutableStateFlow(currentMonthKey())
    val selectedMonth: StateFlow<MonthKey> = _selectedMonth.asStateFlow()

    private val _editingTransaction = MutableStateFlow<TransactionEntity?>(null)
    val editingTransaction: StateFlow<TransactionEntity?> = _editingTransaction.asStateFlow()

    private val _isCreatingNew = MutableStateFlow(false)
    val isCreatingNew: StateFlow<Boolean> = _isCreatingNew.asStateFlow()

    val monthlyState: StateFlow<MonthlyUiState> = _selectedMonth
        .flatMapLatest { monthKey ->
            val (start, end) = monthKey.rangeMillis()
            dao.observeByRange(start, end).map { list ->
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

                MonthlyUiState(
                    month = monthKey,
                    transactions = list,
                    totalExpense = totalExpense,
                    totalIncome = totalIncome,
                    expenseStats = stats
                )
            }
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = MonthlyUiState(
                month = currentMonthKey(),
                transactions = emptyList(),
                totalExpense = 0.0,
                totalIncome = 0.0,
                expenseStats = emptyList()
            )
        )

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
        sb.append('\uFEFF') // UTF-8 BOM for Excel compatibility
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
}
