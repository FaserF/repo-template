// SPDX-License-Identifier: MIT
package de.faserf.designsystem.media

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import de.faserf.designsystem.palette.ArtworkPaletteExtractor

@Immutable
data class LuminanceGuardSpec(
    val topScrimAlpha: Float,
    val bottomScrimAlpha: Float,
    val overlayDimAlpha: Float,
    val needsDarkening: Boolean,
)

/**
 * Computes WCAG-safe vertical scrim alphas so white player controls and lyrics maintain
 * readable contrast (`>= 4.5:1`) over bright album artwork and animated Canvas backdrops.
 */
object ArtworkLuminanceGuard {
    private const val WHITE_ARGB = 0xFFFFFFFF.toInt()
    private const val MIN_CONTRAST = 4.5

    fun computeScrimSpec(
        dominantArgb: Int,
        vibrantArgb: Int = dominantArgb,
        isCanvasMode: Boolean = false,
    ): LuminanceGuardSpec {
        val weightedLum = (
            0.65 * ArtworkPaletteExtractor.relativeLuminanceArgb(dominantArgb) +
                0.35 * ArtworkPaletteExtractor.relativeLuminanceArgb(vibrantArgb)
            ).coerceIn(0.0, 1.0)
        val rawContrast = ArtworkPaletteExtractor.contrastRatioArgb(WHITE_ARGB, dominantArgb)
        val brightnessFactor = ((weightedLum - 0.12) / 0.72).coerceIn(0.0, 1.0).toFloat()
        val canvasBoost = if (isCanvasMode) 0.10f else 0.0f
        val needsDarkening = rawContrast < MIN_CONTRAST || weightedLum > 0.22 || isCanvasMode

        val overlayDim = (0.18f + 0.40f * brightnessFactor + canvasBoost).coerceIn(0.18f, 0.68f)
        val topAlpha = (0.28f + 0.30f * brightnessFactor + canvasBoost * 0.6f).coerceIn(0.28f, 0.66f)
        val bottomAlpha = (0.52f + 0.34f * brightnessFactor + canvasBoost * 0.5f).coerceIn(0.52f, 0.90f)
        return LuminanceGuardSpec(
            topScrimAlpha = topAlpha,
            bottomScrimAlpha = bottomAlpha,
            overlayDimAlpha = overlayDim,
            needsDarkening = needsDarkening,
        )
    }
}

/** Adaptive vertical contrast scrim ensuring readable foreground text over artwork & Canvas. */
@Composable
fun ArtworkContrastScrim(
    dominantColor: Color,
    vibrantColor: Color = dominantColor,
    isCanvasMode: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val spec = remember(dominantColor, vibrantColor, isCanvasMode) {
        ArtworkLuminanceGuard.computeScrimSpec(
            dominantArgb = dominantColor.toArgb(),
            vibrantArgb = vibrantColor.toArgb(),
            isCanvasMode = isCanvasMode,
        )
    }
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    0.0f to Color.Black.copy(alpha = spec.topScrimAlpha),
                    0.38f to Color.Black.copy(alpha = spec.overlayDimAlpha),
                    0.72f to Color.Black.copy(alpha = spec.bottomScrimAlpha * 0.85f),
                    1.0f to Color.Black.copy(alpha = spec.bottomScrimAlpha),
                ),
            ),
    )
}
