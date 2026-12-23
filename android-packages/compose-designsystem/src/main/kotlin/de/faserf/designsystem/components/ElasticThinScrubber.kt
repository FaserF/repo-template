package de.faserf.designsystem.components

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import de.faserf.designsystem.motion.FaserfMotion

/**
 * Tap+drag elastic scrubber (7.dp -> 12.dp) with TV D-Pad +-10s/+-30s scrubbing.
 */
@Composable
fun ElasticThinScrubber(
    fraction: Float,
    durationMs: Long,
    onSeekFraction: (Float) -> Unit,
    modifier: Modifier = Modifier,
    activeColor: Color = Color.White,
    trackColor: Color = Color.White.copy(alpha = 0.24f),
) {
    var dragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(fraction) }
    var overStretch by remember { mutableFloatStateOf(0f) }

    val barHeight by animateDpAsState(
        targetValue = if (dragging) 12.dp else 7.dp,
        animationSpec = FaserfMotion.spatialSnappy(),
        label = "scrubber_height",
    )
    val display = (if (dragging) dragFraction else fraction).coerceIn(0f, 1f)

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(29.dp)
            .focusable()
            .graphicsLayer { scaleX = 1f + 0.05f * overStretch }
            .onKeyEvent { ev ->
                if (ev.type != KeyEventType.KeyDown || durationMs <= 0L) return@onKeyEvent false
                val stepMs = if (ev.nativeKeyEvent.repeatCount > 2) 30_000L else 10_000L
                val delta = stepMs.toFloat() / durationMs.toFloat()
                when (ev.key) {
                    Key.DirectionRight -> { onSeekFraction((fraction + delta).coerceIn(0f, 1f)); true }
                    Key.DirectionLeft -> { onSeekFraction((fraction - delta).coerceIn(0f, 1f)); true }
                    else -> false
                }
            }
            .pointerInput(onSeekFraction) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    dragging = true
                    fun update(x: Float) {
                        val raw = x / size.width.coerceAtLeast(1)
                        dragFraction = raw.coerceIn(0f, 1f)
                        overStretch = when {
                            raw < 0f -> (-raw).coerceAtMost(1f)
                            raw > 1f -> (raw - 1f).coerceAtMost(1f)
                            else -> 0f
                        }
                    }
                    update(down.position.x)
                    while (true) {
                        val ev = awaitPointerEvent()
                        val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                        if (!ch.pressed) {
                            onSeekFraction(dragFraction)
                            dragging = false
                            overStretch = 0f
                            break
                        }
                        update(ch.position.x)
                        ch.consume()
                    }
                }
            },
    ) {
        val h = barHeight.toPx()
        val y = (size.height - h) / 2f
        val r = CornerRadius(h / 2f, h / 2f)
        drawRoundRect(color = trackColor, topLeft = Offset(0f, y), size = Size(size.width, h), cornerRadius = r)
        drawRoundRect(color = activeColor, topLeft = Offset(0f, y), size = Size(size.width * display, h), cornerRadius = r)
    }
}
