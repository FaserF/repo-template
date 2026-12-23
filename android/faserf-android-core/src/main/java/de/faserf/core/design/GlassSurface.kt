package de.faserf.core.design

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

object FaserfGlass {
    val Fill = Color(0x520F172A)
    val FillSubtle = Color(0x380F172A)
    val FillStrong = Color(0x880F172A)
    val Hairline = Color(0x28FFFFFF)
    val HairlineStrong = Color(0x3DFFFFFF)
    val Specular = Color(0x38FFFFFF)

    val RadiusPill = 999.dp
    val RadiusXl = 24.dp
    val RadiusLg = 18.dp
    val RadiusMd = 14.dp
    val RadiusSm = 10.dp
    val RadiusXs = 6.dp
}

/**
 * Fast alpha-composited tonal glass surface (zero heavy RenderEffect blur lag on low-RAM TVs).
 */
@Composable
fun GlassSurface(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(FaserfGlass.RadiusLg),
    fill: Color = FaserfGlass.Fill,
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
 * Zero-layout-shift shimmering skeleton placeholder.
 */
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
