// SPDX-License-Identifier: MIT
package de.faserf.tvui

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/** Semantic color accessors mirroring Android TV `FlickColors` 1:1. */
object TvColors {
    val Background: Color @Composable get() = MaterialTheme.colorScheme.background
    val Surface: Color @Composable get() = MaterialTheme.colorScheme.surface
    val SurfaceRaised: Color @Composable get() = MaterialTheme.colorScheme.surfaceVariant
    val Foreground: Color @Composable get() = MaterialTheme.colorScheme.onBackground
    val Secondary: Color @Composable get() = MaterialTheme.colorScheme.onSurfaceVariant
    val FocusBackground: Color @Composable get() = MaterialTheme.colorScheme.inverseSurface
    val FocusForeground: Color @Composable get() = MaterialTheme.colorScheme.inverseOnSurface
    val Accent: Color @Composable get() = MaterialTheme.colorScheme.primary
    val ScrimTop = Color(0xB0020617)
    val ScrimMid = Color(0x28020617)
    val ScrimBottom = Color(0xFA020617)
    val ScrimSide = Color(0xCC020617)
}

/** Exact dark-silk baseline palette matching Android TV `Alpine Dusk` / `FlickTheme`. */
fun tvDefaultDarkColorScheme(
    background: Color = Color(0xFF0A0E17),
    surface: Color = Color(0xFF141B27),
    surfaceRaised: Color = Color(0xFF1F2937),
    foreground: Color = Color(0xFFF3F6FB),
    secondary: Color = Color(0xFF9FB0C7),
    focusBackground: Color = Color(0xFFF5F7FB),
    focusForeground: Color = Color(0xFF0B101A),
    accent: Color = Color(0xFF7CB7FF),
): ColorScheme = darkColorScheme(
    primary = accent,
    onPrimary = focusForeground,
    primaryContainer = lerp(surface, accent, 0.22f),
    onPrimaryContainer = foreground,
    secondary = secondary,
    onSecondary = focusForeground,
    secondaryContainer = lerp(surface, secondary, 0.22f),
    onSecondaryContainer = foreground,
    background = background,
    onBackground = foreground,
    surface = surface,
    onSurface = foreground,
    surfaceVariant = surfaceRaised,
    onSurfaceVariant = secondary,
    surfaceContainerLowest = background,
    surfaceContainerLow = lerp(background, surface, 0.6f),
    surfaceContainer = surface,
    surfaceContainerHigh = surfaceRaised,
    surfaceContainerHighest = lerp(surfaceRaised, foreground, 0.08f),
    inverseSurface = focusBackground,
    inverseOnSurface = focusForeground,
    outline = secondary.copy(alpha = 0.45f),
    outlineVariant = foreground.copy(alpha = 0.14f),
    surfaceTint = Color.Transparent,
)

fun tvTypography(largeText: Boolean = false): Typography {
    val s = if (largeText) 1.12f else 1.0f
    return Typography(
        displayLarge = TextStyle(fontSize = (46 * s).sp, lineHeight = (50 * s).sp, fontWeight = FontWeight.Light, letterSpacing = (-1.0).sp),
        headlineLarge = TextStyle(fontSize = (30 * s).sp, lineHeight = (36 * s).sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.4).sp),
        headlineMedium = TextStyle(fontSize = (24 * s).sp, lineHeight = (30 * s).sp, fontWeight = FontWeight.SemiBold),
        titleLarge = TextStyle(fontSize = (20 * s).sp, lineHeight = (26 * s).sp, fontWeight = FontWeight.SemiBold),
        titleMedium = TextStyle(fontSize = (16 * s).sp, lineHeight = (22 * s).sp, fontWeight = FontWeight.Medium),
        titleSmall = TextStyle(fontSize = (14 * s).sp, lineHeight = (19 * s).sp, fontWeight = FontWeight.Medium),
        bodyLarge = TextStyle(fontSize = (15 * s).sp, lineHeight = (21 * s).sp, fontWeight = FontWeight.Normal),
        bodyMedium = TextStyle(fontSize = (13 * s).sp, lineHeight = (18 * s).sp, fontWeight = FontWeight.Normal),
        bodySmall = TextStyle(fontSize = (12 * s).sp, lineHeight = (16 * s).sp, fontWeight = FontWeight.Normal),
        labelLarge = TextStyle(fontSize = (13 * s).sp, lineHeight = (17 * s).sp, fontWeight = FontWeight.Medium),
        labelMedium = TextStyle(fontSize = (11.5 * s).sp, lineHeight = (15 * s).sp, fontWeight = FontWeight.Medium),
        labelSmall = TextStyle(fontSize = (10.5 * s).sp, lineHeight = (13 * s).sp, fontWeight = FontWeight.Medium),
    )
}

@Composable
fun TvDesignTheme(
    colorScheme: ColorScheme = tvDefaultDarkColorScheme(),
    largeText: Boolean = false,
    content: @Composable () -> Unit,
) {
    val typo = remember(largeText) { tvTypography(largeText) }
    MaterialTheme(colorScheme = colorScheme, typography = typo) {
        CompositionLocalProvider(LocalContentColor provides colorScheme.onBackground, content = content)
    }
}
