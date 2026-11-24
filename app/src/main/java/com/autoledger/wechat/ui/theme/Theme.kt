package com.autoledger.wechat.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import com.autoledger.wechat.data.ThemeMode

val WeChatGreen = Color(0xFF07C160)
val WeChatGreenDark = Color(0xFF06AD56)
val WeChatGreenContainer = Color(0xFFE7F8EE)
val ExpenseRed = Color(0xFFE53935)
val IncomeGreen = Color(0xFF07C160)
val RefundBlue = Color(0xFF1E88E5)
val SurfaceGray = Color(0xFFF6F7F9)

private val LightColors = lightColorScheme(
    primary = WeChatGreen,
    onPrimary = Color.White,
    primaryContainer = WeChatGreenContainer,
    onPrimaryContainer = Color(0xFF045D2E),
    secondary = Color(0xFF2E7D32),
    background = SurfaceGray,
    surface = Color.White,
    surfaceVariant = Color(0xFFEDF0F2),
    onSurface = Color(0xFF1A1C1E),
    onSurfaceVariant = Color(0xFF5F6368)
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF25D366),
    onPrimary = Color(0xFF00391A),
    primaryContainer = Color(0xFF0E3B22),
    onPrimaryContainer = Color(0xFFA7F3C5),
    secondary = Color(0xFF66BB6A),
    background = Color(0xFF111417),
    surface = Color(0xFF1C2024),
    surfaceVariant = Color(0xFF272C32),
    onSurface = Color(0xFFE8ECEF),
    onSurfaceVariant = Color(0xFF9EA7B0)
)

@Composable
fun WeChatAutoLedgerTheme(
    themeMode: String = ThemeMode.SYSTEM,
    content: @Composable () -> Unit
) {
    val darkTheme = when (themeMode) {
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
        else -> isSystemInDarkTheme()
    }
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        content = content
    )
}
