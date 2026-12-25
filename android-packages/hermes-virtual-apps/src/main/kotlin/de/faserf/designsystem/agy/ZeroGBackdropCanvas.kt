// SPDX-License-Identifier: MIT
package de.faserf.designsystem.agy

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import de.faserf.agy.mascot.ZeroGSceneMath
import de.faserf.agy.mascot.ZeroGSeason
import de.faserf.agy.mascot.ZeroGTimeOfDay
import de.faserf.agy.mascot.ZeroGWeather
import de.faserf.designsystem.glass.rememberIsLifecycleAtLeast
import de.faserf.designsystem.glass.rememberIsPowerSaveMode
import kotlin.math.PI
import kotlin.math.sin

/**
 * Hardware-accelerated Compose port of the FaserF Dark v5 Zero-G atmospheric backdrop
 * (`packages/faserf-agy-theme/scripts/scene-svg.mjs`): Royal Cobalt radial meshes,
 * micro-grid, glass horizon arcs, stars/moon, and weather/season particles.
 */
@Composable
fun ZeroGBackdropCanvas(
    modifier: Modifier = Modifier,
    season: ZeroGSeason = ZeroGSeason.WINTER,
    time: ZeroGTimeOfDay = ZeroGTimeOfDay.NIGHT,
    weather: ZeroGWeather = ZeroGWeather.CLEAR,
    reducedMotion: Boolean = false,
    isActive: Boolean = true,
) {
    val palette = remember(time) { ZeroGSceneMath.timePalette(time) }
    val accent = remember(season) { ZeroGSceneMath.seasonAccent(season) }
    val isResumed = rememberIsLifecycleAtLeast()
    val powerSave = rememberIsPowerSaveMode()
    val animate = !reducedMotion && isActive && isResumed && !powerSave
    var elapsedSec by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(animate) {
        if (!animate) return@LaunchedEffect
        val startNanos = withFrameNanos { it }
        while (true) {
            withFrameNanos { now ->
                elapsedSec = (now - startNanos) / 1_000_000_000f
            }
        }
    }

    val bg = Color(palette.bgHex)
    val meshA = Color(palette.meshAHex)
    val meshB = Color(palette.meshBHex)
    val meshC = Color(palette.meshCHex)
    val link = Color(ZeroGSceneMath.LINK_HEX)
    val codeFg = Color(ZeroGSceneMath.CODE_FG_HEX)
    val seasonAccent = Color(accent.accentHex)
    val seasonProp = Color(accent.propHex)

    Canvas(modifier = modifier.fillMaxSize()) {
        val w = size.width
        val h = size.height
        drawRect(color = bg)

        drawRect(
            brush = Brush.radialGradient(
                colorStops = arrayOf(
                    0.0f to meshA.copy(alpha = 0.44f),
                    0.50f to meshA.copy(alpha = 0.14f),
                    1.0f to Color.Transparent,
                ),
                center = Offset(w * 0.5f, h * 0.22f),
                radius = maxOf(w, h) * 0.62f,
            ),
        )
        drawRect(
            brush = Brush.radialGradient(
                colors = listOf(meshB.copy(alpha = 0.20f), Color.Transparent),
                center = Offset(w * 0.84f, h * 0.30f),
                radius = maxOf(w, h) * 0.46f,
            ),
        )
        drawRect(
            brush = Brush.radialGradient(
                colors = listOf(meshC.copy(alpha = 0.16f), Color.Transparent),
                center = Offset(w * 0.16f, h * 0.36f),
                radius = maxOf(w, h) * 0.46f,
            ),
        )

        // Subtle micro-grid matching SVG pattern (60px spacing)
        val gridStep = 60.dp.toPx().coerceAtLeast(36f)
        val gridColor = Color.White.copy(alpha = 0.026f)
        var gx = 0f
        while (gx < w) {
            drawLine(gridColor, Offset(gx, 0f), Offset(gx, h), strokeWidth = 1f)
            gx += gridStep
        }
        var gy = 0f
        while (gy < h) {
            drawLine(gridColor, Offset(0f, gy), Offset(w, gy), strokeWidth = 1f)
            gy += gridStep
        }

        // Stars & crescent moon at dusk/night
        if (palette.showStars) {
            val stars = listOf(
                Triple(0.08f, 0.11f, 0.0f), Triple(0.16f, 0.08f, 0.7f),
                Triple(0.27f, 0.15f, 1.4f), Triple(0.38f, 0.07f, 2.0f),
                Triple(0.62f, 0.08f, 0.4f), Triple(0.73f, 0.13f, 1.7f),
                Triple(0.84f, 0.09f, 1.0f), Triple(0.93f, 0.16f, 2.4f),
            )
            stars.forEach { (sx, sy, delay) ->
                val twinkle = if (reducedMotion) 0.65f else {
                    0.3f + 0.7f * ((sin((elapsedSec + delay) * 1.9f) + 1f) * 0.5f)
                }
                drawCircle(
                    color = Color(0xFFE2E8F0).copy(alpha = twinkle * 0.85f),
                    radius = 2.2.dp.toPx(),
                    center = Offset(w * sx, h * sy),
                )
            }
        }
        if (palette.showMoon) {
            val moonR = (minOf(w, h) * 0.032f).coerceIn(14f, 26f)
            val moonC = Offset(w * 0.88f, h * 0.14f)
            drawCircle(Color(0xFFCBD5E1).copy(alpha = 0.62f), moonR, moonC)
            drawCircle(bg, moonR * 0.9f, Offset(moonC.x + moonR * 0.42f, moonC.y - moonR * 0.30f))
        }

        // Weather particles (rain / storm / snow / fog)
        when (weather) {
            ZeroGWeather.RAIN, ZeroGWeather.STORM -> {
                for (i in 0 until 24) {
                    val t = if (reducedMotion) (i * 0.13f) % 1f else ((elapsedSec * 0.72f + i * 0.19f) % 1f)
                    val x = ((i * 71f) % 100f) / 100f * w - t * (w * 0.10f)
                    val y = t * (h + 60f) - 30f
                    drawLine(
                        color = Color(0xFF7DD3FC).copy(alpha = 0.28f),
                        start = Offset(x, y),
                        end = Offset(x - 10f, y + 26f),
                        strokeWidth = 1.6f,
                    )
                }
                if (weather == ZeroGWeather.STORM && !reducedMotion) {
                    val flashPhase = elapsedSec % 10f
                    if (flashPhase in 9.05f..9.22f) {
                        drawRect(color = Color(0xFF93C5FD).copy(alpha = 0.14f))
                    }
                }
            }
            ZeroGWeather.SNOW -> {
                for (i in 0 until 24) {
                    val t = if (reducedMotion) (i * 0.17f) % 1f else ((elapsedSec * 0.11f + i * 0.23f) % 1f)
                    val sway = sin(t * PI.toFloat() * 2f + i) * 18f
                    val x = ((i * 59f) % 100f) / 100f * w + sway
                    val y = t * (h + 30f) - 15f
                    drawCircle(
                        color = Color(0xFFE2F1FF).copy(alpha = 0.56f),
                        radius = (1.6f + (i % 3) * 0.9f),
                        center = Offset(x, y),
                    )
                }
            }
            ZeroGWeather.FOG -> {
                val drift = if (reducedMotion) 0f else sin(elapsedSec * 0.4f) * 28f
                drawRoundRect(
                    color = Color(0xFFCBD5E1).copy(alpha = 0.10f),
                    topLeft = Offset(-32f + drift, h * 0.36f),
                    size = Size(w + 64f, 34f),
                )
                drawRoundRect(
                    color = Color(0xFF94A3B8).copy(alpha = 0.08f),
                    topLeft = Offset(-48f - drift, h * 0.48f),
                    size = Size(w + 96f, 40f),
                )
            }
            ZeroGWeather.CLEAR, ZeroGWeather.CLOUDY -> {
                if (season == ZeroGSeason.SPRING || season == ZeroGSeason.AUTUMN) {
                    for (i in 0 until 10) {
                        val t = if (reducedMotion) (i * 0.19f) % 1f else ((elapsedSec * 0.10f + i * 0.21f) % 1f)
                        val x = ((i * 113f) % 100f) / 100f * w + sin(t * 6f + i) * 16f
                        val y = t * (h + 24f) - 12f
                        drawOval(
                            color = (if (i % 2 == 0) seasonAccent else seasonProp).copy(alpha = 0.46f),
                            topLeft = Offset(x, y),
                            size = Size(7f, 4f),
                        )
                    }
                }
            }
        }

        // Open full-width atmospheric glass horizon arcs
        val arcBrush = Brush.horizontalGradient(
            listOf(Color.Transparent, link.copy(alpha = 0.28f), codeFg.copy(alpha = 0.22f), Color.Transparent),
        )
        val arc1 = Path().apply {
            moveTo(-40f, h * 0.48f)
            quadraticTo(w * 0.5f, h * 0.20f, w + 40f, h * 0.47f)
        }
        val arc2 = Path().apply {
            moveTo(-40f, h * 0.58f)
            quadraticTo(w * 0.5f, h * 0.30f, w + 40f, h * 0.57f)
        }
        drawPath(arc1, arcBrush, style = Stroke(width = 1.6f))
        drawPath(arc2, arcBrush, alpha = 0.6f, style = Stroke(width = 1.1f))
    }
}
