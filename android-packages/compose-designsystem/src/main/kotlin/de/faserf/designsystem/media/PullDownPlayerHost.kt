// SPDX-License-Identifier: MIT
package de.faserf.designsystem.media

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.dp
import de.faserf.designsystem.dpad.rememberIsReducedMotion
import kotlinx.coroutines.launch

/** Normalized pull-down progress in `[0f, 1f]`. */
fun pullDownProgress(dragOffsetPx: Float, containerHeightPx: Float): Float =
    (dragOffsetPx.coerceAtLeast(0f) / containerHeightPx.coerceAtLeast(1f)).coerceIn(0f, 1f)

/** Pure dismissal threshold classifier for vertical player drag-to-dismiss gestures. */
fun shouldDismissPullDown(
    dragOffsetPx: Float,
    velocityPxPerSec: Float,
    containerHeightPx: Float,
): Boolean {
    if (dragOffsetPx <= 0f) return false
    val distTrigger = dragOffsetPx >= containerHeightPx.coerceAtLeast(1f) * 0.24f
    val flingTrigger = velocityPxPerSec >= 1_100f && dragOffsetPx > 32f
    return distTrigger || flingTrigger
}

/**
 * Vertical drag-to-dismiss spring container for fullscreen mobile players.
 * Smoothly translates downward, morphs top corners (`0.dp -> 28.dp`), subtly scales (`1f -> 0.94f`),
 * and springs back cleanly instead of snapping to `0f`.
 */
@Composable
fun PullDownPlayerHost(
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable BoxScope.() -> Unit,
) {
    val scope = rememberCoroutineScope()
    val reducedMotion = rememberIsReducedMotion()
    val offsetY = remember { Animatable(0f) }
    var containerHeightPx by remember { mutableFloatStateOf(1_200f) }
    val velocityTracker = remember { VelocityTracker() }

    val settleSpring = remember {
        spring<Float>(dampingRatio = 0.82f, stiffness = 420f, visibilityThreshold = 0.5f)
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .onSizeChanged { containerHeightPx = it.height.toFloat().coerceAtLeast(1f) }
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                detectVerticalDragGestures(
                    onDragStart = {
                        velocityTracker.resetTracking()
                    },
                    onDragEnd = {
                        val velY = velocityTracker.calculateVelocity().y
                        val current = offsetY.value
                        if (shouldDismissPullDown(current, velY, containerHeightPx)) {
                            scope.launch {
                                if (reducedMotion) {
                                    onDismiss()
                                    offsetY.snapTo(0f)
                                } else {
                                    offsetY.animateTo(containerHeightPx, settleSpring)
                                    onDismiss()
                                    offsetY.snapTo(0f)
                                }
                            }
                        } else {
                            scope.launch {
                                if (reducedMotion) offsetY.snapTo(0f)
                                else offsetY.animateTo(0f, settleSpring)
                            }
                        }
                    },
                    onDragCancel = {
                        scope.launch {
                            if (reducedMotion) offsetY.snapTo(0f)
                            else offsetY.animateTo(0f, settleSpring)
                        }
                    },
                    onVerticalDrag = { change, dragAmount ->
                        val next = (offsetY.value + dragAmount).coerceAtLeast(0f)
                        if (next > 0f || dragAmount > 0f) {
                            velocityTracker.addPosition(change.uptimeMillis, change.position)
                            scope.launch { offsetY.snapTo(next) }
                        }
                    },
                )
            }
            .graphicsLayer {
                val p = pullDownProgress(offsetY.value, containerHeightPx)
                translationY = offsetY.value
                val s = 1f - 0.06f * p
                scaleX = s
                scaleY = s
                val radiusPx = (28.dp.toPx() * p)
                shape = RoundedCornerShape(topStart = radiusPx.toDp(), topEnd = radiusPx.toDp())
                clip = p > 0.005f
            }
            .clip(RoundedCornerShape(topStart = 0.dp, topEnd = 0.dp)),
        content = content,
    )
}
