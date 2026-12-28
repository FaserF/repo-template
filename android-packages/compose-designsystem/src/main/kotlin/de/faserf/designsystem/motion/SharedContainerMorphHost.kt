package de.faserf.designsystem.motion

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import de.faserf.designsystem.glass.FaserfGlassTier
import de.faserf.designsystem.glass.LocalFaserfGlassTier
import kotlin.math.max
import kotlin.math.min

/**
 * Tracks the last clicked origin [Rect] in root coordinates so overlays, folders,
 * and sheets can morph fluidly out of their triggering icon, card, or pill.
 */
@Stable
class MorphOriginRegistry {
    private val origins = mutableStateMapOf<String, Rect>()
    var lastOrigin: Rect? by mutableStateOf(null)
        private set

    fun record(key: String, rect: Rect?) {
        if (rect == null || rect.width <= 1f || rect.height <= 1f) return
        origins[key] = rect
        lastOrigin = rect
    }

    fun get(key: String): Rect? = origins[key]

    fun clearLast() {
        lastOrigin = null
    }
}

val LocalMorphOriginRegistry = compositionLocalOf { MorphOriginRegistry() }

/** Convenience modifier to record a composable's root bounds on placement. */
fun Modifier.trackMorphOrigin(key: String, registry: MorphOriginRegistry): Modifier =
    onGloballyPositioned { coords ->
        if (coords.isAttached) {
            registry.record(key, coords.boundsInRoot())
        }
    }

/**
 * Pure geometry math for [SharedContainerMorphHost], kept unit-testable without Compose UI.
 */
data class ContainerMorphFrame(
    val scaleX: Float,
    val scaleY: Float,
    val translationX: Float,
    val translationY: Float,
    val alpha: Float,
    val cornerRadiusFraction: Float,
    val scrimAlpha: Float,
)

object ContainerMorphMath {
    const val MIN_PREDICTIVE_BACK_SCALE = 0.88f

    fun computeFrame(
        openProgress: Float,
        predictiveBackProgress: Float,
        originLeft: Float?,
        originTop: Float?,
        originWidth: Float?,
        originHeight: Float?,
        containerWidth: Float,
        containerHeight: Float,
        maxScrimAlpha: Float = 0.56f,
    ): ContainerMorphFrame {
        val open = openProgress.coerceIn(0f, 1f)
        val back = predictiveBackProgress.coerceIn(0f, 1f)
        val effectiveOpen = (open * (1f - back * 0.28f)).coerceIn(0f, 1f)
        val backScale = 1f - back * (1f - MIN_PREDICTIVE_BACK_SCALE)

        val hasValidOrigin = originLeft != null && originTop != null &&
            originWidth != null && originHeight != null &&
            originWidth > 8f && originHeight > 8f &&
            containerWidth > 16f && containerHeight > 16f

        if (!hasValidOrigin) {
            val baseScale = (0.92f + 0.08f * effectiveOpen) * backScale
            return ContainerMorphFrame(
                scaleX = baseScale,
                scaleY = baseScale,
                translationX = 0f,
                translationY = (1f - effectiveOpen) * 42f + back * 28f,
                alpha = effectiveOpen.coerceIn(0f, 1f),
                cornerRadiusFraction = max(1f - effectiveOpen, back * 0.9f).coerceIn(0f, 1f),
                scrimAlpha = (effectiveOpen * (1f - back * 0.6f) * maxScrimAlpha).coerceIn(0f, maxScrimAlpha),
            )
        }

        val cx = containerWidth / 2f
        val cy = containerHeight / 2f
        val ox = originLeft!! + originWidth!! / 2f
        val oy = originTop!! + originHeight!! / 2f
        val startScaleX = (originWidth / containerWidth).coerceIn(0.18f, 1f)
        val startScaleY = (originHeight / containerHeight).coerceIn(0.14f, 1f)
        val unifiedStart = min(startScaleX, startScaleY).coerceIn(0.18f, 0.94f)
        val scale = (unifiedStart + (1f - unifiedStart) * effectiveOpen) * backScale
        val inv = 1f - effectiveOpen
        val tx = (ox - cx) * inv
        val ty = (oy - cy) * inv
        return ContainerMorphFrame(
            scaleX = scale,
            scaleY = scale,
            translationX = tx,
            translationY = ty,
            alpha = (0.15f + 0.85f * effectiveOpen).coerceIn(0f, 1f),
            cornerRadiusFraction = max(inv, back).coerceIn(0f, 1f),
            scrimAlpha = (effectiveOpen * (1f - back * 0.65f) * maxScrimAlpha).coerceIn(0f, maxScrimAlpha),
        )
    }
}

/**
 * Hardware-accelerated (`graphicsLayer` + `drawBehind`) origin-Rect container morph host
 * with continuous predictive-back scrubbing and zero composition-phase frame reads.
 */
