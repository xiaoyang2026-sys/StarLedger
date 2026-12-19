package com.autoledger.wechat.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.autoledger.wechat.data.ThemeMode

val Ink = Color(0xFF12283B)
val Mint = Color(0xFF81E5C6)
val Gold = Color(0xFFFFD69B)
val LocalAmountsHidden = staticCompositionLocalOf { false }

private val Day = lightColorScheme(
    primary = Color(0xFF00745F), onPrimary = Color.White,
    primaryContainer = Color(0xFFD8F4EB), onPrimaryContainer = Color(0xFF075C4D),
    secondary = Color(0xFF33649B), onSecondary = Color.White,
    secondaryContainer = Color(0xFFE0EDF9), onSecondaryContainer = Color(0xFF234E7A),
    tertiary = Color(0xFF975A0B), tertiaryContainer = Color(0xFFFFEFD3), onTertiaryContainer = Color(0xFF854A05),
    background = Color(0xFFF4F6F8), onBackground = Color(0xFF142437),
    surface = Color.White, onSurface = Color(0xFF17273A),
    surfaceContainer = Color.White, surfaceContainerHigh = Color.White, surfaceContainerLow = Color.White,
    surfaceVariant = Color(0xFFF0F3F6), onSurfaceVariant = Color(0xFF627184),
    outline = Color(0xFF98A4B2), outlineVariant = Color(0xFFE6EBF0),
    error = Color(0xFFBE443D), errorContainer = Color(0xFFFFE8E4), onErrorContainer = Color(0xFF902F2A)
)

private val Night = darkColorScheme(
    primary = Mint, onPrimary = Color(0xFF00372F),
    primaryContainer = Color(0xFF123D38), onPrimaryContainer = Color(0xFF94E6CD),
    secondary = Color(0xFF92C6FF), onSecondary = Ink,
    secondaryContainer = Color(0xFF213E58), onSecondaryContainer = Color(0xFFB6D9FF),
    tertiary = Gold, tertiaryContainer = Color(0xFF47361F), onTertiaryContainer = Color(0xFFFFD69B),
    background = Color(0xFF0B121D), onBackground = Color(0xFFE9EFF9),
    surface = Color(0xFF151F2D), onSurface = Color(0xFFEDF1F7),
    surfaceContainer = Color(0xFF151F2D), surfaceContainerHigh = Color(0xFF1E2A39), surfaceContainerLow = Color(0xFF182331),
    surfaceVariant = Color(0xFF202E3E), onSurfaceVariant = Color(0xFFA3B3C6),
    outline = Color(0xFF707D90), outlineVariant = Color(0xFF2A394C),
    error = Color(0xFFFF9C93), errorContainer = Color(0xFF45252A), onErrorContainer = Color(0xFFFFBBB1)
)

@Composable
fun WeChatAutoLedgerTheme(themeMode: String, content: @Composable () -> Unit) {
    val dark = when (themeMode) {
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
        else -> isSystemInDarkTheme()
    }
    MaterialTheme(
        colorScheme = if (dark) Night else Day,
        shapes = Shapes(
            small = RoundedCornerShape(12.dp), medium = RoundedCornerShape(16.dp),
            large = RoundedCornerShape(22.dp), extraLarge = RoundedCornerShape(28.dp)
        ),
        content = content
    )
}
