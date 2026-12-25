// SPDX-License-Identifier: MIT
package de.faserf.desktop.shell

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Immutable desktop color palette with guaranteed foreground/background contrast.
 */
@Immutable
data class FaserfDesktopPalette(
    val background: Color,
    val surface: Color,
    val surfaceElevated: Color,
    val glassSurface: Color,
    val hairline: Color,
    val text: Color,
    val textMuted: Color,
    val accent: Color,
    val onAccent: Color,
    val error: Color,
    val success: Color,
    val isDark: Boolean,
) {
    val hoverTint: Color get() = text.copy(alpha = 0.08f)
    val focusTint: Color get() = accent.copy(alpha = 0.22f)
    val selectedPill: Color get() = accent.copy(alpha = if (isDark) 0.18f else 0.14f)
    val surfaceHigh: Color get() = text.copy(alpha = 0.10f).compositeOver(background)

    companion object {
        /** High-contrast Midnight Glass dark palette (default for Windows 11 Mica/OLED). */
        val MidnightDark = FaserfDesktopPalette(
            background = Color(0xFF0B0E14),
            surface = Color(0xFF121722),
            surfaceElevated = Color(0xFF1A2232),
            glassSurface = Color(0xCC161D2B),
            hairline = Color(0x24FFFFFF),
            text = Color(0xFFF4F7FB),
            textMuted = Color(0xB3D0D9E8),
            accent = Color(0xFF38BDF8),
            onAccent = Color(0xFF04131E),
            error = Color(0xFFFF5C5C),
            success = Color(0xFF34D399),
            isDark = true,
        )

        /** Pure OLED black palette for media & TV-mode sessions. */
        val OledDark = MidnightDark.copy(
            background = Color(0xFF000000),
            surface = Color(0xFF0E1117),
            surfaceElevated = Color(0xFF171C26),
            glassSurface = Color(0xCC10141C),
        )

        /** Crisp light desktop palette with high-contrast dark foregrounds. */
        val Daylight = FaserfDesktopPalette(
            background = Color(0xFFF6F8FB),
            surface = Color(0xFFFFFFFF),
            surfaceElevated = Color(0xFFEFF3F9),
            glassSurface = Color(0xE6FFFFFF),
            hairline = Color(0x1F0F172A),
            text = Color(0xFF0F172A),
            textMuted = Color(0xB3334155),
            accent = Color(0xFF0284C7),
            onAccent = Color(0xFFFFFFFF),
            error = Color(0xFFDC2626),
            success = Color(0xFF059669),
            isDark = false,
        )
    }
}

/**
 * Adaptive sizing tokens for desktop pointer mode vs 10-foot TV / leanback mode.
 */
@Immutable
data class FaserfDesktopMetrics(
    val sidebarExpandedWidth: Dp,
    val sidebarCollapsedWidth: Dp,
    val navItemHeight: Dp,
    val navIconSize: Dp,
    val contentPadding: Dp,
    val cardCornerRadius: Dp,
    val isTvMode: Boolean,
) {
    companion object {
        val Desktop = FaserfDesktopMetrics(
            sidebarExpandedWidth = 228.dp,
            sidebarCollapsedWidth = 68.dp,
            navItemHeight = 40.dp,
            navIconSize = 20.dp,
            contentPadding = 20.dp,
            cardCornerRadius = 14.dp,
            isTvMode = false,
        )

        val Tv10Ft = FaserfDesktopMetrics(
            sidebarExpandedWidth = 272.dp,
            sidebarCollapsedWidth = 84.dp,
            navItemHeight = 52.dp,
            navIconSize = 26.dp,
            contentPadding = 32.dp,
            cardCornerRadius = 18.dp,
            isTvMode = true,
        )

        fun forMode(tvMode: Boolean): FaserfDesktopMetrics = if (tvMode) Tv10Ft else Desktop
    }
}

val LocalFaserfPalette = staticCompositionLocalOf { FaserfDesktopPalette.MidnightDark }
val LocalFaserfMetrics = staticCompositionLocalOf { FaserfDesktopMetrics.Desktop }

object FaserfColors {
    val Background: Color @Composable @ReadOnlyComposable get() = LocalFaserfPalette.current.background
    val Surface: Color @Composable @ReadOnlyComposable get() = LocalFaserfPalette.current.surface
    val SurfaceElevated: Color @Composable @ReadOnlyComposable get() = LocalFaserfPalette.current.surfaceElevated
    val GlassSurface: Color @Composable @ReadOnlyComposable get() = LocalFaserfPalette.current.glassSurface
    val Hairline: Color @Composable @ReadOnlyComposable get() = LocalFaserfPalette.current.hairline
    val Text: Color @Composable @ReadOnlyComposable get() = LocalFaserfPalette.current.text
    val TextMuted: Color @Composable @ReadOnlyComposable get() = LocalFaserfPalette.current.textMuted
    val Accent: Color @Composable @ReadOnlyComposable get() = LocalFaserfPalette.current.accent
    val OnAccent: Color @Composable @ReadOnlyComposable get() = LocalFaserfPalette.current.onAccent
    val Error: Color @Composable @ReadOnlyComposable get() = LocalFaserfPalette.current.error
    val Success: Color @Composable @ReadOnlyComposable get() = LocalFaserfPalette.current.success
}

internal fun FaserfDesktopPalette.toMaterialColorScheme(): ColorScheme {
    val base = if (isDark) darkColorScheme() else lightColorScheme()
    return base.copy(
        primary = accent,
        onPrimary = onAccent,
        primaryContainer = selectedPill.compositeOver(surface),
        onPrimaryContainer = text,
        secondary = text,
        onSecondary = background,
        secondaryContainer = surfaceElevated,
        onSecondaryContainer = text,
        background = background,
        onBackground = text,
        surface = surface,
        onSurface = text,
        surfaceVariant = surfaceElevated,
        onSurfaceVariant = textMuted,
        surfaceTint = Color.Transparent,
        outline = hairline,
        outlineVariant = hairline,
        error = error,
        onError = if (isDark) Color.Black else Color.White,
    )
}

private val DesktopTypography = Typography().let { base ->
    base.copy(
        headlineMedium = base.headlineMedium.copy(fontWeight = FontWeight.SemiBold),
        titleLarge = base.titleLarge.copy(fontWeight = FontWeight.SemiBold),
        titleMedium = base.titleMedium.copy(fontWeight = FontWeight.SemiBold),
        labelSmall = base.labelSmall.copy(fontSize = 11.sp, letterSpacing = 0.6.sp),
    )
}

private val DesktopShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

/**
 * Root theme for FaserF desktop apps. Explicitly binds [LocalContentColor] to [FaserfDesktopPalette.text]
 * so unstyled `Text(...)` and `Icon(...)` calls never fall back to black-on-dark.
 */
@Composable
fun FaserfDesktopTheme(
    palette: FaserfDesktopPalette = FaserfDesktopPalette.MidnightDark,
    tvMode: Boolean = false,
    content: @Composable () -> Unit,
) {
    val scheme = remember(palette) { palette.toMaterialColorScheme() }
    val metrics = remember(tvMode) { FaserfDesktopMetrics.forMode(tvMode) }
    MaterialTheme(
        colorScheme = scheme,
        typography = DesktopTypography,
        shapes = DesktopShapes,
    ) {
        CompositionLocalProvider(
            LocalFaserfPalette provides palette,
            LocalFaserfMetrics provides metrics,
            LocalContentColor provides palette.text,
            content = content,
        )
    }
}
