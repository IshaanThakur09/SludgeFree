package com.nofudge.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.nofudge.app.data.ThemeMode

@Immutable
data class NoFudgeColors(
    val canvas: Color,
    val card: Color,
    val cardMuted: Color,
    val border: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val accent: Color,
    val accentSoft: Color,
    val userBubble: Color,
    val userBubbleText: Color,
    val kcalColor: Color,
    val proteinColor: Color,
    val carbsColor: Color,
    val fatColor: Color,
    val fiberColor: Color,
    val waterColor: Color,
    val aiEstColor: Color,
    val aiEstBg: Color,
    val danger: Color
)

private val LightColors = NoFudgeColors(
    canvas = Color(0xFFFAFAFA),
    card = Color(0xFFFFFFFF),
    cardMuted = Color(0xFFF2F2F5),
    border = Color(0xFFE4E4E7),
    textPrimary = Color(0xFF111114),
    textSecondary = Color(0xFF71717A),
    accent = Color(0xFF16A34A),
    accentSoft = Color(0xFFEAF7EE),
    userBubble = Color(0xFF18181B),
    userBubbleText = Color(0xFFFAFAFA),
    kcalColor = Color(0xFF111114),
    proteinColor = Color(0xFF16A34A),
    carbsColor = Color(0xFFD97706),
    fatColor = Color(0xFF7C3AED),
    fiberColor = Color(0xFF0D9488),
    waterColor = Color(0xFF2563EB),
    aiEstColor = Color(0xFFB45309),
    aiEstBg = Color(0xFFFEF3C7),
    danger = Color(0xFFDC2626)
)

private val DarkColors = NoFudgeColors(
    canvas = Color(0xFF0A0A0C),
    card = Color(0xFF141417),
    cardMuted = Color(0xFF1D1D22),
    border = Color(0xFF26262C),
    textPrimary = Color(0xFFF4F4F5),
    textSecondary = Color(0xFF8B8B94),
    accent = Color(0xFF5FA83F),
    accentSoft = Color(0xFF1B2816),
    userBubble = Color(0xFF232329),
    userBubbleText = Color(0xFFF4F4F5),
    kcalColor = Color(0xFFF4F4F5),
    proteinColor = Color(0xFF5FA83F),
    carbsColor = Color(0xFFEAB308),
    fatColor = Color(0xFFA78BFA),
    fiberColor = Color(0xFF2DD4BF),
    waterColor = Color(0xFF60A5FA),
    aiEstColor = Color(0xFFFBBF24),
    aiEstBg = Color(0xFF2E2208),
    danger = Color(0xFFF87171)
)

val LocalNoFudgeColors = staticCompositionLocalOf { DarkColors }

private val LightScheme = lightColorScheme(
    primary = LightColors.accent,
    onPrimary = Color.White,
    primaryContainer = LightColors.accentSoft,
    onPrimaryContainer = LightColors.accent,
    background = LightColors.canvas,
    onBackground = LightColors.textPrimary,
    surface = LightColors.card,
    onSurface = LightColors.textPrimary,
    surfaceVariant = LightColors.cardMuted,
    onSurfaceVariant = LightColors.textSecondary,
    outline = LightColors.border
)

private val DarkScheme = darkColorScheme(
    primary = DarkColors.accent,
    onPrimary = Color(0xFF0A0A0C),
    primaryContainer = DarkColors.accentSoft,
    onPrimaryContainer = DarkColors.accent,
    background = DarkColors.canvas,
    onBackground = DarkColors.textPrimary,
    surface = DarkColors.card,
    onSurface = DarkColors.textPrimary,
    surfaceVariant = DarkColors.cardMuted,
    onSurfaceVariant = DarkColors.textSecondary,
    outline = DarkColors.border
)

private val AppTypography = Typography(
    headlineSmall = TextStyle(fontSize = 20.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.5).sp),
    titleMedium = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.2).sp),
    titleSmall = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.Medium, letterSpacing = (-0.1).sp),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 20.sp),
    bodySmall = TextStyle(fontSize = 12.5.sp, lineHeight = 18.sp),
    labelMedium = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.Medium),
    labelSmall = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.Medium)
)

@Composable
fun NoFudgeTheme(mode: ThemeMode, content: @Composable () -> Unit) {
    val isDark = when (mode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    val colors = if (isDark) DarkColors else LightColors
    CompositionLocalProvider(LocalNoFudgeColors provides colors) {
        MaterialTheme(
            colorScheme = if (isDark) DarkScheme else LightScheme,
            typography = AppTypography,
            content = content
        )
    }
}
