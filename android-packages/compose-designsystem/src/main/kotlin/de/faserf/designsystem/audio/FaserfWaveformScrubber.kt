// SPDX-License-Identifier: MIT
package de.faserf.designsystem.audio

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.sin

@Immutable
data class WaveformSkipSegment(
    val startMs: Long,
    val endMs: Long,
    val label: String = "Skip",
    val color: Color = Color(0xFFF59E0B),
)

object WaveformBarGenerator {
    /** Deterministic musical-looking amplitude bars when no spectral PCM envelope is supplied. */
    fun generate(seed: String, barCount: Int = 72): FloatArray {
        if (barCount <= 0) return FloatArray(0)
        val h = seed.hashCode().toLong() and 0xFFFFFFFFL
        return FloatArray(barCount) { i ->
            val phase = (i.toFloat() / barCount.toFloat())
            val envelope = 0.45f + 0.50f * sin(phase * Math.PI).toFloat()
            val detail = abs(sin((i * 1.37f) + ((h % 97L) * 0.13f))) * 0.55f +
                abs(sin((i * 0.61f) + ((h % 43L) * 0.27f))) * 0.45f
            (envelope * detail).coerceIn(0.16f, 1.0f)
        }
    }

    fun segmentForFraction(
        fraction: Float,
        durationMs: Long,
        segments: List<WaveformSkipSegment>,
    ): WaveformSkipSegment? {
        if (durationMs <= 0L) return null
        val ms = (fraction.coerceIn(0f, 1f) * durationMs).toLong()
        return segments.firstOrNull { ms in it.startMs..it.endMs }
    }

    fun formatDuration(ms: Long): String {
        val totalSec = (ms.coerceAtLeast(0L) / 1000L)
        val h = totalSec / 3600L
        val m = (totalSec % 3600L) / 60L
        val s = totalSec % 60L
        return if (h > 0L) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
    }
}

/**
 * Sound-wave bar scrubber with inline colored SponsorBlock skip segments,
 * touch drag scrubbing with live timestamp pill, and D-Pad ±10s (Shift ±30s) seeking.
 */
@Composable
fun FaserfWaveformScrubber(
    positionMs: Long,
    durationMs: Long,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier,
    seed: String = "track",
    amplitudes: FloatArray? = null,
    bufferedMs: Long = 0L,
    skipSegments: List<WaveformSkipSegment> = emptyList(),
    accentColor: Color = MaterialTheme.colorScheme.primary,
    unplayedColor: Color = Color.White.copy(alpha = 0.22f),
    bufferedColor: Color = Color.White.copy(alpha = 0.36f),
    barCount: Int = 68,
    showTimestamps: Boolean = true,
) {
    val bars = remember(seed, amplitudes, barCount) {
        if (amplitudes != null && amplitudes.isNotEmpty()) amplitudes else WaveformBarGenerator.generate(seed, barCount)
    }
    var isDragging by remember { mutableStateOf(false) }
    var dragFraction by remember { mutableFloatStateOf(0f) }
    var isFocused by remember { mutableStateOf(false) }

    val safeDuration = durationMs.coerceAtLeast(1L)
    val playedFraction = if (isDragging) dragFraction else (positionMs.toFloat() / safeDuration.toFloat()).coerceIn(0f, 1f)
    val bufferedFraction = (bufferedMs.toFloat() / safeDuration.toFloat()).coerceIn(0f, 1f)
    val displayedMs = (playedFraction * safeDuration).toLong()

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (isDragging) {
            Box(
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .background(Color(0xE60B1220), RoundedCornerShape(999.dp))
                    .padding(horizontal = 10.dp, vertical = 3.dp),
            ) {
                Text(
                    text = WaveformBarGenerator.formatDuration(displayedMs),
                    color = accentColor,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }

        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(if (isFocused) 46.dp else 40.dp)
                .onFocusChanged { isFocused = it.isFocused }
                .focusable()
                .onKeyEvent { ev ->
                    if (ev.type != KeyEventType.KeyDown || durationMs <= 0L) return@onKeyEvent false
                    val stepMs = if (ev.nativeKeyEvent.repeatCount > 2) 30_000L else 10_000L
                    when (ev.key) {
                        Key.DirectionLeft -> {
                            onSeek((positionMs - stepMs).coerceIn(0L, durationMs))
                            true
                        }
                        Key.DirectionRight -> {
                            onSeek((positionMs + stepMs).coerceIn(0L, durationMs))
                            true
                        }
                        else -> false
                    }
                }
                .pointerInput(durationMs) {
                    if (durationMs <= 0L) return@pointerInput
                    detectTapGestures { offset ->
                        val frac = (offset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                        onSeek((frac * durationMs).toLong())
                    }
                }
                .pointerInput(durationMs) {
                    if (durationMs <= 0L) return@pointerInput
                    detectHorizontalDragGestures(
                        onDragStart = { offset ->
                            isDragging = true
                            dragFraction = (offset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                        },
                        onDragEnd = {
                            onSeek((dragFraction * durationMs).toLong())
                            isDragging = false
                        },
                        onDragCancel = { isDragging = false },
                        onHorizontalDrag = { change, _ ->
                            change.consume()
                            dragFraction = (change.position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                        },
                    )
                },
        ) {
            val count = bars.size.coerceAtLeast(1)
            val gap = 2.5.dp.toPx()
            val barWidth = ((size.width - gap * (count - 1)) / count).coerceAtLeast(2f)
            val centerY = size.height / 2f
            val maxBarH = size.height * (if (isFocused) 0.90f else 0.80f)
            val corner = CornerRadius(barWidth / 2f, barWidth / 2f)

            for (i in 0 until count) {
                val frac = (i + 0.5f) / count.toFloat()
                val seg = WaveformBarGenerator.segmentForFraction(frac, durationMs, skipSegments)
                val amp = bars[i].coerceIn(0.12f, 1f)
                val barH = maxBarH * amp
                val x = i * (barWidth + gap)
                val color = when {
                    seg != null && frac <= playedFraction -> seg.color
                    seg != null -> seg.color.copy(alpha = 0.55f)
                    frac <= playedFraction -> accentColor
                    frac <= bufferedFraction -> bufferedColor
                    else -> unplayedColor
                }
                drawRoundRect(
                    color = color,
                    topLeft = Offset(x, centerY - barH / 2f),
                    size = Size(barWidth, barH),
                    cornerRadius = corner,
                )
            }

            if (isFocused || isDragging) {
                val cursorX = playedFraction * size.width
                drawLine(
                    color = Color.White,
                    start = Offset(cursorX, 2f),
                    end = Offset(cursorX, size.height - 2f),
                    strokeWidth = 2.5.dp.toPx(),
                )
            }
        }

        if (showTimestamps) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(
                    WaveformBarGenerator.formatDuration(displayedMs),
                    color = Color.White.copy(alpha = 0.78f),
                    fontSize = 11.sp,
                )
                Text(
                    WaveformBarGenerator.formatDuration(durationMs),
                    color = Color.White.copy(alpha = 0.58f),
                    fontSize = 11.sp,
                )
            }
        }
    }
}
