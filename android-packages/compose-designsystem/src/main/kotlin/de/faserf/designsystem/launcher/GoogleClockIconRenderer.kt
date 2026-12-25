// SPDX-License-Identifier: MIT
package de.faserf.designsystem.launcher

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.delay
import java.util.Calendar
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

data class AnalogHandAngles(
    val hourDegrees: Float,
    val minuteDegrees: Float,
    val secondDegrees: Float,
)

/**
 * Computes clockwise hand angles in degrees (0° = 12 o'clock, 90° = 3 o'clock).
 */
fun computeAnalogHandAngles(hour24: Int, minute: Int, second: Int): AnalogHandAngles {
    val normSec = ((second % 60) + 60) % 60
    val normMin = ((minute % 60) + 60) % 60
    val normHour = ((hour24 % 12) + 12) % 12
    val secondDeg = normSec * 6f
    val minuteDeg = normMin * 6f + normSec * 0.1f
    val hourDeg = normHour * 30f + normMin * 0.5f + normSec * (0.5f / 60f)
    return AnalogHandAngles(hourDeg, minuteDeg, secondDeg)
}

/**
 * Google Clock Material 3 Expressive live analog icon.
 * Always fills the outer adaptive [shape] with a crisp high-contrast tonal surface so the
 * icon silhouette matches sibling icons identically on bright wallpapers AND inside dark folders.
 */
@Composable
fun GoogleClockIconRenderer(
    shape: Shape,
    themed: Boolean,
    size: Dp,
    contentDesc: String,
    modifier: Modifier = Modifier,
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    var isResumed by remember(lifecycleOwner) {
        mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, _ ->
            isResumed = lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(isResumed) {
        if (!isResumed) return@LaunchedEffect
        while (true) {
            val t = System.currentTimeMillis()
            nowMs = t
            delay((1000L - (t % 1000L)).coerceIn(100L, 1000L))
        }
    }

    val cal = remember(nowMs) { Calendar.getInstance().apply { timeInMillis = nowMs } }
    val angles = computeAnalogHandAngles(
        hour24 = cal.get(Calendar.HOUR_OF_DAY),
        minute = cal.get(Calendar.MINUTE),
        second = cal.get(Calendar.SECOND),
    )

    val outerBg = if (themed) MaterialTheme.colorScheme.secondaryContainer else Color(0xFFFFFFFF)
    val scallopColor = if (themed) MaterialTheme.colorScheme.surfaceContainerHighest else Color(0xFFD3E3FD)
    val hourHandColor = if (themed) MaterialTheme.colorScheme.onSecondaryContainer else Color(0xFF0B57D0)
    val minuteHandColor = if (themed) MaterialTheme.colorScheme.onSecondaryContainer else Color(0xFF1F2937)
    val secondHandColor = if (themed) MaterialTheme.colorScheme.primary else Color(0xFFEA4335)
    val dotColor = if (themed) MaterialTheme.colorScheme.primary else Color(0xFF0B57D0)
    val tickColor = if (themed) {
        MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.28f)
    } else {
        Color(0xFF0B57D0).copy(alpha = 0.28f)
    }

    Box(
        modifier = modifier
            .size(size)
            .clip(shape)
            .background(outerBg)
            .semantics { contentDescription = contentDesc },
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val cx = this.size.width / 2f
            val cy = this.size.height / 2f
            val baseR = minOf(this.size.width, this.size.height) / 2f
            val dialR = baseR * 0.78f
            val center = Offset(cx, cy)

            // Google Clock Material 3 12-lobe scalloped inner dial.
            val scallop = Path()
            val steps = 72
            for (i in 0..steps) {
                val theta = (i.toFloat() / steps) * 2.0 * PI
                val lobe = 1f + 0.055f * cos(12.0 * theta).toFloat()
                val px = cx + dialR * lobe * cos(theta).toFloat()
                val py = cy + dialR * lobe * sin(theta).toFloat()
                if (i == 0) scallop.moveTo(px, py) else scallop.lineTo(px, py)
            }
            scallop.close()
            drawPath(path = scallop, color = scallopColor)

            // Subtle cardinal ticks at 12, 3, 6, 9.
            for (i in 0 until 4) {
                val rad = ((i * 90f) - 90f) * (PI / 180.0)
                val inner = dialR * 0.74f
                val outer = dialR * 0.86f
                drawLine(
                    color = tickColor,
                    start = Offset(cx + (cos(rad) * inner).toFloat(), cy + (sin(rad) * inner).toFloat()),
                    end = Offset(cx + (cos(rad) * outer).toFloat(), cy + (sin(rad) * outer).toFloat()),
                    strokeWidth = (baseR * 0.055f).coerceAtLeast(1.5f),
                    cap = StrokeCap.Round,
                )
            }

            fun handEnd(degrees: Float, lengthFactor: Float): Offset {
                val rad = (degrees - 90f) * (PI / 180.0)
                val len = dialR * lengthFactor
                return Offset(cx + (cos(rad) * len).toFloat(), cy + (sin(rad) * len).toFloat())
            }

            // Thick rounded-pill hour hand (Google Clock signature geometry).
            drawLine(
                color = hourHandColor,
                start = center,
                end = handEnd(angles.hourDegrees, 0.48f),
                strokeWidth = (baseR * 0.145f).coerceAtLeast(3.2f),
                cap = StrokeCap.Round,
            )
            // Sleeker rounded-pill minute hand.
            drawLine(
                color = minuteHandColor,
                start = center,
                end = handEnd(angles.minuteDegrees, 0.68f),
                strokeWidth = (baseR * 0.10f).coerceAtLeast(2.4f),
                cap = StrokeCap.Round,
            )
            // Crisp sweeping second hand.
            drawLine(
                color = secondHandColor,
                start = handEnd((angles.secondDegrees + 180f) % 360f, 0.12f),
                end = handEnd(angles.secondDegrees, 0.74f),
                strokeWidth = (baseR * 0.042f).coerceAtLeast(1.2f),
                cap = StrokeCap.Round,
            )
            drawCircle(color = dotColor, radius = (baseR * 0.082f).coerceAtLeast(2.2f), center = center)
            drawCircle(color = outerBg, radius = (baseR * 0.032f).coerceAtLeast(1.0f), center = center)
        }
    }
}
