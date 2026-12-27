// SPDX-License-Identifier: MIT
package de.faserf.designsystem.tv

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import de.faserf.designsystem.glass.FaserfGlass
import de.faserf.designsystem.glass.FaserfGlassTier
import de.faserf.designsystem.glass.faserfLiquidGlass
import de.faserf.designsystem.tokens.FaserfOledColors

/**
 * Runtime TV graphics capability classifier bridging Google TV 16 (API 36+) AGSL Liquid Glass
 * down to locked-60fps Google TV 11–14 streaming sticks and OLED Zero-Glow mode.
 */
enum class TvGraphicsCapabilityTier(
    val supportsAgsl: Boolean,
    val supportsRenderEffectBlur: Boolean,
    val supportsFocusGlow: Boolean,
    val usesAntiBandingDither: Boolean,
    val supportsBackdropDrift: Boolean = false,
    val backdropCrossfadeMs: Int = 150,
    val useModulateAlphaCrossfade: Boolean = false,
) {
    /** API 36+ & RAM >= 3.5 GB: full AGSL Liquid Glass + RenderEffect blur + spring halo. */
    TIER_3_TV16_AGSL(
        supportsAgsl = true,
        supportsRenderEffectBlur = true,
        supportsFocusGlow = true,
        usesAntiBandingDither = true,
        supportsBackdropDrift = true,
        backdropCrossfadeMs = 450,
        useModulateAlphaCrossfade = true,
    ),

    /** API 31–35 & RAM >= 3.0 GB: RenderEffect frosted surface + anti-banding dither. */
    TIER_2_BLUR(
        supportsAgsl = false,
        supportsRenderEffectBlur = true,
        supportsFocusGlow = true,
        usesAntiBandingDither = true,
        supportsBackdropDrift = true,
        backdropCrossfadeMs = 350,
        useModulateAlphaCrossfade = true,
    ),

    /** Google TV 11–14 sticks (< 3.0 GB RAM) or frame-pressured devices: zero-blur 60 fps glass. */
    TIER_1_STICK_60FPS(
        supportsAgsl = false,
        supportsRenderEffectBlur = false,
        supportsFocusGlow = false,
        usesAntiBandingDither = false,
        supportsBackdropDrift = false,
        backdropCrossfadeMs = 150,
        useModulateAlphaCrossfade = false,
    ),

    /** OLED mode: true black, zero blur, zero glow. */
    TIER_0_OLED_PURE(
        supportsAgsl = false,
        supportsRenderEffectBlur = false,
        supportsFocusGlow = false,
        usesAntiBandingDither = false,
        supportsBackdropDrift = false,
        backdropCrossfadeMs = 0,
        useModulateAlphaCrossfade = false,
    );

    /** Maps this TV tier to the shared [FaserfGlassTier] used by core glass & focus primitives. */
    fun toGlassTier(): FaserfGlassTier = when (this) {
        TIER_3_TV16_AGSL -> FaserfGlassTier.ULTRA_LENS
        TIER_2_BLUR -> FaserfGlassTier.FROST_BLUR
        TIER_1_STICK_60FPS -> FaserfGlassTier.TV_TONAL_GLASS
        TIER_0_OLED_PURE -> FaserfGlassTier.OLED_ZERO_BLUR
    }

    companion object {
        /** Maps a shared [FaserfGlassTier] back to its corresponding [TvGraphicsCapabilityTier]. */
        fun fromGlassTier(glassTier: FaserfGlassTier): TvGraphicsCapabilityTier = when (glassTier) {
            FaserfGlassTier.ULTRA_LENS -> TIER_3_TV16_AGSL
            FaserfGlassTier.FROST_BLUR -> TIER_2_BLUR
            FaserfGlassTier.TV_TONAL_GLASS -> TIER_1_STICK_60FPS
            FaserfGlassTier.OLED_ZERO_BLUR -> TIER_0_OLED_PURE
        }
    }
}

const val TV_TIER_3_MIN_SDK: Int = 36
const val TV_TIER_3_MIN_RAM_MB: Int = 3584 // 3.5 GB
const val TV_TIER_2_MIN_SDK: Int = 31
const val TV_TIER_2_MIN_RAM_MB: Int = 3072 // 3.0 GB

/**
 * Pure-JVM testable classifier for TV graphics capabilities.
 *
 * Precedence:
 * 1. [isOledMode] -> [TvGraphicsCapabilityTier.TIER_0_OLED_PURE]
 * 2. [isFramePressured] -> [TvGraphicsCapabilityTier.TIER_1_STICK_60FPS]
 * 3. API 36+ & RAM >= 3.5 GB -> [TvGraphicsCapabilityTier.TIER_3_TV16_AGSL]
 * 4. API 31+ & RAM >= 3.0 GB -> [TvGraphicsCapabilityTier.TIER_2_BLUR]
 * 5. Otherwise -> [TvGraphicsCapabilityTier.TIER_1_STICK_60FPS]
 */
