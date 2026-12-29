// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.designsystem.media

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import de.faserf.designsystem.dpad.faserfFocus
import de.faserf.designsystem.tv.LocalFaserfTvGraphicsTier
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/** Gesture outcome for Phone mini-player swipe navigation. */
enum class MiniPlayerSwipeOutcome {
    NONE,
    SKIP_NEXT,
    SKIP_PREV,
    EXPAND,
}

/** Pure swipe classifier for Phone mini-player horizontal/vertical gestures. */
fun resolveMiniPlayerSwipe(
    totalDx: Float,
    totalDy: Float,
    thresholdPx: Float = 90f,
): MiniPlayerSwipeOutcome {
    val ax = abs(totalDx)
    val ay = abs(totalDy)
    return when {
        ay > ax && totalDy < -thresholdPx -> MiniPlayerSwipeOutcome.EXPAND
        ax >= ay && totalDx < -thresholdPx -> MiniPlayerSwipeOutcome.SKIP_NEXT
        ax >= ay && totalDx > thresholdPx -> MiniPlayerSwipeOutcome.SKIP_PREV
        else -> MiniPlayerSwipeOutcome.NONE
    }
}

/**
 * M3 Expressive wavy progress scrubber inspired by PixelMusic / Android 16 Media controls.
 * Animates a smooth sine wave along the played track while playing, and flattens gracefully
 * when paused (or on low-power TV hardware without blur support).
 */
@Composable
fun ExpressiveWavyScrubber(
    positionMs: Long,
    durationMs: Long,
    isPlaying: Boolean,
    onSeekMs: (Long) -> Unit,
    modifier: Modifier = Modifier,
    accentColor: Color = MaterialTheme.colorScheme.primary,
    trackColor: Color = Color.White.copy(alpha = 0.24f),
    isTv: Boolean = false,
) {
    val tier = LocalFaserfTvGraphicsTier.current
    val safeDur = durationMs.coerceAtLeast(1L)
    val progress = (positionMs.toFloat() / safeDur.toFloat()).coerceIn(0f, 1f)
    var dragging by remember { mutableStateOf(false) }
    var dragFrac by remember { mutableFloatStateOf(progress) }
    val displayFrac = if (dragging) dragFrac else progress

    val animateWave = isPlaying && (!isTv || tier.supportsRenderEffectBlur)
    val waveAmp by animateFloatAsState(
        targetValue = if (animateWave) 1.0f else 0.0f,
        animationSpec = tween(260),
        label = "wavyAmp",
    )
    val inf = rememberInfiniteTransition(label = "wavyPhase")
    val phase by inf.animateFloat(
        initialValue = 0f,
        targetValue = (2.0 * PI).toFloat(),
        animationSpec = infiniteRepeatable(tween(1_350, easing = LinearEasing), RepeatMode.Restart),
        label = "wavyPhaseVal",
    )

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(28.dp)
            .let { if (isTv) it.faserfFocus(RoundedCornerShape(8.dp), accent = Color.White) else it }
            .pointerInput(safeDur) {
                detectTapGestures { offset ->
                    val frac = (offset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                    onSeekMs((frac * safeDur).toLong())
                }
            }
            .pointerInput(safeDur) {
                detectHorizontalDragGestures(
                    onDragStart = { off ->
                        dragging = true
                        dragFrac = (off.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                    },
                    onDragEnd = {
                        dragging = false
                        onSeekMs((dragFrac * safeDur).toLong())
                    },
                    onDragCancel = { dragging = false },
                    onHorizontalDrag = { change, _ ->
                        dragFrac = (change.position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                    },
                )
            },
    ) {
        val midY = size.height / 2f
        val thumbX = size.width * displayFrac
        val strokePx = 4.dp.toPx()

        // Remaining flat track
        if (thumbX < size.width) {
            drawLine(
                color = trackColor,
                start = Offset(thumbX, midY),
                end = Offset(size.width, midY),
                strokeWidth = strokePx * 0.78f,
                cap = StrokeCap.Round,
            )
        }

        // Played wavy segment
        if (thumbX > 2f) {
            val path = Path()
            val ampPx = 4.5.dp.toPx() * waveAmp
            val waveLenPx = 28.dp.toPx()
            val stepPx = 4f
            var x = 0f
            path.moveTo(0f, midY + sin(phase) * ampPx)
            while (x <= thumbX) {
                val y = midY + sin((x / waveLenPx) * (2f * PI.toFloat()) + phase) * ampPx
                path.lineTo(x, y)
                x += stepPx
            }
            drawPath(
                path = path,
                color = accentColor,
                style = Stroke(width = strokePx, cap = StrokeCap.Round),
            )
        }

        // Playhead thumb pill
        drawCircle(
            color = accentColor,
            radius = if (dragging) 9.dp.toPx() else 7.dp.toPx(),
            center = Offset(thumbX.coerceIn(7.dp.toPx(), size.width - 7.dp.toPx()), midY),
        )
    }
}
