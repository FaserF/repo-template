package de.faserf.designsystem.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import de.faserf.designsystem.glass.rememberIsLifecycleAtLeast
import de.faserf.designsystem.glass.rememberIsPowerSaveMode
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.sin

/**
 * 5-bar beat-reactive playing indicator per Wave 6A spec 01.
 * Paused rest heights: `[0.10, 0.22, 0.13, 0.19, 0.09]`.
 */
@Composable
fun BeatReactiveBars(
    isPlaying: Boolean,
    modifier: Modifier = Modifier.size(width = 20.dp, height = 16.dp),
    color: Color = Color.White,
    spectrum: FloatArray? = null,
    isActive: Boolean = true,
) {
    val restHeights = remember { floatArrayOf(0.10f, 0.22f, 0.13f, 0.19f, 0.09f) }
    val isResumed = rememberIsLifecycleAtLeast()
    val powerSave = rememberIsPowerSaveMode()
    val animate = isPlaying && isActive && isResumed && !powerSave
    var tickMs by remember { mutableLongStateOf(0L) }

    LaunchedEffect(animate) {
        if (!animate) return@LaunchedEffect
        while (true) {
            tickMs += 33L
            delay(33L)
        }
    }

    Canvas(modifier = modifier) {
        val count = 5
        val gap = size.width * 0.10f
        val barWidth = (size.width - gap * (count - 1)) / count
        for (i in 0 until count) {
            val hFrac = when {
                !animate -> restHeights[i]
                spectrum != null && i < spectrum.size -> spectrum[i].coerceIn(0.12f, 1f)
                else -> {
                    val phase = (tickMs / 900.0) * 2.0 * PI + i * 0.9
                    (0.48 + 0.40 * sin(phase)).toFloat().coerceIn(0.12f, 1f)
                }
            }
            val barH = size.height * hFrac
            val x = i * (barWidth + gap)
            val y = size.height - barH
            drawRoundRect(
                color = color,
                topLeft = Offset(x, y),
                size = Size(barWidth, barH),
                cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f),
            )
        }
    }
}
