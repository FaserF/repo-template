package de.faserf.designsystem.glass

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import de.faserf.designsystem.tokens.FaserfGlassTokens
import kotlin.math.max

/**
 * 11 curated dark seed pairs for zero-`RenderNode` Android TV 10-ft backdrops (Wave 6A spec 01).
 */
object TvSeedPalette {
    val pairs: List<Pair<Color, Color>> = listOf(
        Color(0xFF0B1F3A) to Color(0xFF1E3A8A),
        Color(0xFF1A1033) to Color(0xFF4C1D95),
        Color(0xFF052E2B) to Color(0xFF0F766E),
        Color(0xFF2B0F1A) to Color(0xFF881337),
        Color(0xFF1F160A) to Color(0xFF92400E),
        Color(0xFF0C1D2E) to Color(0xFF0369A1),
        Color(0xFF171E2E) to Color(0xFF334155),
        Color(0xFF1A132F) to Color(0xFF3730A3),
        Color(0xFF0F2417) to Color(0xFF166534),
        Color(0xFF291326) to Color(0xFF701A75),
        Color(0xFF14181F) to Color(0xFF1F2937),
    )

    fun pick(key: Any?): Pair<Color, Color> {
        val hash = (key?.hashCode() ?: 0) and 0x7FFFFFFF
        return pairs[hash % pairs.size]
    }
}

/**
 * Size-relative anti-banding backdrop for 8-bit Android TV panels:
 * top-right wash (`0.50 -> 0.16 -> 0`) + diagonal linear scrim `(0.6W, 0) -> (0, H)` @ `0.60`.
 */
@Composable
fun TvAntiBandingBackdrop(
    dominant: Color,
    accent: Color,
    oledBlackout: Boolean = false,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier.fillMaxSize()) {
        if (oledBlackout) {
            drawRect(FaserfGlassTokens.OledSurface)
            return@Canvas
        }
        drawRect(Color(0xFF05070B))
        val radius = max(size.width, size.height) * 0.72f
        drawRect(
            brush = Brush.radialGradient(
                colorStops = arrayOf(
                    0.0f to accent.copy(alpha = 0.50f),
                    0.45f to dominant.copy(alpha = 0.16f),
                    1.0f to Color.Transparent,
                ),
                center = Offset(size.width * 0.85f, size.height * 0.15f),
                radius = radius,
            ),
        )
        drawRect(
            brush = Brush.linearGradient(
                colors = listOf(
                    dominant.copy(alpha = FaserfGlassTokens.TvWashAlpha),
                    Color.Black.copy(alpha = FaserfGlassTokens.TvScrimAlpha),
                ),
                start = Offset(size.width * 0.6f, 0f),
                end = Offset(0f, size.height),
            ),
        )
    }
}
