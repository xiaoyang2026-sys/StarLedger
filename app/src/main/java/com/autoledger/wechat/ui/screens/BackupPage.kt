package com.autoledger.wechat.ui.screens

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.autoledger.wechat.data.*
import com.autoledger.wechat.ui.*
import com.autoledger.wechat.ui.theme.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.autoledger.wechat.ui.components.*
import java.time.LocalDate
import java.time.YearMonth

@Composable
internal fun BackupPage(vm: LedgerViewModel, report: MonthReport, files: (LedgerFile) -> Unit) {
    LazyColumn(
        Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Panel {
                TitleRow("导入到「${report.book.name}」")
                MenuLine("微信、支付宝与银行账单", Icons.Rounded.FileDownload, "选择 CSV 或 XLSX 明细文件") {
                    if (!vm.fileBusy) files(LedgerFile.STATEMENT)
                }
                Caption("请先解压文件。支持带交易日期、金额和收支方向的人民币账单，Excel 读取第一张工作表。你可以先核对预览再导入。")
            }
        }
        item {
            Panel {
                TitleRow("全部账本")
                MenuLine("保存备份", Icons.Rounded.Save, "JSON · 包含账单、账户、规则和订阅") {
                    if (!vm.fileBusy) files(LedgerFile.BACKUP)
                }
                MenuLine("恢复备份", Icons.Rounded.Restore, "兼容 2.0 版导出的 JSON，合并时保留本地记录", tint = colors.secondary) {
                    if (!vm.fileBusy) files(LedgerFile.RESTORE)
                }
                MenuLine("导出 CSV", Icons.Rounded.TableChart, "可在 Excel 查看已入账的明细", tint = colors.tertiary) {
                    if (!vm.fileBusy) files(LedgerFile.CSV)
                }
                Caption("导出文件包含明文金额和备注，请选择私密的保存位置。")
            }
        }
    }
}

@Composable
internal fun ImportDialog(vm: LedgerViewModel, data: Preview) {
    val excluded = remember(data) { mutableStateMapOf<String, Boolean>() }
    val approved = remember(data) { mutableStateMapOf<String, Boolean>() }
    var viewSuspected by remember(data) {
        mutableStateOf(data is Preview.Bills && data.preview.ready.isEmpty() && data.preview.possible.isNotEmpty())
    }
    val bills = (data as? Preview.Bills)?.preview
    val count = (bills?.ready?.size ?: 0) - excluded.size + approved.size
    fun select(row: TransactionEntity, selected: Boolean) {
        if (viewSuspected) {
            if (selected) approved[row.uid] = true else approved.remove(row.uid)
        } else {
            if (selected) excluded.remove(row.uid) else excluded[row.uid] = true
        }
    }
    AlertDialog(
        onDismissRequest = vm::cancelPreview,
        title = { Text(if (bills != null) "核对账单" else "恢复备份", fontSize = 20.sp, fontWeight = FontWeight.Bold) },
        text = {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.heightIn(max = 440.dp)) {
                when (data) {
                    is Preview.Restore -> {
                        val plan = data.plan
                        item {
                            Text("备份含 ${plan.archive.books.size} 个账本、${plan.archive.transactions.size} 笔交易。")
                            Spacer(Modifier.height(10.dp))
                            Text("新增 ${plan.newRows.size} 笔，跳过已存在的 ${plan.skipped} 笔。")
                            Spacer(Modifier.height(10.dp))
                            Caption("保留已有账单和配置，不同来源的同名账本会单独保存。")
                        }
                        items(plan.archive.books) { book -> Text(book.name, fontWeight = FontWeight.Medium) }
                    }
                    is Preview.Bills -> {
                        val preview = data.preview
                        item {
                            Text("${TransactionSource.labels[preview.file.source]} → ${data.bookName}", fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(9.dp))
                            Text("可导入 ${preview.ready.size} 笔，重复 ${preview.duplicates} 笔，未识别或未完成 ${preview.file.ignored} 行。")
                            if (preview.file.otherCurrency > 0) Caption("已跳过 ${preview.file.otherCurrency} 行其他币种。")
                            if (preview.file.unclearDirection > 0) Caption("有 ${preview.file.unclearDirection} 行无法确定收支方向，已跳过。")
                            Spacer(Modifier.height(10.dp))
                            if (preview.possible.isNotEmpty()) {
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Option("可导入 ${preview.ready.size}", !viewSuspected, compact = true,
                                        modifier = Modifier.weight(1f)) { viewSuspected = false }
                                    Option("疑似重复 ${preview.possible.size}", viewSuspected, compact = true,
                                        modifier = Modifier.weight(1f)) { viewSuspected = true }
                                }
                                Spacer(Modifier.height(8.dp))
                            }
                            Caption(if (viewSuspected) "这些记录与已有账单金额相同、时间接近。请只勾选确实发生的额外交易。"
                                else "取消勾选可以跳过单笔。转账只影响账户余额，导入后请核对转入和转出账户。")
                        }
                        val rows = if (viewSuspected) preview.possible else preview.ready
                        items(rows, key = { it.uid }) { row ->
                            val selected = if (viewSuspected) row.uid in approved else row.uid !in excluded
                            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                                .clickable(enabled = !vm.fileBusy) { select(row, !selected) },
                                verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(selected, null, Modifier.padding(end = 8.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(row.merchant, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 14.sp)
                                    Caption("${row.timestamp.localDate()} · ${TransactionType.labels[row.type]}")
                                    if (!LocalAmountsHidden.current && row.note.isNotBlank()) Text(row.note, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                        fontSize = 12.sp, color = colors.onSurfaceVariant)
                                }
                                Text(cash(row.amountFen), fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button({ vm.confirmImport(excluded.keys.toSet(), approved.keys.toSet()) }, enabled = !vm.fileBusy && (bills == null || count > 0)) {
                Text(when { vm.fileBusy -> "正在导入"; bills == null -> "确认合并"; else -> "导入 $count 笔" })
            }
        },
        dismissButton = { TextButton(vm::cancelPreview, enabled = !vm.fileBusy) { Text("取消") } }
    )
}
