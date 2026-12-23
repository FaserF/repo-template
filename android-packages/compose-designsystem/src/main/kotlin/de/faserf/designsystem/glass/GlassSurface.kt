package de.faserf.designsystem.glass

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import de.faserf.designsystem.tokens.FaserfDarkColors
import de.faserf.designsystem.tokens.FaserfGlassTokens

object FaserfGlass {
    val Fill = Color(0x520F172A)
    val FillSubtle = Color(0x380F172A)
    val FillStrong = Color(0x880F172A)
    val Hairline = Color(0x28FFFFFF)
    val HairlineStrong = Color(0x3DFFFFFF)
    val RadiusPill = 999.dp
    val RadiusXl = 24.dp
    val RadiusLg = 18.dp
    val RadiusMd = 14.dp
    val RadiusSm = 10.dp
}

/**
 * Tier-aware tonal glass surface. Zero live RenderEffect blur on TV / OLED tiers.
 */
@Composable
fun GlassSurface(
    modifier: Modifier = Modifier,
    tier: FaserfGlassTier = FaserfGlassTier.TV_TONAL_GLASS,
    shape: Shape = RoundedCornerShape(FaserfGlass.RadiusLg),
    fill: Color = if (tier == FaserfGlassTier.OLED_ZERO_BLUR) FaserfGlassTokens.OledSurface else FaserfGlass.Fill,
    borderColor: Color = FaserfGlass.Hairline,
    borderWidth: Dp = 1.dp,
    content: @Composable BoxScope.() -> Unit,
) {
    Box(
        modifier = modifier
            .clip(shape)
            .background(fill, shape)
            .border(borderWidth, borderColor, shape),
        content = content,
    )
}

/**
 * Anti-banding TV diagonal scrim overlay (prevents 8-bit panel radial banding).
 */
@Composable
fun TvAntiBandingScrim(
    modifier: Modifier = Modifier,
    tintColor: Color = FaserfDarkColors.Bg,
) {
    Box(
        modifier = modifier.background(
            Brush.linearGradient(
                colors = listOf(
                    tintColor.copy(alpha = FaserfGlassTokens.TvWashAlpha),
                    Color.Black.copy(alpha = FaserfGlassTokens.TvScrimAlpha),
                ),
                start = Offset(600f, 0f),
                end = Offset(0f, 1080f),
            ),
        ),
    )
}

@Composable
fun FaserfSkeleton(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(FaserfGlass.RadiusMd),
    baseColor: Color = FaserfDarkColors.Surface2,
    highlightColor: Color = FaserfDarkColors.Surface3,
) {
    val transition = rememberInfiniteTransition(label = "faserf_skeleton")
    val shift by transition.animateFloat(
        initialValue = -1f,
        targetValue = 2f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1250, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "faserf_skeleton_shift",
    )
    val brush = Brush.linearGradient(
        colors = listOf(baseColor, highlightColor, baseColor),
        start = Offset(shift * 300f, 0f),
        end = Offset(shift * 300f + 260f, 120f),
    )
    Box(modifier = modifier.clip(shape).background(brush, shape))
}