fun classifyTvGraphicsTier(
    sdkInt: Int,
    totalRamMb: Int,
    isOledMode: Boolean = false,
    isFramePressured: Boolean = false,
): TvGraphicsCapabilityTier = when {
    isOledMode -> TvGraphicsCapabilityTier.TIER_0_OLED_PURE
    isFramePressured -> TvGraphicsCapabilityTier.TIER_1_STICK_60FPS
    sdkInt >= TV_TIER_3_MIN_SDK && totalRamMb >= TV_TIER_3_MIN_RAM_MB -> TvGraphicsCapabilityTier.TIER_3_TV16_AGSL
    sdkInt >= TV_TIER_2_MIN_SDK && totalRamMb >= TV_TIER_2_MIN_RAM_MB -> TvGraphicsCapabilityTier.TIER_2_BLUR
    else -> TvGraphicsCapabilityTier.TIER_1_STICK_60FPS
}

/** CompositionLocal carrying the active [TvGraphicsCapabilityTier] for TV surfaces. */
val LocalFaserfTvGraphicsTier = staticCompositionLocalOf { TvGraphicsCapabilityTier.TIER_1_STICK_60FPS }

/** Reads total physical RAM in MB via [ActivityManager.MemoryInfo] without throwing. */
fun readDeviceTotalRamMb(context: Context): Int = runCatching {
    val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return@runCatching 0
    val info = ActivityManager.MemoryInfo()
    am.getMemoryInfo(info)
    (info.totalMem / (1024L * 1024L)).toInt().coerceAtLeast(0)
}.getOrDefault(0)

/** Detects the runtime [TvGraphicsCapabilityTier] for the current Android TV device. */
fun detectTvGraphicsTier(
    context: Context,
    isOledMode: Boolean = false,
    isFramePressured: Boolean = false,
): TvGraphicsCapabilityTier = classifyTvGraphicsTier(
    sdkInt = Build.VERSION.SDK_INT,
    totalRamMb = readDeviceTotalRamMb(context),
    isOledMode = isOledMode,
    isFramePressured = isFramePressured,
)

@Composable
fun rememberTvGraphicsCapabilityTier(
    isOledMode: Boolean = false,
    isFramePressured: Boolean = false,
): TvGraphicsCapabilityTier {
    val context = LocalContext.current
    return remember(context, isOledMode, isFramePressured) {
        detectTvGraphicsTier(
            context = context,
            isOledMode = isOledMode,
            isFramePressured = isFramePressured,
        )
    }
}

/**
 * Progressive TV surface modifier applying AGSL Liquid Glass on TV 16 (tier 3),
 * frosted RenderEffect surface on API 31–35 (tier 2), zero-blur multi-stop translucent gradient
 * glass on 60 fps sticks (tier 1), and pure true-black zero-glow OLED on tier 0.
 */
fun Modifier.tvAdaptiveGlass(
    tier: TvGraphicsCapabilityTier,
    shape: Shape = RoundedCornerShape(FaserfGlass.RadiusLg),
    depthDp: Float = 96f,
    pressProgress: Float = 0f,
    baseFill: Color = Color.Unspecified,
): Modifier = composed {
    val colorScheme = MaterialTheme.colorScheme
    val resolvedFill = if (baseFill != Color.Unspecified) baseFill else colorScheme.surfaceContainerHigh
    when (tier) {
        TvGraphicsCapabilityTier.TIER_3_TV16_AGSL -> faserfLiquidGlass(
            tier = FaserfGlassTier.ULTRA_LENS,
            depthDp = depthDp,
            pressProgress = pressProgress,
            shape = shape,
            baseFill = resolvedFill,
        )

        TvGraphicsCapabilityTier.TIER_2_BLUR -> faserfLiquidGlass(
            tier = FaserfGlassTier.FROST_BLUR,
            depthDp = depthDp,
            pressProgress = pressProgress,
            shape = shape,
            baseFill = resolvedFill,
        )

        TvGraphicsCapabilityTier.TIER_1_STICK_60FPS -> this
            .clip(shape)
            .background(
                Brush.verticalGradient(
                    colorStops = arrayOf(
                        0.0f to resolvedFill.copy(alpha = 0.86f),
                        0.48f to colorScheme.surfaceContainer.copy(alpha = 0.78f),
                        1.0f to colorScheme.surface.copy(alpha = 0.72f),
                    ),
                ),
                shape = shape,
            )
            .border(1.dp, colorScheme.outlineVariant, shape)

        TvGraphicsCapabilityTier.TIER_0_OLED_PURE -> this
            .clip(shape)
            .background(FaserfOledColors.Surface, shape)
            .border(1.dp, FaserfOledColors.Border, shape)
    }
}
