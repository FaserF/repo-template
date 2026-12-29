package de.faserf.designsystem.components

import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import de.faserf.designsystem.dpad.rememberIsReducedMotion
import de.faserf.designsystem.motion.FaserfMotion
import de.faserf.designsystem.tokens.FaserfMotionTokens
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * Critically damped mini-to-full player sheet host (`d=1.0, k=195`, backdrop scale `0.92`,
 * corner radius `28.dp`, scrim max alpha `0.50f`, fling threshold `1000 px/s`).
 * Includes interactive [PredictiveBackHandler] driving smooth gesture dismissal progress.
 */
@Composable
fun MorphingPlayerSheetHost(
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    backdrop: @Composable BoxScope.() -> Unit,
    sheet: @Composable BoxScope.() -> Unit,
    modifier: Modifier = Modifier,
) {
    var dragOffsetPx by remember { mutableFloatStateOf(0f) }
    val backAnim = remember { Animatable(0f) }
    val backProgress = backAnim.value
    val scope = rememberCoroutineScope()
    val reducedMotion = rememberIsReducedMotion()

    PredictiveBackHandler(enabled = expanded) { events ->
        try {
            events.collect { event -> backAnim.snapTo(event.progress.coerceIn(0f, 1f)) }
            backAnim.snapTo(0f)
            onExpandedChange(false)
        } catch (cancel: CancellationException) {
            scope.launch {
                if (reducedMotion) backAnim.snapTo(0f)
                else backAnim.animateTo(0f, spring(dampingRatio = 0.86f, stiffness = 480f, visibilityThreshold = 0.001f))
            }
            throw cancel
        }
    }

    val rawProgress by animateFloatAsState(
        targetValue = if (expanded) 1f else 0f,
        animationSpec = FaserfMotion.playerSheet(),
        label = "player_sheet_progress",
    )
    val progress = (rawProgress * (1f - backProgress * 0.65f)).coerceIn(0f, 1f)
    val backdropScale = 1f - (1f - FaserfMotionTokens.SheetBackdropScale) * progress
    val backdropRadius by animateDpAsState(
        targetValue = if (expanded) 28.dp else 0.dp,
        animationSpec = FaserfMotion.playerSheet(),
        label = "player_backdrop_radius",
    )

    Box(modifier = modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = backdropScale
                    scaleY = backdropScale
                    shape = RoundedCornerShape(backdropRadius)
                    clip = progress > 0.01f
                },
            content = backdrop,
        )
        if (progress > 0.001f) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.50f * progress)),
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        val backSlide = backProgress * size.height * 0.35f
                        translationY = (1f - rawProgress) * size.height + dragOffsetPx.coerceAtLeast(0f) + backSlide
                        val backScale = 1f - backProgress * 0.06f
                        scaleX = backScale
                        scaleY = backScale
                        alpha = progress.coerceIn(0f, 1f)
                    }
                    .clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
                    .pointerInput(expanded) {
                        detectVerticalDragGestures(
                            onDragEnd = {
                                if (dragOffsetPx > 140f) onExpandedChange(false)
                                dragOffsetPx = 0f
                            },
                            onDragCancel = { dragOffsetPx = 0f },
                            onVerticalDrag = { _, dragAmount ->
                                dragOffsetPx = (dragOffsetPx + dragAmount).coerceAtLeast(0f)
                            },
                        )
                    },
                content = sheet,
            )
        }
    }
}
