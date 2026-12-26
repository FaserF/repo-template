// SPDX-License-Identifier: MIT
package de.faserf.designsystem.motion

import android.view.HapticFeedbackConstants
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import de.faserf.designsystem.dpad.rememberIsReducedMotion
import de.faserf.designsystem.glass.FaserfGlassTier
import de.faserf.designsystem.glass.LocalFaserfGlassTier
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

const val FASERF_PRESSED_SCALE = 0.965f
const val FASERF_PRESSED_CORNER_SCALE = 0.5f

/** Pure JVM-testable helper for expressive corner-radius tightening under press. */
fun pressedCornerFactor(progress: Float, minScale: Float = FASERF_PRESSED_CORNER_SCALE): Float {
    val clamped = progress.coerceIn(0f, 1f)
    return 1f + (minScale - 1f) * clamped
}

@Composable
fun rememberPressScale(
    interactionSource: InteractionSource,
    enabled: Boolean = true,
    pressedScale: Float = FASERF_PRESSED_SCALE,
    label: String = "faserf_press_scale",
): State<Float> {
    val pressed by interactionSource.collectIsPressedAsState()
    val reducedMotion = rememberIsReducedMotion()
    val tier = LocalFaserfGlassTier.current
    val staticMode = reducedMotion || tier == FaserfGlassTier.OLED_ZERO_BLUR
    return animateFloatAsState(
        targetValue = if (enabled && pressed && !staticMode) pressedScale else 1f,
        animationSpec = when {
            staticMode -> snap()
            tier == FaserfGlassTier.TV_TONAL_GLASS -> FaserfMotion.fastTween()
            else -> spring(
                dampingRatio = Spring.DampingRatioMediumBouncy,
                stiffness = Spring.StiffnessMedium,
            )
        },
        label = label,
    )
}

@Composable
fun Modifier.pressScale(
    interactionSource: InteractionSource,
    enabled: Boolean = true,
    pressedScale: Float = FASERF_PRESSED_SCALE,
    label: String = "faserf_press_scale",
): Modifier {
    val scale = rememberPressScale(interactionSource, enabled, pressedScale, label)
    return graphicsLayer {
        scaleX = scale.value
        scaleY = scale.value
    }
}

@Composable
fun rememberPressProgress(
    interactionSource: InteractionSource,
    enabled: Boolean = true,
    label: String = "faserf_press_progress",
): State<Float> {
    val pressed by interactionSource.collectIsPressedAsState()
    val reducedMotion = rememberIsReducedMotion()
    val tier = LocalFaserfGlassTier.current
    val staticMode = reducedMotion || tier == FaserfGlassTier.OLED_ZERO_BLUR
    return animateFloatAsState(
        targetValue = if (enabled && pressed && !staticMode) 1f else 0f,
        animationSpec = when {
            staticMode -> snap()
            tier == FaserfGlassTier.TV_TONAL_GLASS -> FaserfMotion.fastTween()
            else -> spring(dampingRatio = 0.8f, stiffness = Spring.StiffnessMedium)
        },
        label = label,
    )
}

/** Morphs corner rounding down to 50% while pressed for Material 3 Expressive tactile feedback. */
@Composable
fun rememberPressShape(
    interactionSource: InteractionSource,
    shape: Shape,
    enabled: Boolean = true,
): Shape {
    val progress by rememberPressProgress(interactionSource, enabled)
    return remember(shape, progress) { shape.scaledForPress(progress) }
}

fun Shape.scaledForPress(progress: Float): Shape {
    if (this !is CornerBasedShape || progress <= 0f) return this
    val factor = pressedCornerFactor(progress)
    return copy(
        topStart = ScaledCornerSize(topStart, factor),
        topEnd = ScaledCornerSize(topEnd, factor),
        bottomEnd = ScaledCornerSize(bottomEnd, factor),
        bottomStart = ScaledCornerSize(bottomStart, factor),
    )
}

private data class ScaledCornerSize(val base: CornerSize, val factor: Float) : CornerSize {
    override fun toPx(shapeSize: Size, density: Density): Float = base.toPx(shapeSize, density) * factor
}

@Composable
fun rememberHapticClick(onClick: () -> Unit): () -> Unit {
    val view = LocalView.current
    return remember(view, onClick) {
        {
            view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            onClick()
        }
    }
}

private val PredictiveBackSlideDistance = 88.dp

/** Slides a bottom-anchored surface downward following the user's predictive back gesture. */
fun Modifier.predictiveBackSlide(progress: Animatable<Float, AnimationVector1D>): Modifier = graphicsLayer {
    translationY = FastOutSlowInEasing.transform(progress.value.coerceIn(0f, 1f)) *
        PredictiveBackSlideDistance.toPx()
}

/** Feeds Android 14-17+ predictive back gestures into [progress], snapping back if cancelled. */
@Composable
fun PredictiveBackSlideHandler(
    progress: Animatable<Float, AnimationVector1D>,
    enabled: Boolean = true,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val reducedMotion = rememberIsReducedMotion()
    val tier = LocalFaserfGlassTier.current
    val staticMode = reducedMotion || tier == FaserfGlassTier.OLED_ZERO_BLUR
    PredictiveBackHandler(enabled = enabled) { events ->
        try {
            events.collect { event -> progress.snapTo(event.progress) }
            onBack()
        } catch (cancel: CancellationException) {
            scope.launch {
                if (staticMode) progress.snapTo(0f) else progress.animateTo(0f)
            }
            throw cancel
        }
    }
}
