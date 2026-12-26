// SPDX-License-Identifier: MIT
package de.faserf.desktop.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp

/**
 * Reusable desktop skeleton placeholder:
 * - Animated shimmer sweep when motion is enabled (reads phase strictly in `drawBehind`).
 * - Static translucent bar when [reducedMotion] is `true`.
 */
@Composable
fun FaserfDesktopSkeleton(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(10.dp),
    baseColor: Color = LocalFaserfPalette.current.surfaceElevated,
    highlightColor: Color = LocalFaserfPalette.current.surfaceContainerHigh,
    reducedMotion: Boolean = LocalFaserfDesktopReducedMotion.current,
) {
    if (reducedMotion) {
        Box(
            modifier = modifier
                .clip(shape)
                .background(baseColor.copy(alpha = 0.72f), shape),
        )
        return
    }

    val phase = remember { mutableFloatStateOf(-0.8f) }
    LaunchedEffect(Unit) {
        val durationNanos = 1_350_000_000f
        val startNanos = withFrameNanos { it }
        while (true) {
            withFrameNanos { now ->
                val t = ((now - startNanos) % durationNanos.toLong()) / durationNanos
                phase.floatValue = -0.8f + t * 2.6f
            }
        }
    }

    Box(
        modifier = modifier
            .clip(shape)
            .drawBehind {
                val shift = phase.floatValue
                val width = size.width.coerceAtLeast(1f)
                val band = (width * 0.65f).coerceIn(120f, 320f)
                val startX = shift * width
                drawRect(
                    brush = Brush.linearGradient(
                        colors = listOf(baseColor, highlightColor, baseColor),
                        start = Offset(startX - band, 0f),
                        end = Offset(startX + band, size.height * 0.35f),
                    ),
                )
            },
    )
}
