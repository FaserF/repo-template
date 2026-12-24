// SPDX-License-Identifier: MIT
package de.faserf.designsystem.tokens

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import de.faserf.designsystem.glass.FaserfGlass
import de.faserf.designsystem.glass.FaserfGlassTier
import de.faserf.designsystem.glass.LocalFaserfGlassTier

/** Ecosystem accent presets backed by [FaserfEcoAccents]. */
enum class FaserfEco {
    APP,
    HA,
    JELLYFIN,
    INFRA,
    NEXSCORE,
    SWITCHCRAFT;

    fun accent(): FaserfEcoAccent = when (this) {
        APP -> FaserfEcoAccents.App
        HA -> FaserfEcoAccents.Ha
        JELLYFIN -> FaserfEcoAccents.Jellyfin
        INFRA -> FaserfEcoAccents.Infra
        NEXSCORE -> FaserfEcoAccents.Nexscore
        SWITCHCRAFT -> FaserfEcoAccents.Switchcraft
    }
}

val LocalFaserfIsDark = compositionLocalOf { true }
val LocalFaserfIsOled = compositionLocalOf { false }
val LocalFaserfEco = compositionLocalOf { FaserfEco.APP }

private fun TextStyle.withTabularNumerals(): TextStyle =
    copy(fontFeatureSettings = "tnum")

/** M3 typography with tabular numerals (`tnum`) enabled for aligned numeric readouts. */
val FaserfTypography: Typography = Typography().let { base ->
    Typography(
        displayLarge = base.displayLarge.withTabularNumerals(),
        displayMedium = base.displayMedium.withTabularNumerals(),
        displaySmall = base.displaySmall.withTabularNumerals(),
        headlineLarge = base.headlineLarge.withTabularNumerals(),
        headlineMedium = base.headlineMedium.withTabularNumerals(),
        headlineSmall = base.headlineSmall.withTabularNumerals(),
        titleLarge = base.titleLarge.withTabularNumerals(),
        titleMedium = base.titleMedium.withTabularNumerals(),
        titleSmall = base.titleSmall.withTabularNumerals(),
        bodyLarge = base.bodyLarge.withTabularNumerals(),
        bodyMedium = base.bodyMedium.withTabularNumerals(),
        bodySmall = base.bodySmall.withTabularNumerals(),
        labelLarge = base.labelLarge.withTabularNumerals(),
        labelMedium = base.labelMedium.withTabularNumerals(),
        labelSmall = base.labelSmall.withTabularNumerals(),
    )
}

/** M3 shape scale aligned with [FaserfGlass] corner radii. */
val FaserfShapes: Shapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(FaserfGlass.RadiusSm),
    medium = RoundedCornerShape(FaserfGlass.RadiusMd),
    large = RoundedCornerShape(FaserfGlass.RadiusLg),
    extraLarge = RoundedCornerShape(FaserfGlass.RadiusXl),
)

/**
 * Builds an M3 [ColorScheme] from generated [FaserfLightColors], [FaserfDarkColors],
 * [FaserfOledColors], and [FaserfEcoAccents].
 */
