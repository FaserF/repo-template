// SPDX-License-Identifier: MIT
package de.faserf.designsystem.media

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.QueuePlayNext
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import kotlin.math.abs

enum class TrackSwipeAction {
    NONE,
    PLAY_NEXT,
    ADD_TO_QUEUE,
}

/** Pure swipe classifier: right reveals Play Next, left reveals Add to Queue. */
fun resolveTrackSwipeAction(
    offsetPx: Float,
    thresholdPx: Float = 88f,
): TrackSwipeAction = when {
    offsetPx >= thresholdPx -> TrackSwipeAction.PLAY_NEXT
    offsetPx <= -thresholdPx -> TrackSwipeAction.ADD_TO_QUEUE
    else -> TrackSwipeAction.NONE
}

/**
 * Spring-animated swipeable track row: swipe right to Play Next, swipe left to Add to Queue,
 * with a single haptic tick on threshold crossing and smooth spring settle back to `0f`.
 */
@Composable
fun SwipeableTrackRow(
    onPlayNext: () -> Unit,
    onAddToQueue: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val density = LocalDensity.current
    val maxOffsetPx = remember(density) { with(density) { 136.dp.toPx() } }
    val thresholdPx = remember(density) { with(density) { 78.dp.toPx() } }
    val offsetX = remember { Animatable(0f) }
    var armedAction by remember { mutableStateOf(TrackSwipeAction.NONE) }

    val springSpec = remember {
        spring<Float>(dampingRatio = 0.78f, stiffness = 460f, visibilityThreshold = 0.5f)
    }

    Box(modifier = modifier.fillMaxWidth()) {
        val currentOffset = offsetX.value
        if (abs(currentOffset) > 2f) {
            val revealRight = currentOffset > 0f
            val active = armedAction != TrackSwipeAction.NONE
            val bgColor = if (revealRight) {
                Color(0xFF0EA5E9).copy(alpha = if (active) 0.90f else 0.42f)
            } else {
                Color(0xFF22C55E).copy(alpha = if (active) 0.90f else 0.42f)
            }
            Row(
                modifier = Modifier
                    .matchParentSize()
                    .clip(RoundedCornerShape(16.dp))
                    .background(bgColor)
                    .padding(horizontal = 18.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = if (revealRight) Arrangement.Start else Arrangement.End,
            ) {
                if (revealRight) {
                    Icon(Icons.Rounded.QueuePlayNext, null, tint = Color.White, modifier = Modifier.size(20.dp))
                    Text(
                        "  Play Next",
                        color = Color.White,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                } else {
                    Text(
                        "Queue  ",
                        color = Color.White,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Icon(Icons.AutoMirrored.Rounded.PlaylistAdd, null, tint = Color.White, modifier = Modifier.size(20.dp))
                }
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .graphicsLayer { translationX = offsetX.value }
                .pointerInput(enabled, maxOffsetPx, thresholdPx) {
                    if (!enabled) return@pointerInput
                    detectHorizontalDragGestures(
                        onDragEnd = {
                            val action = resolveTrackSwipeAction(offsetX.value, thresholdPx)
                            when (action) {
                                TrackSwipeAction.PLAY_NEXT -> onPlayNext()
                                TrackSwipeAction.ADD_TO_QUEUE -> onAddToQueue()
                                TrackSwipeAction.NONE -> Unit
                            }
                            armedAction = TrackSwipeAction.NONE
                            scope.launch { offsetX.animateTo(0f, springSpec) }
                        },
                        onDragCancel = {
                            armedAction = TrackSwipeAction.NONE
                            scope.launch { offsetX.animateTo(0f, springSpec) }
                        },
                        onHorizontalDrag = { change, dragAmount ->
                            val next = (offsetX.value + dragAmount).coerceIn(-maxOffsetPx, maxOffsetPx)
                            val nextAction = resolveTrackSwipeAction(next, thresholdPx)
                            if (nextAction != armedAction && nextAction != TrackSwipeAction.NONE) {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                            armedAction = nextAction
                            scope.launch { offsetX.snapTo(next) }
                            if (abs(next) > 8f) change.consume()
                        },
                    )
                },
        ) {
            content()
        }
    }
}
