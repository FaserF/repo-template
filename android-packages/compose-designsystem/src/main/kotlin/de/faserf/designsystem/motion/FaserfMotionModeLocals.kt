// SPDX-License-Identifier: MIT
package de.faserf.designsystem.motion

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import de.faserf.designsystem.dpad.rememberIsReducedMotion
import de.faserf.designsystem.glass.FaserfGlassTier
import de.faserf.designsystem.glass.LocalFaserfGlassTier
import de.faserf.tokens.FaserfMotionMode

/** User-selected QoL micro-animation mode (`FULL` expressive default, `SUBTLE`, or `REDUCED`). */
val LocalFaserfMotionMode = staticCompositionLocalOf { FaserfMotionMode.FULL }

/** Effective motion mode clamped to [FaserfMotionMode.REDUCED] when OS reduced-motion is enabled. */
@Composable
fun rememberEffectiveMotionMode(): FaserfMotionMode {
    val preferred = LocalFaserfMotionMode.current
    val osReduced = rememberIsReducedMotion()
    return FaserfMotionMode.resolveEffective(preferred, osReduced)
}

/**
 * Whether ambient polish (staggered entrances, shimmer crossfades, parallax) may run.
 * Functional feedback (reject-shake, edge-bump, press-scale) stays active on low-tier TVs.
 */
@Composable
fun rememberAllowsAmbientMotion(lowTierTv: Boolean = false): Boolean {
    val effective = rememberEffectiveMotionMode()
    val tier = LocalFaserfGlassTier.current
    return FaserfMotionMode.allowsAmbientEffects(
        effective = effective,
        lowTierTv = lowTierTv,
        oledZeroBlur = tier == FaserfGlassTier.OLED_ZERO_BLUR,
    )
}
