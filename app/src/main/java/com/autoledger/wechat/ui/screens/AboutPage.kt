package com.autoledger.wechat.ui.screens

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.autoledger.wechat.BuildConfig
import com.autoledger.wechat.ui.LedgerViewModel
import com.autoledger.wechat.ui.components.*

internal val appVersion = BuildConfig.VERSION_NAME.removeSuffix("-parallel")
private const val PROJECT = "https://github.com/xiaoyang2026-sys/StarLedger"

@Composable
internal fun AboutPage(vm: LedgerViewModel) {
    val context = LocalContext.current
    val parallel = BuildConfig.APPLICATION_ID.endsWith(".next")
    val variant = if (parallel) "并排版" else "标准版"
    fun browse(path: String) {
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(PROJECT + path)))
        } catch (_: ActivityNotFoundException) {
            vm.show("请在浏览器中打开 github.com/xiaoyang2026-sys/StarLedger")
        } catch (_: SecurityException) {
            vm.show("当前设备不允许打开外部链接")
        }
    }
    LazyColumn(
        Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            NightCard {
                Text("星账本", color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Bold)
                Text("StarLedger", color = Color(0xFF88E5C8), fontSize = 16.sp, fontWeight = FontWeight.Medium)
                Spacer(Modifier.height(15.dp))
                Text("$variant · $appVersion", color = Color.White, fontSize = 14.sp)
            }
        }
        item {
            Panel {
                TitleRow("数据与权限")
                Caption("账本保存在本机。换机或卸载前，请到「我的 → 导入与备份」保存 JSON 备份。导出文件未加密。")
                Spacer(Modifier.height(10.dp))
                Caption("手动记账无需授权。通知识别只处理所选应用。无障碍服务只在微信读取可见信息，用于识别支付和红包，不代替你操作。可在系统设置中关闭。")
                Spacer(Modifier.height(10.dp))
                Caption("截图由你选择，在本机识别。请核对日期、金额及已有记录，再确认导入。")
            }
        }
        item {
            Panel {
                TitleRow("项目与帮助")
                MenuLine("使用指南", Icons.Rounded.HelpOutline, "记账、红包、账单导入与迁移") { browse("/blob/main/docs/GUIDE.md") }
                MenuLine("查看更新", Icons.Rounded.SystemUpdate, "请下载与当前版本对应的$variant") { browse("/releases/latest") }
                MenuLine("隐私说明", Icons.Rounded.PrivacyTip, "权限、存储与数据删除") { browse("/blob/main/docs/PRIVACY.md") }
                MenuLine("问题反馈", Icons.Rounded.Feedback, "请用虚构示例，不要提交账单或截图原件") { browse("/issues/new/choose") }
                MenuLine("项目主页", Icons.Rounded.Code, "xiaoyang2026-sys / StarLedger") { browse("") }
                Caption("以上链接通过外部应用打开，不会附带账本数据。")
            }
        }
    }
}
