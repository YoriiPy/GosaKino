package com.gasan.gosakino.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * GosaKino: чистый чёрный фон + розовый акцент #E8A0E0.
 * Паттерны интерфейса — как в современных кино/аниме-приложениях,
 * весь код свой.
 */
object Pink {
    val Bg = Color(0xFF000000)
    val Surface = Color(0xFF141014)
    val Surface2 = Color(0xFF201822)
    val Accent = Color(0xFFE8A0E0)
    val AccentSoft = Color(0xFFF3C6EE)
    val AccentDeep = Color(0xFFC96BC0)
    val OnAccent = Color(0xFF2A0A26)
    val Text = Color(0xFFFFFFFF)
    val Muted = Color(0xFFB9A8B6)
    val Outline = Color(0xFF3A2A38)
    val Error = Color(0xFFFF8A80)
}

private val scheme = darkColorScheme(
    primary = Pink.Accent,
    onPrimary = Pink.OnAccent,
    secondary = Pink.AccentSoft,
    onSecondary = Pink.OnAccent,
    background = Pink.Bg,
    onBackground = Pink.Text,
    surface = Pink.Surface,
    onSurface = Pink.Text,
    surfaceVariant = Pink.Surface2,
    onSurfaceVariant = Pink.Muted,
    outline = Pink.Outline,
    error = Pink.Error,
)

private val typography = Typography(
    headlineLarge = TextStyle(fontSize = 30.sp, fontWeight = FontWeight.ExtraBold),
    headlineMedium = TextStyle(fontSize = 25.sp, fontWeight = FontWeight.Bold),
    titleLarge = TextStyle(fontSize = 20.sp, fontWeight = FontWeight.Bold),
    titleMedium = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.SemiBold),
    bodyMedium = TextStyle(fontSize = 14.sp),
    bodySmall = TextStyle(fontSize = 12.sp),
    labelMedium = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.SemiBold),
)

@Composable
fun GosaKinoTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = scheme, typography = typography, content = content)
}
