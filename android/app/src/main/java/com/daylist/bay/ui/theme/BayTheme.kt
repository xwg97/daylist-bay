package com.daylist.bay.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

@Immutable
data class BayPalette(
    val isDark: Boolean,
    val bg: Color,
    val surface: Color,
    val card: Color,
    val cardBorder: Color,
    val ink: Color,
    val accent: Color,
    val accentDark: Color,
    val muted: Color,
    val hot: Color,
    val danger: Color,
    val dangerBg: Color,
    val chipBg: Color,
    val chipHover: Color,
    val chipFg: Color,
    val inputBg: Color,
    val border: Color,
    val divider: Color,
    val statusOk: Color,
    val completedCheckBg: Color,
    val completedText: Color,
    val pinnedText: Color,
    val circleBorder: Color,
    val dateHintBg: Color,
    val manualWarn: Color,
    val todayFill: Color,
    val headerSub: Color,
    val headerStatus: Color,
    val badgeBg: Color,
    val badgeFg: Color,
    val outMonth: Color,
    val disabledBg: Color,
    val disabledFg: Color,
    val timeActiveBg: Color,
    val timeActiveFg: Color,
    val switchOff: Color,
    val toastBg: Color,
    val toastFg: Color,
    val sliderActive: Color,
    val sliderInactive: Color
)

val LightBayPalette = BayPalette(
    isDark = false,
    bg = Color(0xFFFBFDFE),
    surface = Color(0xFFFFFFFF),
    card = Color(0xFFF3F8FA),
    cardBorder = Color(0xFFDCEAF0),
    ink = Color(0xFF18354C),
    accent = Color(0xFF146C80),
    accentDark = Color(0xFF0D5566),
    muted = Color(0xFF577080),
    hot = Color(0xFFB54D37),
    danger = Color(0xFFBE453D),
    dangerBg = Color(0xFFFDEBE6),
    chipBg = Color(0xFFEAF3F5),
    chipHover = Color(0xFFDCEEEF),
    chipFg = Color(0xFF215B69),
    inputBg = Color(0xFFEFF5F8),
    border = Color(0xFFD5E5EB),
    divider = Color(0xFFE9EFF1),
    statusOk = Color(0xFF1F897E),
    completedCheckBg = Color(0xFF72A9AD),
    completedText = Color(0x8E284657),
    pinnedText = Color(0xFF126E78),
    circleBorder = Color(0xFF8FAEBB),
    dateHintBg = Color(0xFFE4F2F3),
    manualWarn = Color(0xFFA0472B),
    todayFill = Color(0xFFDEF0F2),
    headerSub = Color(0xFF3A6173),
    headerStatus = Color(0xFF426477),
    badgeBg = Color(0xFFE4F2F4),
    badgeFg = Color(0xFF1A6B7C),
    outMonth = Color(0xFF879DA9),
    disabledBg = Color(0xFFEDF3F5),
    disabledFg = Color(0xFF69818A),
    timeActiveBg = Color(0xFFD9EEF1),
    timeActiveFg = Color(0xFF105F72),
    switchOff = Color(0xFFBCCCD1),
    toastBg = Color(0xFF18354C),
    toastFg = Color.White,
    sliderActive = Color(0xFF42949D),
    sliderInactive = Color(0xFFD6E5EB)
)

