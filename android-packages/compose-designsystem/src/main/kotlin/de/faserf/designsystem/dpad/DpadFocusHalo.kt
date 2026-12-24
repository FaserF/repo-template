package de.faserf.designsystem.dpad

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import de.faserf.designsystem.glass.FaserfGlassTier
import de.faserf.designsystem.glass.LocalFaserfGlassTier
import de.faserf.designsystem.motion.FaserfMotion
import de.faserf.designsystem.tokens.FaserfTvTokens
import kotlin.math.roundToInt

/**
 * Interruptible spring-driven 10-ft TV focus halo & elevation modifier.
 * Uses GPU `graphicsLayer` + `drawBehind` with zero blur so TV SoCs stay locked at 60 fps.
 */
fun Modifier.faserfTvFocusCard(
    focused: Boolean,
    shape: Shape = RoundedCornerShape(16.dp),
    focusedScale: Float = 1.045f,
    accent: Color = FaserfTvTokens.FocusFill,
    borderWidth: Dp = 2.5.dp,
    glassTier: FaserfGlassTier? = null,
): Modifier = composed {
    val tier = glassTier ?: LocalFaserfGlassTier.current
    val scale by animateFloatAsState(
        targetValue = if (focused) focusedScale else 1f,
        animationSpec = if (tier == FaserfGlassTier.OLED_ZERO_BLUR) {
            FaserfMotion.fastTween()
        } else {
            FaserfMotion.focusGlide()
        },
        label = "tv_halo_scale",
    )
    val haloAlpha by animateFloatAsState(
        targetValue = if (focused) 1f else 0f,
        animationSpec = FaserfMotion.focusGlide(),
        label = "tv_halo_alpha",
    )
    val rimColor = if (tier == FaserfGlassTier.OLED_ZERO_BLUR) accent else Color.White
    this
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
            shadowElevation = if (focused && tier != FaserfGlassTier.OLED_ZERO_BLUR) 16f else 0f
            this.shape = shape
            clip = false
        }
        .drawBehind {
            if (haloAlpha > 0.01f && tier != FaserfGlassTier.OLED_ZERO_BLUR) {
                val glowStroke = borderWidth.toPx() * 2.2f
                drawRoundRect(
                    brush = Brush.verticalGradient(
                        listOf(
                            accent.copy(alpha = 0.28f * haloAlpha),
                            accent.copy(alpha = 0.08f * haloAlpha),
                        ),
                    ),
                    cornerRadius = CornerRadius(18.dp.toPx(), 18.dp.toPx()),
                    style = Stroke(width = glowStroke),
                )
            }
        }
        .border(
            width = borderWidth,
            color = rimColor.copy(alpha = haloAlpha),
            shape = shape,
        )
}

/**
 * Sliding pill indicator for TV top tab bars & phone segmented selectors.
 * Moves continuously across item bounds using [FaserfMotion.focusGlide] spring physics.
 */
@Composable
fun SlidingFocusPillIndicator(
    targetOffsetX: Dp,
    targetWidth: Dp,
    height: Dp = 36.dp,
    fillColor: Color = Color(0x2EFFFFFF),
    borderColor: Color = Color(0x52FFFFFF),
    modifier: Modifier = Modifier,
) {
    val animX by animateDpAsState(
        targetValue = targetOffsetX,
        animationSpec = FaserfMotion.focusGlide(),
        label = "pill_x",
    )
    val animW by animateDpAsState(
        targetValue = targetWidth,
        animationSpec = FaserfMotion.focusGlide(),
        label = "pill_w",
    )
    val shape = RoundedCornerShape(999.dp)
    Box(
        modifier = modifier
            .offset { IntOffset(animX.roundToPx(), 0) }
            .size(width = animW.coerceAtLeast(0.dp), height = height)
            .background(fillColor, shape)
            .border(1.dp, borderColor, shape),
    )
}
