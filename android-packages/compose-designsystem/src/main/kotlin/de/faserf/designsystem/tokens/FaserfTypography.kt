// SPDX-License-Identifier: MIT
package de.faserf.designsystem.tokens

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontSynthesis
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * Canonical ecosystem sans-serif typeface (Android system Roboto / sans-serif)
 * shared uniformly by the launcher, virtual apps, settings sheets, overlays, and notifications.
 */
val FaserfSansFontFamily: FontFamily = FontFamily.SansSerif

/** Canonical monospace font family for version tags, code snippets, and diagnostics. */
val FaserfMonoFontFamily: FontFamily = FontFamily.Monospace

private fun faserfTextStyle(
    sizeSp: Float,
    lineHeightSp: Float,
    weight: FontWeight = FontWeight.Normal,
    letterSpacingSp: Float = 0f,
): TextStyle = TextStyle(
    fontFamily = FaserfSansFontFamily,
    fontSynthesis = FontSynthesis.None,
    fontWeight = weight,
    fontSize = sizeSp.sp,
    lineHeight = lineHeightSp.sp,
    letterSpacing = letterSpacingSp.sp,
    fontFeatureSettings = "tnum",
)

/** Canonical M3 typography scale with system sans-serif (Roboto) and tabular numerals (`tnum`). */
val FaserfTypography: Typography = Typography(
    displayLarge = faserfTextStyle(56f, 62f, FontWeight.Normal, -0.5f),
    displayMedium = faserfTextStyle(44f, 50f, FontWeight.Normal, -0.25f),
    displaySmall = faserfTextStyle(34f, 40f, FontWeight.Normal, 0f),
    headlineLarge = faserfTextStyle(30f, 38f, FontWeight.SemiBold, -0.2f),
    headlineMedium = faserfTextStyle(24f, 32f, FontWeight.SemiBold, 0f),
    headlineSmall = faserfTextStyle(20f, 28f, FontWeight.Medium, 0f),
    titleLarge = faserfTextStyle(20f, 26f, FontWeight.SemiBold, 0f),
    titleMedium = faserfTextStyle(16f, 22f, FontWeight.Medium, 0.1f),
    titleSmall = faserfTextStyle(14f, 20f, FontWeight.Medium, 0.1f),
    bodyLarge = faserfTextStyle(16f, 24f, FontWeight.Normal, 0.15f),
    bodyMedium = faserfTextStyle(14f, 20f, FontWeight.Normal, 0.15f),
    bodySmall = faserfTextStyle(12f, 18f, FontWeight.Normal, 0.2f),
    labelLarge = faserfTextStyle(14f, 20f, FontWeight.Medium, 0.1f),
    labelMedium = faserfTextStyle(12f, 16f, FontWeight.Medium, 0.25f),
    labelSmall = faserfTextStyle(11f, 14f, FontWeight.Medium, 0.3f),
)

/** Returns the standard ecosystem accessibility text scale factor. */
fun faserfTextScale(largeText: Boolean): Float = if (largeText) 1.12f else 1f

private fun TextStyle.scaledBy(scale: Float): TextStyle =
    if (scale == 1f) this else copy(fontSize = fontSize * scale, lineHeight = lineHeight * scale)

/** Scales every slot in a [Typography] instance uniformly by [scale]. */
fun Typography.scaled(scale: Float): Typography =
    if (scale == 1f) {
        this
    } else {
        Typography(
            displayLarge = displayLarge.scaledBy(scale),
            displayMedium = displayMedium.scaledBy(scale),
            displaySmall = displaySmall.scaledBy(scale),
            headlineLarge = headlineLarge.scaledBy(scale),
            headlineMedium = headlineMedium.scaledBy(scale),
            headlineSmall = headlineSmall.scaledBy(scale),
            titleLarge = titleLarge.scaledBy(scale),
            titleMedium = titleMedium.scaledBy(scale),
            titleSmall = titleSmall.scaledBy(scale),
            bodyLarge = bodyLarge.scaledBy(scale),
            bodyMedium = bodyMedium.scaledBy(scale),
            bodySmall = bodySmall.scaledBy(scale),
            labelLarge = labelLarge.scaledBy(scale),
            labelMedium = labelMedium.scaledBy(scale),
            labelSmall = labelSmall.scaledBy(scale),
        )
    }

/** Convenience accessor returning [FaserfTypography] optionally scaled for large-text mode. */
fun faserfTypography(largeText: Boolean = false): Typography =
    FaserfTypography.scaled(faserfTextScale(largeText))
