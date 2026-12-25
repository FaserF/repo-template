// SPDX-License-Identifier: MIT
package de.faserf.designsystem.glass

import androidx.compose.foundation.background
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.compositeOver
import de.faserf.designsystem.tokens.LocalFaserfIsDark
import de.faserf.designsystem.tokens.LocalFaserfIsOled
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.blur.HazeBlurStyle
import dev.chrisbanes.haze.blur.HazeColorEffect
import dev.chrisbanes.haze.blur.hazeBlur

/**
 * Haze backdrop state provided exclusively to chrome floating over a `hazeSource` container.
 * Dialogs and sheets must override it to `null` so they never blur their own window layer.
 */
val LocalFaserfBackdropHaze = staticCompositionLocalOf<HazeState?> { null }

/** User-facing toggle to disable live glass backdrop blur across the app. */
val LocalFaserfBlurEnabled = staticCompositionLocalOf { true }

/**
 * Pure policy decision for enabling live Haze 2.3.0 backdrop blur.
 * Automatically disables live blur on Android TV, OLED zero-blur mode, Power Saver, or opt-out.
 */
fun shouldUseLiveBackdropBlur(
    tier: FaserfGlassTier,
    blurEnabled: Boolean,
    powerSave: Boolean,
    hasHazeSource: Boolean,
): Boolean = hasHazeSource &&
    blurEnabled &&
    !powerSave &&
    tier != FaserfGlassTier.TV_TONAL_GLASS &&
    tier != FaserfGlassTier.OLED_ZERO_BLUR

/**
 * Builds a translucent tinted Haze blur style that degrades cleanly to a solid tint.
 */
fun faserfBackdropBlurStyle(
    tint: Color,
    background: Color,
    tintAlpha: Float = 0.58f,
): HazeBlurStyle {
    val solid = tint.compositeOver(background)
    return HazeBlurStyle {
        backgroundColor(background)
        colorEffects(listOf(HazeColorEffect.tint(solid.copy(alpha = tintAlpha))))
        fallbackColorEffect(HazeColorEffect.tint(solid))
    }
}

/**
 * Fills a floating glass surface with live Haze 2.3.0 backdrop blur on capable phones/tablets,
 * falling back seamlessly to solid tonal/OLED glass on TV, OLED, Power Saver, or when no
 * `hazeSource` is mounted.
 */
@Composable
fun Modifier.faserfGlassFill(
    tint: Color = Color.Unspecified,
    shape: Shape,
    tier: FaserfGlassTier = LocalFaserfGlassTier.current,
    haze: HazeState? = LocalFaserfBackdropHaze.current,
    blurEnabled: Boolean = LocalFaserfBlurEnabled.current,
    tintAlpha: Float = 0.58f,
): Modifier {
    val isDark = LocalFaserfIsDark.current
    val isOled = LocalFaserfIsOled.current
    val powerSave = rememberIsPowerSaveMode()
    val background = MaterialTheme.colorScheme.background
    val resolvedTint = if (tint != Color.Unspecified) {
        tint
    } else {
        FaserfGlass.fillFor(tier, isDark, isOled)
    }

    if (!shouldUseLiveBackdropBlur(tier, blurEnabled, powerSave, haze != null)) {
        return background(resolvedTint.compositeOver(background), shape)
    }

    val style = remember(resolvedTint, background, tintAlpha) {
        faserfBackdropBlurStyle(resolvedTint, background, tintAlpha)
    }
    return clip(shape).hazeBlur(HazeInput.Sources(requireNotNull(haze)), style)
}