fun faserfColorScheme(
    eco: FaserfEco = FaserfEco.APP,
    darkTheme: Boolean = true,
    oled: Boolean = false,
): ColorScheme {
    val accent = eco.accent()
    return when {
        darkTheme && oled -> darkColorScheme(
            primary = accent.accent,
            onPrimary = accent.onAccent,
            primaryContainer = FaserfOledColors.Surface3,
            onPrimaryContainer = accent.accentTextDark,
            secondary = FaserfOledColors.Info,
            onSecondary = FaserfOledColors.OnInfo,
            secondaryContainer = FaserfOledColors.InfoSoft,
            onSecondaryContainer = FaserfOledColors.Info,
            tertiary = FaserfOledColors.Ok,
            onTertiary = FaserfOledColors.OnOk,
            tertiaryContainer = FaserfOledColors.OkSoft,
            onTertiaryContainer = FaserfOledColors.Ok,
            background = FaserfOledColors.Bg,
            onBackground = FaserfOledColors.Text,
            surface = FaserfOledColors.Surface,
            onSurface = FaserfOledColors.Text,
            surfaceVariant = FaserfOledColors.Surface2,
            onSurfaceVariant = FaserfOledColors.TextMuted,
            surfaceContainerLowest = FaserfOledColors.Bg,
            surfaceContainerLow = FaserfOledColors.Surface,
            surfaceContainer = FaserfOledColors.Surface2,
            surfaceContainerHigh = FaserfOledColors.Surface3,
            surfaceContainerHighest = FaserfOledColors.Surface3,
            outline = FaserfOledColors.BorderStrong,
            outlineVariant = FaserfOledColors.Border,
            error = FaserfOledColors.Err,
            onError = FaserfOledColors.OnErr,
            errorContainer = FaserfOledColors.ErrSoft,
            onErrorContainer = FaserfOledColors.Err,
            scrim = FaserfOledColors.Overlay,
            inverseSurface = FaserfLightColors.Surface,
            inverseOnSurface = FaserfLightColors.Text,
            inversePrimary = accent.accentTextLight,
        )
        darkTheme -> darkColorScheme(
            primary = accent.accent,
            onPrimary = accent.onAccent,
            primaryContainer = FaserfDarkColors.Surface3,
            onPrimaryContainer = accent.accentTextDark,
            secondary = FaserfDarkColors.Info,
            onSecondary = FaserfDarkColors.OnInfo,
            secondaryContainer = FaserfDarkColors.InfoSoft,
            onSecondaryContainer = FaserfDarkColors.Info,
            tertiary = FaserfDarkColors.Ok,
            onTertiary = FaserfDarkColors.OnOk,
            tertiaryContainer = FaserfDarkColors.OkSoft,
            onTertiaryContainer = FaserfDarkColors.Ok,
            background = FaserfDarkColors.Bg,
            onBackground = FaserfDarkColors.Text,
            surface = FaserfDarkColors.Surface,
            onSurface = FaserfDarkColors.Text,
            surfaceVariant = FaserfDarkColors.Surface2,
            onSurfaceVariant = FaserfDarkColors.TextMuted,
            surfaceContainerLowest = FaserfDarkColors.Bg,
            surfaceContainerLow = FaserfDarkColors.Surface,
            surfaceContainer = FaserfDarkColors.Surface2,
            surfaceContainerHigh = FaserfDarkColors.Surface3,
            surfaceContainerHighest = FaserfDarkColors.Surface3,
            outline = FaserfDarkColors.BorderStrong,
            outlineVariant = FaserfDarkColors.Border,
            error = FaserfDarkColors.Err,
            onError = FaserfDarkColors.OnErr,
            errorContainer = FaserfDarkColors.ErrSoft,
            onErrorContainer = FaserfDarkColors.Err,
            scrim = FaserfDarkColors.Overlay,
            inverseSurface = FaserfLightColors.Surface,
            inverseOnSurface = FaserfLightColors.Text,
            inversePrimary = accent.accentTextLight,
        )
        else -> lightColorScheme(
            primary = accent.accent,
            onPrimary = accent.onAccent,
            primaryContainer = FaserfLightColors.Surface3,
            onPrimaryContainer = accent.accentTextLight,
            secondary = FaserfLightColors.Info,
            onSecondary = FaserfLightColors.OnInfo,
            secondaryContainer = FaserfLightColors.InfoSoft,
            onSecondaryContainer = FaserfLightColors.Info,
            tertiary = FaserfLightColors.Ok,
            onTertiary = FaserfLightColors.OnOk,
            tertiaryContainer = FaserfLightColors.OkSoft,
            onTertiaryContainer = FaserfLightColors.Ok,
            background = FaserfLightColors.Bg,
            onBackground = FaserfLightColors.Text,
            surface = FaserfLightColors.Surface,
            onSurface = FaserfLightColors.Text,
            surfaceVariant = FaserfLightColors.Surface2,
            onSurfaceVariant = FaserfLightColors.TextMuted,
            surfaceContainerLowest = FaserfLightColors.Bg,
            surfaceContainerLow = FaserfLightColors.Surface,
            surfaceContainer = FaserfLightColors.Surface2,
            surfaceContainerHigh = FaserfLightColors.Surface3,
            surfaceContainerHighest = FaserfLightColors.Surface3,
            outline = FaserfLightColors.BorderStrong,
            outlineVariant = FaserfLightColors.Border,
            error = FaserfLightColors.Err,
            onError = FaserfLightColors.OnErr,
            errorContainer = FaserfLightColors.ErrSoft,
            onErrorContainer = FaserfLightColors.Err,
            scrim = FaserfLightColors.Overlay,
            inverseSurface = FaserfDarkColors.Surface,
            inverseOnSurface = FaserfDarkColors.Text,
            inversePrimary = accent.accentTextDark,
        )
    }
}

/**
 * Root Compose theme providing M3 [ColorScheme], tabular-numeral [Typography], [Shapes],
 * and dark/OLED/eco composition locals.
 */
@Composable
fun FaserfTheme(
    eco: FaserfEco = FaserfEco.APP,
    darkTheme: Boolean = isSystemInDarkTheme(),
    oled: Boolean = false,
    content: @Composable () -> Unit,
) {
    val effectiveOled = darkTheme && oled
    val colorScheme = remember(eco, darkTheme, effectiveOled) {
        faserfColorScheme(eco = eco, darkTheme = darkTheme, oled = effectiveOled)
    }
    val currentTier = LocalFaserfGlassTier.current
    val resolvedTier = if (effectiveOled) FaserfGlassTier.OLED_ZERO_BLUR else currentTier

    CompositionLocalProvider(
        LocalFaserfIsDark provides darkTheme,
        LocalFaserfIsOled provides effectiveOled,
        LocalFaserfEco provides eco,
        LocalFaserfGlassTier provides resolvedTier,
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = FaserfTypography,
            shapes = FaserfShapes,
            content = content,
        )
    }
}
