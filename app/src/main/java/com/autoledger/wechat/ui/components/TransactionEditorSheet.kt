package com.autoledger.wechat.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.autoledger.wechat.data.TransactionEntity
import com.autoledger.wechat.data.TransactionType
import com.autoledger.wechat.ui.theme.ExpenseRed
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun TransactionEditorSheet(
    existing: TransactionEntity?,
    expenseCategories: List<String>,
    incomeCategories: List<String>,
    onDismiss: () -> Unit,
    onSave: (amount: Double, type: String, category: String, merchant: String, note: String) -> Unit,
    onDelete: ((TransactionEntity) -> Unit)? = null
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var type by remember(existing) { mutableStateOf(existing?.type ?: TransactionType.EXPENSE) }
    var amountText by remember(existing) {
        mutableStateOf(
            if (existing != null) String.format(Locale.CHINA, "%.2f", existing.amount) else ""
        )
    }
    var category by remember(existing) {
        mutableStateOf(existing?.category ?: expenseCategories.firstOrNull() ?: "餐饮美食")
    }
    var merchant by remember(existing) { mutableStateOf(existing?.merchant ?: "") }
    var note by remember(existing) { mutableStateOf(existing?.note ?: "") }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    val categories = if (type == TransactionType.INCOME) incomeCategories else expenseCategories

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                text = if (existing == null) "记一笔" else "修改账单",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )

            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                SegmentedButton(
                    selected = type == TransactionType.EXPENSE,
                    onClick = {
                        type = TransactionType.EXPENSE
                        if (category !in expenseCategories) {
                            category = expenseCategories.firstOrNull() ?: "餐饮美食"
                        }
                    },
                    shape = SegmentedButtonDefaults.itemShape(index = 0, count = 3)
                ) {
                    Text("支出")
                }
                SegmentedButton(
                    selected = type == TransactionType.INCOME,
                    onClick = {
                        type = TransactionType.INCOME
                        if (category !in incomeCategories) {
                            category = incomeCategories.firstOrNull() ?: "微信收款"
                        }
                    },
                    shape = SegmentedButtonDefaults.itemShape(index = 1, count = 3)
                ) {
                    Text("收入")
                }
                SegmentedButton(
                    selected = type == TransactionType.REFUND,
                    onClick = {
                        type = TransactionType.REFUND
                        if (category !in expenseCategories) {
                            category = expenseCategories.firstOrNull() ?: "购物消费"
                        }
                    },
                    shape = SegmentedButtonDefaults.itemShape(index = 2, count = 3)
                ) {
                    Text("退款冲抵")
                }
            }

            if (type == TransactionType.REFUND) {
                Text(
                    text = "退款冲抵会自动从对应分类和本月净支出中扣除，避免支出虚高。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }

            OutlinedTextField(
                value = amountText,
                onValueChange = { input ->
                    if (input.isEmpty() || input.matches(Regex("""^\d*\.?\d{0,2}$"""))) {
                        amountText = input
                        errorMessage = null
                    }
                },
                label = { Text("金额 (元)") },
                prefix = { Text("¥ ") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                isError = errorMessage != null,
                supportingText = errorMessage?.let { msg -> { Text(msg) } },
                modifier = Modifier.fillMaxWidth()
            )

            Text(
                text = if (type == TransactionType.REFUND) "选择要冲抵的支出分类" else "选择分类",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                categories.forEach { cat ->
                    FilterChip(
                        selected = category == cat,
                        onClick = { category = cat },
                        label = { Text(cat) }
                    )
                }
            }

            OutlinedTextField(
                value = merchant,
                onValueChange = { merchant = it },
                label = { Text("商户 / 对象（保存后自动记住该商户分类）") },
                placeholder = { Text("例如：瑞幸咖啡、王者荣耀点券") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            OutlinedTextField(
                value = note,
                onValueChange = { note = it },
                label = { Text("备注") },
                placeholder = { Text("可选") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            if (!existing?.rawNotification.isNullOrBlank()) {
                Text(
                    text = "原始记录：${existing?.rawNotification}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Spacer(modifier = Modifier.height(4.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (existing != null && onDelete != null) {
                    OutlinedButton(
                        onClick = { onDelete(existing) },
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = ExpenseRed),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("删除")
                    }
                }
                Button(
                    onClick = {
                        val parsedAmount = amountText.toDoubleOrNull()
                        if (parsedAmount == null || parsedAmount <= 0.0) {
                            errorMessage = "请输入大于 0 的有效金额"
                            return@Button
                        }
                        onSave(parsedAmount, type, category, merchant, note)
                    },
                    modifier = Modifier.weight(2f)
                ) {
                    Text("保存")
                }
            }
        }
    }
}
