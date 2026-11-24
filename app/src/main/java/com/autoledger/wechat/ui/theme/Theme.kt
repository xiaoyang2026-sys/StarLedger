package com.autoledger.wechat.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val WeChatGreen = Color(0xFF07C160)
val WeChatGreenDark = Color(0xFF06AD56)
val WeChatGreenContainer = Color(0xFFE7F8EE)
val ExpenseRed = Color(0xFFE53935)
val IncomeGreen = Color(0xFF07C160)
val SurfaceGray = Color(0xFFF6F7F9)

private val LightColors = lightColorScheme(
    primary = WeChatGreen,
    onPrimary = Color.White,
    primaryContainer = WeChatGreenContainer,
    onPrimaryContainer = Color(0xFF045D2E),
    secondary = Color(0xFF2E7D32),
    background = SurfaceGray,
    surface = Color.White,
    onSurface = Color(0xFF1A1C1E),
    onSurfaceVariant = Color(0xFF5F6368)
)

@Composable
fun WeChatAutoLedgerTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = LightColors,
        content = content
    )
}
