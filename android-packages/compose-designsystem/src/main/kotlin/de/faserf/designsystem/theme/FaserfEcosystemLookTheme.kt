// SPDX-License-Identifier: MIT
package de.faserf.designsystem.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import de.faserf.designsystem.glass.FaserfGlassTier
import de.faserf.designsystem.glass.LocalFaserfGlassTier
import de.faserf.designsystem.tokens.FaserfEco
import de.faserf.designsystem.tokens.FaserfTheme
import de.faserf.tokens.FaserfEcosystemLook

@Immutable
data class FaserfEcosystemLookConfig(
    val look: FaserfEcosystemLook = FaserfEcosystemLook.LIQUID_GLASS,
    val accentOverride: Color? = null,
    val enableAmbientMesh: Boolean = look.usesAmbientMesh,
    val enableLiveBlur: Boolean = look.supportsLiveBlur,
)

val LocalFaserfEcosystemLook = compositionLocalOf { FaserfEcosystemLook.LIQUID_GLASS }
val LocalFaserfEcosystemLookConfig = compositionLocalOf { FaserfEcosystemLookConfig() }

/**
 * Resolves the effective [FaserfGlassTier] for a given [FaserfEcosystemLook] and hardware [baseTier].
 */
fun resolveLookGlassTier(
    look: FaserfEcosystemLook,
    baseTier: FaserfGlassTier,
): FaserfGlassTier = when (look) {
    FaserfEcosystemLook.OLED_BLACKOUT -> FaserfGlassTier.OLED_ZERO_BLUR
    FaserfEcosystemLook.CLASSIC_EXPRESSIVE ->
        if (baseTier == FaserfGlassTier.OLED_ZERO_BLUR) baseTier else FaserfGlassTier.TV_TONAL_GLASS
    FaserfEcosystemLook.LIQUID_GLASS,
    FaserfEcosystemLook.IMMERSIVE_MESH,
    -> baseTier
}

/**
 * Root theme adapter applying one of the 4 centralized [FaserfEcosystemLook] presets on top of
 * [FaserfTheme] while keeping hardware glass tier degradation monotonic.
 */
@Composable
fun FaserfEcosystemLookTheme(
    look: FaserfEcosystemLook = FaserfEcosystemLook.LIQUID_GLASS,
    eco: FaserfEco = FaserfEco.APP,
    darkTheme: Boolean = isSystemInDarkTheme(),
    accentOverride: Color? = null,
    content: @Composable () -> Unit,
) {
    val baseTier = LocalFaserfGlassTier.current
    val resolvedTier = remember(look, baseTier) { resolveLookGlassTier(look, baseTier) }
    val effectiveOled = darkTheme && look.isOledPure
    val lookConfig = remember(look, accentOverride, resolvedTier) {
        FaserfEcosystemLookConfig(
            look = look,
            accentOverride = accentOverride,
            enableAmbientMesh = look.usesAmbientMesh && !effectiveOled,
            enableLiveBlur = look.supportsLiveBlur && resolvedTier != FaserfGlassTier.OLED_ZERO_BLUR,
        )
    }
    CompositionLocalProvider(
        LocalFaserfEcosystemLook provides look,
        LocalFaserfEcosystemLookConfig provides lookConfig,
        LocalFaserfGlassTier provides resolvedTier,
    ) {
        FaserfTheme(
            eco = eco,
            darkTheme = darkTheme,
            oled = effectiveOled,
            content = content,
        )
    }
}
