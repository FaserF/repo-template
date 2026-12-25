// SPDX-License-Identifier: MIT
package de.faserf.desktop.media

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.desktop.shell.LocalFaserfPalette
import kotlin.math.abs
import kotlin.math.sin

@Immutable
data class DesktopSkipSegment(
    val startSec: Double,
    val endSec: Double,
    val color: Color = Color(0xFFF59E0B),
)

/** Subtle glass ambient stage for Desktop Music & Media views. */
@Composable
fun FaserfDesktopGlassAmbientStage(
    modifier: Modifier = Modifier,
    classicDark: Boolean = false,
    accentPrimary: Color = Color(0xFF38BDF8),
    accentSecondary: Color = Color(0xFF8B5CF6),
    content: @Composable BoxScope.() -> Unit,
) {
    val bgBrush = if (classicDark) {
        Brush.verticalGradient(listOf(Color(0xFF0B0D12), Color(0xFF07080B)))
    } else {
        Brush.linearGradient(listOf(Color(0xFF070B14), Color(0xFF0B1220), Color(0xFF090E1A)))
    }
    Box(modifier = modifier.fillMaxSize().background(bgBrush)) {
        if (!classicDark) {
            Box(
                Modifier.fillMaxSize().background(
                    Brush.radialGradient(listOf(accentPrimary.copy(alpha = 0.11f), Color.Transparent), radius = 1100f),
                ),
            )
            Box(
                Modifier.fillMaxSize().background(
                    Brush.verticalGradient(listOf(accentSecondary.copy(alpha = 0.08f), Color.Transparent, Color(0x1C1E3A8A))),
                ),
            )
        }
        content()
    }
}

/** Deterministic waveform amplitude generator shared by Desktop media UI. */
fun desktopWaveformBars(seed: String, count: Int = 80): FloatArray {
    if (count <= 0) return FloatArray(0)
    val h = seed.hashCode().toLong() and 0xFFFFFFFFL
    return FloatArray(count) { i ->
        val phase = i.toFloat() / count.toFloat()
        val env = 0.45f + 0.5f * sin(phase * Math.PI).toFloat()
        val detail = abs(sin((i * 1.29f) + ((h % 89L) * 0.17f))) * 0.55f +
            abs(sin((i * 0.57f) + ((h % 37L) * 0.31f))) * 0.45f
        (env * detail).coerceIn(0.16f, 1f)
    }
}

/** Mouse-scrubbable sound-wave bar with inline SponsorBlock skip segments. */
@Composable
fun FaserfDesktopWaveformBar(
    positionSec: Double,
    durationSec: Double,
    onSeekSec: (Double) -> Unit,
    modifier: Modifier = Modifier,
    seed: String = "track",
    skipSegments: List<DesktopSkipSegment> = emptyList(),
    showTimestamps: Boolean = true,
) {
    val palette = LocalFaserfPalette.current
    val bars = remember(seed) { desktopWaveformBars(seed, 80) }
    val safeDur = durationSec.coerceAtLeast(1.0)
    val playedFrac = (positionSec / safeDur).coerceIn(0.0, 1.0).toFloat()

    Box(modifier = modifier.fillMaxWidth()) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(34.dp)
                .pointerInput(durationSec) {
                    if (durationSec <= 0.0) return@pointerInput
                    detectTapGestures { offset ->
                        val frac = (offset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                        onSeekSec(frac * durationSec)
                    }
                }
                .pointerInput(durationSec) {
                    if (durationSec <= 0.0) return@pointerInput
                    detectHorizontalDragGestures { change, _ ->
                        change.consume()
                        val frac = (change.position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                        onSeekSec(frac * durationSec)
                    }
                },
        ) {
            val gap = 2.dp.toPx()
            val barW = ((size.width - gap * (bars.size - 1)) / bars.size).coerceAtLeast(2f)
            val cy = size.height / 2f
            val maxH = size.height * 0.85f
            val r = CornerRadius(barW / 2f, barW / 2f)
            bars.forEachIndexed { idx, amp ->
                val frac = (idx + 0.5f) / bars.size.toFloat()
                val sec = frac * safeDur
                val seg = skipSegments.firstOrNull { sec in it.startSec..it.endSec }
                val h = maxH * amp
                val color = when {
                    seg != null && frac <= playedFrac -> seg.color
                    seg != null -> seg.color.copy(alpha = 0.52f)
                    frac <= playedFrac -> palette.accent
                    else -> Color.White.copy(alpha = 0.22f)
                }
                drawRoundRect(color, Offset(idx * (barW + gap), cy - h / 2f), Size(barW, h), r)
            }
        }
    }
    if (showTimestamps) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(formatDesktopTime(positionSec), color = palette.textMuted, fontSize = 11.sp)
            Text(formatDesktopTime(durationSec), color = palette.textMuted, fontSize = 11.sp)
        }
    }
}

private fun formatDesktopTime(seconds: Double): String {
    val s = seconds.toLong().coerceAtLeast(0L)
    val h = s / 3600L
    val m = (s % 3600L) / 60L
    val rem = s % 60L
    return if (h > 0L) "%d:%02d:%02d".format(h, m, rem) else "%d:%02d".format(m, rem)
}