val DarkBayPalette = BayPalette(
    isDark = true,
    bg = Color(0xFF0F1B24),
    surface = Color(0xFF162530),
    card = Color(0xFF152530),
    cardBorder = Color(0xFF243B4B),
    ink = Color(0xFFE5F1F6),
    accent = Color(0xFF39A8B8),
    accentDark = Color(0xFF4BC0D0),
    muted = Color(0xFF8AA5B5),
    hot = Color(0xFFEE7A64),
    danger = Color(0xFFD95A52),
    dangerBg = Color(0xFF3A2124),
    chipBg = Color(0xFF1A2E3B),
    chipHover = Color(0xFF233C4D),
    chipFg = Color(0xFFA6DBE6),
    inputBg = Color(0xFF162632),
    border = Color(0xFF263E4E),
    divider = Color(0xFF1D313F),
    statusOk = Color(0xFF3BC2B0),
    completedCheckBg = Color(0xFF387882),
    completedText = Color(0xFF7893A3),
    pinnedText = Color(0xFF56C8D6),
    circleBorder = Color(0xFF537284),
    dateHintBg = Color(0xFF1A3440),
    manualWarn = Color(0xFFF08C6A),
    todayFill = Color(0xFF1A3E4A),
    headerSub = Color(0xFFA6C3D2),
    headerStatus = Color(0xFF93B3C4),
    badgeBg = Color(0xFF193340),
    badgeFg = Color(0xFF75CBD8),
    outMonth = Color(0xFF536D7C),
    disabledBg = Color(0xFF15242F),
    disabledFg = Color(0xFF5D7787),
    timeActiveBg = Color(0xFF1C404E),
    timeActiveFg = Color(0xFF7FD6E4),
    switchOff = Color(0xFF365060),
    toastBg = Color(0xFF213B4B),
    toastFg = Color(0xFFEFF7FA),
    sliderActive = Color(0xFF39A8B8),
    sliderInactive = Color(0xFF243B4A)
)

val LocalBayPalette = staticCompositionLocalOf { LightBayPalette }

object BayColors {
    val isDark: Boolean @Composable @ReadOnlyComposable get() = LocalBayPalette.current.isDark
    val Bg: Color @Composable @ReadOnlyComposable get() = LocalBayPalette.current.bg
    val Surface: Color @Composable @ReadOnlyComposable get() = LocalBayPalette.current.surface
    val Card: Color @Composable @ReadOnlyComposable get() = LocalBayPalette.current.card
    val CardBorder: Color @Composable @ReadOnlyComposable get() = LocalBayPalette.current.cardBorder
    val Ink: Color @Composable @ReadOnlyComposable get() = LocalBayPalette.current.ink
    val Accent: Color @Composable @ReadOnlyComposable get() = LocalBayPalette.current.accent
    val AccentDark: Color @Composable @ReadOnlyComposable get() = LocalBayPalette.current.accentDark
    val Muted: Color @Composable @ReadOnlyComposable get() = LocalBayPalette.current.muted
    val Hot: Color @Composable @ReadOnlyComposable get() = LocalBayPalette.current.hot
    val Danger: Color @Composable @ReadOnlyComposable get() = LocalBayPalette.current.danger
    val DangerBg: Color @Composable @ReadOnlyComposable get() = LocalBayPalette.current.dangerBg
    val ChipBg: Color @Composable @ReadOnlyComposable get() = LocalBayPalette.current.chipBg
    val ChipHover: Color @Composable @ReadOnlyComposable get() = LocalBayPalette.current.chipHover
    val ChipFg: Color @Composable @ReadOnlyComposable get() = LocalBayPalette.current.chipFg
    val InputBg: Color @Composable @ReadOnlyComposable get() = LocalBayPalette.current.inputBg
    val Border: Color @Composable @ReadOnlyComposable get() = LocalBayPalette.current.border
    val Divider: Color @Composable @ReadOnlyComposable get() = LocalBayPalette.current.divider
    val StatusOk: Color @Composable @ReadOnlyComposable get() = LocalBayPalette.current.statusOk
    val CompletedCheckBg: Color @Composable @ReadOnlyComposable get() = LocalBayPalette.current.completedCheckBg
    val CompletedText: Color @Composable @ReadOnlyComposable get() = LocalBayPalette.current.completedText
    val PinnedText: Color @Composable @ReadOnlyComposable get() = LocalBayPalette.current.pinnedText
    val CircleBorder: Color @Composable @ReadOnlyComposable get() = LocalBayPalette.current.circleBorder
    val DateHintBg: Color @Composable @ReadOnlyComposable get() = LocalBayPalette.current.dateHintBg
    val ManualWarn: Color @Composable @ReadOnlyComposable get() = LocalBayPalette.current.manualWarn
    val TodayFill: Color @Composable @ReadOnlyComposable get() = LocalBayPalette.current.todayFill
    val HeaderSub: Color @Composable @ReadOnlyComposable get() = LocalBayPalette.current.headerSub
    val HeaderStatus: Color @Composable @ReadOnlyComposable get() = LocalBayPalette.current.headerStatus
    val BadgeBg: Color @Composable @ReadOnlyComposable get() = LocalBayPalette.current.badgeBg
    val BadgeFg: Color @Composable @ReadOnlyComposable get() = LocalBayPalette.current.badgeFg
    val OutMonth: Color @Composable @ReadOnlyComposable get() = LocalBayPalette.current.outMonth
    val DisabledBg: Color @Composable @ReadOnlyComposable get() = LocalBayPalette.current.disabledBg
    val DisabledFg: Color @Composable @ReadOnlyComposable get() = LocalBayPalette.current.disabledFg
    val TimeActiveBg: Color @Composable @ReadOnlyComposable get() = LocalBayPalette.current.timeActiveBg
    val TimeActiveFg: Color @Composable @ReadOnlyComposable get() = LocalBayPalette.current.timeActiveFg
    val SwitchOff: Color @Composable @ReadOnlyComposable get() = LocalBayPalette.current.switchOff
    val ToastBg: Color @Composable @ReadOnlyComposable get() = LocalBayPalette.current.toastBg
    val ToastFg: Color @Composable @ReadOnlyComposable get() = LocalBayPalette.current.toastFg
    val SliderActive: Color @Composable @ReadOnlyComposable get() = LocalBayPalette.current.sliderActive
    val SliderInactive: Color @Composable @ReadOnlyComposable get() = LocalBayPalette.current.sliderInactive

