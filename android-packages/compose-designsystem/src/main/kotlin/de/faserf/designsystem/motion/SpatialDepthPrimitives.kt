// SPDX-License-Identifier: MIT
package de.faserf.designsystem.motion

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import de.faserf.designsystem.dpad.rememberIsReducedMotion
import de.faserf.designsystem.glass.FaserfGlass
import de.faserf.designsystem.glass.FaserfGlassTier
import de.faserf.designsystem.glass.LocalFaserfGlassTier
import de.faserf.designsystem.tokens.LocalFaserfIsDark
import de.faserf.designsystem.tokens.LocalFaserfIsOled
import de.faserf.tokens.FaserfSpatialTokens
import de.faserf.tokens.SpatialDepthMode

/** Active user-selected spatial depth mode (`OFF` / `SUBTLE` / `CINEMA`) propagated across the app. */
val LocalFaserfSpatialDepthMode = staticCompositionLocalOf { SpatialDepthMode.SUBTLE }

/**
 * Applies restrained multi-layer elevation shadow and a crisp top-leading specular glass rim.
 * Completely flat (zero shadow/rim) on `SpatialDepthMode.OFF` or OLED tiers.
 */
fun Modifier.faserfSpatialShadow(
    shape: Shape = RoundedCornerShape(FaserfGlass.RadiusLg),
    mode: SpatialDepthMode? = null,
    elevated: Boolean = false,
): Modifier = composed {
    val activeMode = mode ?: LocalFaserfSpatialDepthMode.current
    val tier = LocalFaserfGlassTier.current
    val isOled = tier == FaserfGlassTier.OLED_ZERO_BLUR || LocalFaserfIsOled.current
    val isDark = LocalFaserfIsDark.current
    val intensity = FaserfSpatialTokens.resolveEffectiveIntensity(
        mode = activeMode,
        isOled = isOled,
    )
    if (intensity <= 0f) return@composed this

    val spec = FaserfSpatialTokens.specFor(activeMode)
    val elevMultiplier = if (elevated) 1.35f else 0.72f
    val elevationDp = (spec.elevationDp * elevMultiplier * intensity).dp
    val rimAlpha = (if (isDark) FaserfSpatialTokens.RimAlphaDark else FaserfSpatialTokens.RimAlphaLight) *
        (if (elevated) 1.25f else 0.9f) * intensity

    this
        .graphicsLayer {
            shadowElevation = elevationDp.toPx()
            this.shape = shape
            ambientShadowColor = Color.Black.copy(alpha = spec.shadowAlphaAmbient * intensity)
            spotShadowColor = Color.Black.copy(alpha = spec.shadowAlphaKey * intensity)
            clip = false
        }
        .drawWithContent {
            drawContent()
            val outline = shape.createOutline(size, layoutDirection, this)
            drawOutline(
                outline = outline,
                brush = Brush.linearGradient(
                    colors = listOf(
                        Color.White.copy(alpha = rimAlpha.coerceIn(0f, 0.7f)),
                        Color.White.copy(alpha = (rimAlpha * 0.22f).coerceIn(0f, 0.25f)),
                        Color.Transparent,
                    ),
                    start = Offset(0f, 0f),
                    end = Offset(0f, size.height * 0.55f),
                ),
                style = Stroke(width = 1.dp.toPx()),
            )
        }
}

/**
 * Lifecycle-bound gyro/gravity micro-parallax (`3–6dp`) strictly inside `graphicsLayer`
 * (zero recompositions, zero background battery drain). Completely flat on `OFF`, OLED, or reduced motion.
 */
fun Modifier.faserfGyroParallax(
    sensorState: ParallaxSensorState,
    depthScale: Float = 1f,
    mode: SpatialDepthMode? = null,
): Modifier = composed {
    val activeMode = mode ?: LocalFaserfSpatialDepthMode.current
    val tier = LocalFaserfGlassTier.current
    val isOled = tier == FaserfGlassTier.OLED_ZERO_BLUR || LocalFaserfIsOled.current
    val reducedMotion = rememberIsReducedMotion()
    val intensity = FaserfSpatialTokens.resolveEffectiveIntensity(
        mode = activeMode,
        isOled = isOled,
        reducedMotion = reducedMotion,
    )
    if (intensity <= 0f) return@composed this

    val maxDp = FaserfSpatialTokens.specFor(activeMode).parallaxPhoneDp * depthScale * intensity
    this.graphicsLayer {
        val maxPx = maxDp.dp.toPx()
        translationX = (-sensorState.tiltX * maxPx).coerceIn(-maxPx, maxPx)
        translationY = (sensorState.tiltY * maxPx * 0.75f).coerceIn(-maxPx, maxPx)
    }
}

/**
 * Brief, restrained 3D tilt impulse (`1.8°–2.5°`) on TV focus gain that settles cleanly back to `0°`.
 * Guarantees zero continuous idle wobbling while preserving a tactile Apple TV-like lift.
 */
fun Modifier.faserfSpatialTiltImpulse(
    focused: Boolean,
    mode: SpatialDepthMode? = null,
    directionBias: Float = 1f,
): Modifier = composed {
    val activeMode = mode ?: LocalFaserfSpatialDepthMode.current
    val tier = LocalFaserfGlassTier.current
    val isOled = tier == FaserfGlassTier.OLED_ZERO_BLUR || LocalFaserfIsOled.current
    val reducedMotion = rememberIsReducedMotion()
    val intensity = FaserfSpatialTokens.resolveEffectiveIntensity(
        mode = activeMode,
        isOled = isOled,
        reducedMotion = reducedMotion,
    )
    if (intensity <= 0f) return@composed this

    val impulse = remember { Animatable(0f) }
    val targetDeg = FaserfSpatialTokens.specFor(activeMode).focusTiltDeg * intensity

    LaunchedEffect(focused, targetDeg) {
        if (focused && targetDeg > 0f) {
            impulse.snapTo(targetDeg)
            impulse.animateTo(
                targetValue = 0f,
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioMediumBouncy,
                    stiffness = Spring.StiffnessMediumLow,
                ),
            )
        } else {
            impulse.animateTo(0f, animationSpec = FaserfMotion.fastTween())
        }
    }

    this.graphicsLayer {
        val deg = impulse.value
        if (kotlin.math.abs(deg) > 0.02f) {
            rotationX = deg * 0.55f
            rotationY = deg * directionBias * 0.85f
            cameraDistance = (FaserfSpatialTokens.PerspectivePx / 90f).coerceAtLeast(12f) * density
        }
    }
}