@Composable
fun SharedContainerMorphHost(
    visible: Boolean,
    modifier: Modifier = Modifier,
    originRectInRoot: Rect? = null,
    predictiveBackProgress: () -> Float = { 0f },
    scrimColor: Color = Color(0xFF020617),
    maxScrimAlpha: Float = 0.56f,
    collapsedCornerRadius: Dp = 28.dp,
    glassTier: FaserfGlassTier = LocalFaserfGlassTier.current,
    onDismissComplete: () -> Unit = {},
    content: @Composable () -> Unit,
) {
    val progress = remember { Animatable(if (visible) 1f else 0f) }
    var keepMounted by remember { mutableStateOf(visible) }

    LaunchedEffect(visible, glassTier) {
        if (visible) {
            keepMounted = true
            val spec: androidx.compose.animation.core.FiniteAnimationSpec<Float> =
                if (glassTier == FaserfGlassTier.OLED_ZERO_BLUR) {
                    FaserfMotion.fastTween()
                } else {
                    FaserfMotion.containerMorph()
                }
            progress.animateTo(1f, spec)
        } else if (keepMounted) {
            val spec: androidx.compose.animation.core.FiniteAnimationSpec<Float> =
                if (glassTier == FaserfGlassTier.OLED_ZERO_BLUR) {
                    FaserfMotion.fastTween()
                } else {
                    FaserfMotion.predictiveBack()
                }
            progress.animateTo(0f, spec)
            keepMounted = false
            onDismissComplete()
        }
    }

    if (!keepMounted && !visible) return

    val scrimInteraction = remember { MutableInteractionSource() }
    Box(
        modifier = modifier
            .fillMaxSize()
            .clickable(interactionSource = scrimInteraction, indication = null, onClick = {})
            .drawBehind {
                val frame = ContainerMorphMath.computeFrame(
                    openProgress = progress.value,
                    predictiveBackProgress = predictiveBackProgress(),
                    originLeft = originRectInRoot?.left,
                    originTop = originRectInRoot?.top,
                    originWidth = originRectInRoot?.width,
                    originHeight = originRectInRoot?.height,
                    containerWidth = size.width,
                    containerHeight = size.height,
                    maxScrimAlpha = maxScrimAlpha,
                )
                if (frame.scrimAlpha > 0.004f) {
                    drawRect(color = scrimColor.copy(alpha = frame.scrimAlpha))
                }
            },
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val pBack = predictiveBackProgress()
                    if (progress.value >= 0.999f && pBack <= 0.001f) {
                        scaleX = 1f
                        scaleY = 1f
                        translationX = 0f
                        translationY = 0f
                        alpha = 1f
                        clip = false
                        return@graphicsLayer
                    }
                    val frame = ContainerMorphMath.computeFrame(
                        openProgress = progress.value,
                        predictiveBackProgress = pBack,
                        originLeft = originRectInRoot?.left,
                        originTop = originRectInRoot?.top,
                        originWidth = originRectInRoot?.width,
                        originHeight = originRectInRoot?.height,
                        containerWidth = size.width,
                        containerHeight = size.height,
                        maxScrimAlpha = maxScrimAlpha,
                    )
                    transformOrigin = TransformOrigin.Center
                    scaleX = frame.scaleX
                    scaleY = frame.scaleY
                    translationX = frame.translationX
                    translationY = frame.translationY
                    alpha = frame.alpha
                    val r = collapsedCornerRadius * frame.cornerRadiusFraction
                    if (r.value > 0.5f) {
                        shape = RoundedCornerShape(r)
                        clip = true
                    } else {
                        clip = false
                    }
                },
        ) {
            content()
        }
    }
}

/** Light scrim helper for drawers/sheets that want a simple slide + predictive back scale. */
@Composable
fun PredictiveBackScrimFrame(
    predictiveBackProgress: () -> Float,
    modifier: Modifier = Modifier,
    scrimColor: Color = Color(0xFF020617),
    maxScrimAlpha: Float = 0.5f,
    cornerRadius: Dp = 24.dp,
    content: @Composable () -> Unit,
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Transparent)
            .drawBehind {
                val p = predictiveBackProgress().coerceIn(0f, 1f)
                val alpha = maxScrimAlpha * (1f - p * 0.65f)
                if (alpha > 0.004f) drawRect(scrimColor.copy(alpha = alpha))
            },
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val p = predictiveBackProgress().coerceIn(0f, 1f)
                    val s = 1f - p * (1f - ContainerMorphMath.MIN_PREDICTIVE_BACK_SCALE)
                    scaleX = s
                    scaleY = s
                    alpha = 1f - p * 0.25f
                    if (p > 0.01f) {
                        shape = RoundedCornerShape(cornerRadius * p)
                        clip = true
                    }
                },
        ) {
            content()
        }
    }
}
