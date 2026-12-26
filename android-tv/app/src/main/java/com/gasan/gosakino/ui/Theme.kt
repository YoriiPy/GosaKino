package com.gasan.gosakino.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Typography
import androidx.tv.material3.darkColorScheme

/**
 * GosaKino TV: чистый чёрный + розовый #E8A0E0 (тот же бренд, что на телефоне),
 * но типографика телевизионная — читается с дивана, а не с 30 сантиметров.
 */
object Pink {
    val Bg = Color(0xFF000000)
    val Surface = Color(0xFF0E0B0F)
    val Surface2 = Color(0xFF1B151D)
    val Accent = Color(0xFFFF2E88)
    val AccentSoft = Color(0xFFFF5CA8)
    val AccentDeep = Color(0xFFC71461)
    val OnAccent = Color(0xFFFFFFFF)
    val Text = Color(0xFFFFFFFF)
    val Muted = Color(0xFFC4B2C0)
    val Outline = Color(0xFF3A2A38)
    val Error = Color(0xFFFF8A80)
}

@OptIn(ExperimentalTvMaterial3Api::class)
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
    border = Pink.Accent,
    error = Pink.Error,
)

@OptIn(ExperimentalTvMaterial3Api::class)
private val typography = Typography(
    displayLarge = TextStyle(fontSize = 57.sp, lineHeight = 64.sp, fontWeight = FontWeight.ExtraBold),
    displayMedium = TextStyle(fontSize = 45.sp, lineHeight = 52.sp, fontWeight = FontWeight.ExtraBold),
    headlineLarge = TextStyle(fontSize = 34.sp, lineHeight = 40.sp, fontWeight = FontWeight.Bold),
    headlineMedium = TextStyle(fontSize = 28.sp, lineHeight = 34.sp, fontWeight = FontWeight.Bold),
    titleLarge = TextStyle(fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.Bold),
    titleMedium = TextStyle(fontSize = 18.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold),
    bodyLarge = TextStyle(fontSize = 18.sp, lineHeight = 26.sp),
    bodyMedium = TextStyle(fontSize = 16.sp, lineHeight = 22.sp),
    bodySmall = TextStyle(fontSize = 14.sp, lineHeight = 19.sp),
    labelLarge = TextStyle(fontSize = 16.sp, fontWeight = FontWeight.Bold),
    labelMedium = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.SemiBold),
)

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun GosaKinoTvTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = scheme, typography = typography, content = content)
}
