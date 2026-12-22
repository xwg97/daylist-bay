package com.daylist.bay.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

object BayColors {
    val Bg = Color(0xFFFBFDFE)
    val Surface = Color(0xFFFFFFFF)
    val Ink = Color(0xFF18354C)
    val Accent = Color(0xFF146C80)
    val AccentDark = Color(0xFF0D5566)
    val Muted = Color(0xFF577080)
    val Hot = Color(0xFFB54D37)
    val Danger = Color(0xFFBE453D)
    val ChipBg = Color(0xFFEAF3F5)
    val ChipHover = Color(0xFFDCEEEF)
    val InputBg = Color(0xFFEFF5F8)
    val Border = Color(0xFFD5E5EB)
    val Divider = Color(0xFFE9EFF1)
    val StatusOk = Color(0xFF1F897E)
    val CompletedCheckBg = Color(0xFF72A9AD)
    val CompletedText = Color(0x8E284657)
    val PinnedText = Color(0xFF126E78)
    val CircleBorder = Color(0xFF8FAEBB)
    val PriorityHigh = Color(0xFFD35545)
    val PriorityMedium = Color(0xFFDB912E)
    val PriorityLow = Color(0xFF508ECB)
    val DateHintBg = Color(0xFFE4F2F3)
    val ManualWarn = Color(0xFFA0472B)
    val TodayFill = Color(0xFFDEF0F2)

    fun priorityColor(level: Int): Color? = when (level) {
        1 -> PriorityHigh
        5 -> PriorityMedium
        9 -> PriorityLow
        else -> null
    }
}

private val BayLightColorScheme = lightColorScheme(
    primary = BayColors.Accent,
    onPrimary = Color.White,
    primaryContainer = BayColors.ChipBg,
    onPrimaryContainer = BayColors.Ink,
    secondary = Color(0xFF387E90),
    onSecondary = Color.White,
    background = BayColors.Bg,
    onBackground = BayColors.Ink,
    surface = BayColors.Bg,
    onSurface = BayColors.Ink,
    surfaceVariant = BayColors.InputBg,
    onSurfaceVariant = BayColors.Muted,
    outline = BayColors.Border,
    error = BayColors.Danger,
    onError = Color.White
)

@Composable
fun DayListBayTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = BayLightColorScheme,
        content = content
    )
}
