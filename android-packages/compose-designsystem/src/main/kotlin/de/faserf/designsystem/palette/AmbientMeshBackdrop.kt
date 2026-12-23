package de.faserf.designsystem.palette

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import de.faserf.designsystem.glass.FaserfGlassTier
import de.faserf.designsystem.tokens.FaserfGlassTokens
import de.faserf.designsystem.tokens.FaserfMotionTokens
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/**
 * 4-blob ambient mesh backdrop per Wave 6A spec 01:
 * drifts for 8 s on open or [trackKey] change, then comes to rest (zero idle GPU drain).
 */
@Composable
fun AmbientMeshBackdrop(
    colors: List<Color>,
    trackKey: Any?,
    tier: FaserfGlassTier,
    modifier: Modifier = Modifier,
) {
    val phase = remember { Animatable(0f) }
    LaunchedEffect(trackKey, tier) {
        if (tier == FaserfGlassTier.OLED_ZERO_BLUR) return@LaunchedEffect
        phase.snapTo(0f)
        phase.animateTo(
            targetValue = (Math.PI * 2).toFloat(),
            animationSpec = tween(durationMillis = FaserfMotionTokens.MeshSettleMs, easing = FastOutSlowInEasing),
        )
    }
    val palette = if (colors.size >= 4) colors else FaserfArtworkPalette.Default.meshStops
    Canvas(modifier = modifier.fillMaxSize()) {
        if (tier == FaserfGlassTier.OLED_ZERO_BLUR) {
            drawRect(FaserfGlassTokens.OledSurface)
            return@Canvas
        }
        drawRect(Color(0xFF060A11))
        val maxDim = max(size.width, size.height)
        val radius = maxDim * 0.68f
        val anchors = listOf(0.20f to 0.25f, 0.80f to 0.20f, 0.75f to 0.80f, 0.25f to 0.75f)
        val speeds = floatArrayOf(1.0f, -0.7f, 0.85f, -1.15f)
        val alpha = if (tier == FaserfGlassTier.TV_TONAL_GLASS) FaserfGlassTokens.TvWashAlpha else 0.42f
        anchors.forEachIndexed { idx, (ax, ay) ->
            val ang = phase.value * speeds[idx]
            val cx = (ax + sin(ang) * 0.16f) * size.width
            val cy = (ay + cos(ang) * 0.16f) * size.height
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(palette[idx % palette.size].copy(alpha = alpha), Color.Transparent),
                    center = Offset(cx, cy),
                    radius = radius,
                ),
                radius = radius,
                center = Offset(cx, cy),
            )
        }
        drawRect(
            brush = Brush.verticalGradient(
                colors = listOf(Color.Black.copy(alpha = 0.04f), Color.Black.copy(alpha = 0.22f)),
            ),
        )
    }
}
