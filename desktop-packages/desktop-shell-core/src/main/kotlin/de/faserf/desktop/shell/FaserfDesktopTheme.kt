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
import de.faserf.tokens.FaserfDarkColors
import de.faserf.tokens.FaserfEcoAccents
import de.faserf.tokens.FaserfLightColors
import de.faserf.tokens.FaserfOledColors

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
    val surfaceContainerHigh: Color = surfaceElevated,
    val surfaceContainerHighest: Color = surfaceElevated,
    val outlineStrong: Color = hairline,
    val tertiary: Color = success,
    val onTertiary: Color = if (isDark) Color.Black else Color.White,
    val scrim: Color = Color.Black.copy(alpha = if (isDark) 0.72f else 0.48f),
    val focusRing: Color = accent,
) {
    val hoverTint: Color get() = text.copy(alpha = 0.08f)
    val focusTint: Color get() = accent.copy(alpha = 0.22f)
    val selectedPill: Color get() = accent.copy(alpha = if (isDark) 0.18f else 0.14f)
    val surfaceHigh: Color get() = text.copy(alpha = 0.10f).compositeOver(background)

    /** Returns a copy of this palette tinted with the given ecosystem accent token. */
    fun withEcoAccent(eco: de.faserf.tokens.FaserfEcoArgb): FaserfDesktopPalette = copy(
        accent = Color(if (isDark) eco.accentTextDark else eco.accentTextLight),
        onAccent = Color(eco.onAccent),
    )

    companion object {
        /** High-contrast Midnight Glass dark palette (default for Windows 11 Mica/OLED). */
        val MidnightDark = FaserfDesktopPalette(
            background = Color(FaserfDarkColors.Bg),
            surface = Color(FaserfDarkColors.Surface),
            surfaceElevated = Color(FaserfDarkColors.Surface2),
            glassSurface = Color(FaserfDarkColors.Surface2).copy(alpha = 0.86f),
            hairline = Color(FaserfDarkColors.Border),
            text = Color(FaserfDarkColors.Text),
            textMuted = Color(FaserfDarkColors.TextMuted),
            accent = Color(FaserfEcoAccents.App.accentTextDark),
            onAccent = Color(FaserfEcoAccents.App.onAccent),
            error = Color(FaserfDarkColors.Err),
            success = Color(FaserfDarkColors.Ok),
            isDark = true,
            surfaceContainerHigh = Color(FaserfDarkColors.Surface3),
            surfaceContainerHighest = Color(FaserfDarkColors.Surface4),
            outlineStrong = Color(FaserfDarkColors.BorderStrong),
            tertiary = Color(FaserfDarkColors.Ok),
            onTertiary = Color(FaserfDarkColors.OnOk),
            scrim = Color(FaserfDarkColors.Overlay),
            focusRing = Color(FaserfEcoAccents.App.focusRingDark),
        )

        /** Pure OLED black palette for media & TV-mode sessions. */
        val OledDark = MidnightDark.copy(
            background = Color(FaserfOledColors.Bg),
            surface = Color(FaserfOledColors.Surface),
            surfaceElevated = Color(FaserfOledColors.Surface2),
            glassSurface = Color(FaserfOledColors.Surface).copy(alpha = 0.94f),
            hairline = Color(FaserfOledColors.Border),
            surfaceContainerHigh = Color(FaserfOledColors.Surface3),
            surfaceContainerHighest = Color(FaserfOledColors.Surface4),
            outlineStrong = Color(FaserfOledColors.BorderStrong),
            tertiary = Color(FaserfOledColors.Ok),
            onTertiary = Color(FaserfOledColors.OnOk),
            scrim = Color(FaserfOledColors.Overlay),
        )

        /** Crisp light desktop palette with high-contrast dark foregrounds. */
        val Daylight = FaserfDesktopPalette(
            background = Color(FaserfLightColors.Bg),
            surface = Color(FaserfLightColors.Surface),
            surfaceElevated = Color(FaserfLightColors.Surface2),
            glassSurface = Color(0xE6FFFFFF),
            hairline = Color(FaserfLightColors.Border),
            text = Color(FaserfLightColors.Text),
            textMuted = Color(FaserfLightColors.TextMuted),
            accent = Color(FaserfEcoAccents.App.accentTextLight),
            onAccent = Color(0xFFFFFFFF),
            error = Color(FaserfLightColors.Err),
            success = Color(FaserfLightColors.Ok),
            isDark = false,
            surfaceContainerHigh = Color(FaserfLightColors.Surface3),
            surfaceContainerHighest = Color(FaserfLightColors.Surface4),
            outlineStrong = Color(FaserfLightColors.BorderStrong),
            tertiary = Color(FaserfLightColors.Ok),
            onTertiary = Color(FaserfLightColors.OnOk),
            scrim = Color(FaserfLightColors.Overlay),
            focusRing = Color(FaserfEcoAccents.App.focusRingLight),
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
val LocalFaserfDesktopReducedMotion = staticCompositionLocalOf { false }

object FaserfColors {
    val Background: Color @Composable @ReadOnlyComposable get() = LocalFaserfPalette.current.background
    val Surface: Color @Composable @ReadOnlyComposable get() = LocalFaserfPalette.current.surface
    val SurfaceElevated: Color @Composable @ReadOnlyComposable get() = LocalFaserfPalette.current.surfaceElevated
    val GlassSurface: Color @Composable @ReadOnlyComposable get() = LocalFaserfPalette.current.glassSurface
    val Hairline: Color @Composable @ReadOnlyComposable get() = LocalFaserfPalette.current.hairline
    val OutlineStrong: Color @Composable @ReadOnlyComposable get() = LocalFaserfPalette.current.outlineStrong
    val Text: Color @Composable @ReadOnlyComposable get() = LocalFaserfPalette.current.text
    val TextMuted: Color @Composable @ReadOnlyComposable get() = LocalFaserfPalette.current.textMuted
    val Accent: Color @Composable @ReadOnlyComposable get() = LocalFaserfPalette.current.accent
    val OnAccent: Color @Composable @ReadOnlyComposable get() = LocalFaserfPalette.current.onAccent
    val FocusRing: Color @Composable @ReadOnlyComposable get() = LocalFaserfPalette.current.focusRing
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
        tertiary = tertiary,
        onTertiary = onTertiary,
        background = background,
        onBackground = text,
        surface = surface,
        onSurface = text,
        surfaceVariant = surfaceElevated,
        onSurfaceVariant = textMuted,
        surfaceContainerLowest = background,
        surfaceContainerLow = surface,
        surfaceContainer = surfaceElevated,
        surfaceContainerHigh = surfaceContainerHigh,
        surfaceContainerHighest = surfaceContainerHighest,
        surfaceTint = Color.Transparent,
        outline = outlineStrong,
        outlineVariant = hairline,
        scrim = scrim,
        error = error,
        onError = if (isDark) Color.Black else Color.White,
    )
}

private val DesktopTypography = Typography().let { base ->
    base.copy(
        headlineMedium = base.headlineMedium.copy(fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"),
        titleLarge = base.titleLarge.copy(fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"),
        titleMedium = base.titleMedium.copy(fontWeight = FontWeight.Medium, fontFeatureSettings = "tnum"),
        bodyLarge = base.bodyLarge.copy(fontFeatureSettings = "tnum"),
        bodyMedium = base.bodyMedium.copy(fontFeatureSettings = "tnum"),
        bodySmall = base.bodySmall.copy(fontFeatureSettings = "tnum"),
        labelLarge = base.labelLarge.copy(fontWeight = FontWeight.Medium, fontFeatureSettings = "tnum"),
        labelMedium = base.labelMedium.copy(fontFeatureSettings = "tnum"),
        labelSmall = base.labelSmall.copy(fontSize = 11.sp, letterSpacing = 0.4.sp, fontFeatureSettings = "tnum"),
    )
}

private val DesktopShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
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
