package de.faserf.designsystem.dpad

import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import de.faserf.designsystem.glass.FaserfGlassTier
import de.faserf.designsystem.glass.LocalFaserfGlassTier
import de.faserf.designsystem.motion.FaserfMotion
import de.faserf.designsystem.tokens.FaserfTvTokens

/**
 * Deprecated alias kept for source compatibility; delegates to the unified [faserfFocus] modifier.
 */
@Deprecated(
    message = "Use unified faserfFocus(...) modifier instead.",
    replaceWith = ReplaceWith(
        "faserfFocus(shape = shape, accent = accent, borderWidth = borderWidth, focusedScale = focusedScale, focused = focused, glassTier = glassTier)",
    ),
)
fun Modifier.faserfTvFocusCard(
    focused: Boolean,
    shape: Shape = RoundedCornerShape(16.dp),
    focusedScale: Float = 1.045f,
    accent: Color = FaserfTvTokens.FocusFill,
    borderWidth: Dp = 2.5.dp,
    glassTier: FaserfGlassTier? = null,
): Modifier = faserfFocus(
    shape = shape,
    accent = accent,
    borderWidth = borderWidth,
    focusedScale = focusedScale,
    focused = focused,
    glassTier = glassTier,
)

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
    val reducedMotion = rememberIsReducedMotion()
    val tier = LocalFaserfGlassTier.current
    val spec: AnimationSpec<Dp> = when {
        reducedMotion || tier == FaserfGlassTier.OLED_ZERO_BLUR -> snap()
        tier == FaserfGlassTier.TV_TONAL_GLASS -> FaserfMotion.fastTween()
        else -> FaserfMotion.focusGlide()
    }
    val animX by animateDpAsState(
        targetValue = targetOffsetX,
        animationSpec = spec,
        label = "pill_x",
    )
    val animW by animateDpAsState(
        targetValue = targetWidth,
        animationSpec = spec,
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