    val PriorityHigh = Color(0xFFD35545)
    val PriorityMedium = Color(0xFFDB912E)
    val PriorityLow = Color(0xFF508ECB)

    fun priorityColor(level: Int): Color? = when (level) {
        1 -> PriorityHigh
        5 -> PriorityMedium
        9 -> PriorityLow
        else -> null
    }
}

private val BayLightColorScheme = lightColorScheme(
    primary = LightBayPalette.accent,
    onPrimary = Color.White,
    primaryContainer = LightBayPalette.chipBg,
    onPrimaryContainer = LightBayPalette.ink,
    secondary = Color(0xFF387E90),
    onSecondary = Color.White,
    background = LightBayPalette.bg,
    onBackground = LightBayPalette.ink,
    surface = LightBayPalette.bg,
    onSurface = LightBayPalette.ink,
    surfaceVariant = LightBayPalette.inputBg,
    onSurfaceVariant = LightBayPalette.muted,
    outline = LightBayPalette.border,
    error = LightBayPalette.danger,
    onError = Color.White
)

private val BayDarkColorScheme = darkColorScheme(
    primary = DarkBayPalette.accent,
    onPrimary = Color.White,
    primaryContainer = DarkBayPalette.chipBg,
    onPrimaryContainer = DarkBayPalette.ink,
    secondary = Color(0xFF2E7F8F),
    onSecondary = Color.White,
    background = DarkBayPalette.bg,
    onBackground = DarkBayPalette.ink,
    surface = DarkBayPalette.bg,
    onSurface = DarkBayPalette.ink,
    surfaceVariant = DarkBayPalette.inputBg,
    onSurfaceVariant = DarkBayPalette.muted,
    outline = DarkBayPalette.border,
    error = DarkBayPalette.danger,
    onError = Color.White
)

@Composable
fun DayListBayTheme(
    darkTheme: Boolean = false,
    content: @Composable () -> Unit
) {
    val palette = if (darkTheme) DarkBayPalette else LightBayPalette
    val scheme = if (darkTheme) BayDarkColorScheme else BayLightColorScheme
    CompositionLocalProvider(LocalBayPalette provides palette) {
        MaterialTheme(
            colorScheme = scheme,
            content = content
        )
    }
}
