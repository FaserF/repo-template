// SPDX-License-Identifier: MIT
package de.faserf.designsystem.glass

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.designsystem.tokens.FaserfDarkColors
import kotlin.math.abs

/**
 * Pure deterministic helpers for [InstantArtworkPlaceholder].
 */
object InstantPlaceholderStyle {
    private val palettePairs: List<Pair<Color, Color>> = listOf(
        Color(0xFF1E293B) to Color(0xFF0F172A),
        Color(0xFF1E3A5F) to Color(0xFF0F172A),
        Color(0xFF312E81) to Color(0xFF111827),
        Color(0xFF134E4A) to Color(0xFF0F172A),
        Color(0xFF3B1D3F) to Color(0xFF111827),
        Color(0xFF3F2E1A) to Color(0xFF14110F),
        Color(0xFF1F2937) to Color(0xFF0B1120),
        Color(0xFF1E3A4C) to Color(0xFF0C1420),
    )

    fun accentColorsFor(seed: String): Pair<Color, Color> {
        val idx = abs(seed.ifBlank { "cevlon" }.hashCode()) % palettePairs.size
        return palettePairs[idx]
    }

    fun monogramFor(title: String): String {
        val cleaned = title.trim()
        if (cleaned.isEmpty()) return "?"
        val words = cleaned.split(Regex("\\s+")).filter { it.isNotBlank() }
        return if (words.size >= 2) {
            "${words[0].first().uppercaseChar()}${words[1].first().uppercaseChar()}"
        } else {
            cleaned.take(2).uppercase()
        }
    }
}

/**
 * Crisp instant-ready artwork placeholder shown while app banners, icons, or media posters
 * are hydrating from disk or network. Renders a deterministic muted gradient + monogram badge
 * and an optional subtle [FaserfSkeleton] sweep (zero-cost static tonal on TV/OLED tiers).
 */
@Composable
fun InstantArtworkPlaceholder(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    accentSeed: String = title,
    isBanner: Boolean = true,
    isLoading: Boolean = true,
    shape: Shape = RoundedCornerShape(FaserfGlass.RadiusMd),
) {
    val (topColor, bottomColor) = remember(accentSeed) {
        InstantPlaceholderStyle.accentColorsFor(accentSeed)
    }
    val monogram = remember(title) { InstantPlaceholderStyle.monogramFor(title) }
    val gradient = remember(topColor, bottomColor) {
        Brush.linearGradient(
            colors = listOf(topColor, bottomColor),
            start = Offset.Zero,
            end = Offset(320f, 180f),
        )
    }
    Box(
        modifier = modifier
            .clip(shape)
            .background(gradient)
            .border(1.dp, FaserfGlass.Hairline, shape),
    ) {
        if (isLoading) {
            FaserfSkeleton(
                modifier = Modifier.fillMaxSize(),
                shape = shape,
                baseColor = Color.Transparent,
                highlightColor = Color.White.copy(alpha = 0.08f),
            )
        }
        if (isBanner) {
            Row(
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center,
                ) {
                    BasicText(
                        text = monogram,
                        style = TextStyle(
                            color = Color.White.copy(alpha = 0.90f),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                        ),
                        maxLines = 1,
                    )
                }
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    BasicText(
                        text = title.ifBlank { "Loading" },
                        style = TextStyle(
                            color = Color.White.copy(alpha = 0.90f),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (!subtitle.isNullOrBlank()) {
                        BasicText(
                            text = subtitle,
                            style = TextStyle(
                                color = Color.White.copy(alpha = 0.62f),
                                fontSize = 10.sp,
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        } else {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(6.dp),
                contentAlignment = Alignment.Center,
            ) {
                BasicText(
                    text = monogram,
                    style = TextStyle(
                        color = Color.White.copy(alpha = 0.92f),
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center,
                    ),
                    maxLines = 1,
                )
            }
        }
    }
}

/**
 * Ambient radial + vertical gradient replacing a harsh flat black frame while the initial
 * cold-start wallpaper or backdrop bitmap decodes.
 */
@Composable
fun InstantBackdropPlaceholder(
    modifier: Modifier = Modifier,
    baseColor: Color = Color(0xFF0A0F18),
    accentColor: Color = Color(0xFF1E293B),
) {
    val verticalBrush = remember(baseColor, accentColor) {
        Brush.verticalGradient(
            0.0f to accentColor.copy(alpha = 0.72f),
            0.45f to baseColor,
            1.0f to baseColor,
        )
    }
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(baseColor)
            .background(verticalBrush),
    )
}

/**
 * Layout-matched TV hero carousel skeleton sharing [LocalSkeletonPhase].
 */
@Composable
fun SkeletonHeroStage(
    modifier: Modifier = Modifier,
    height: Dp = 248.dp,
    shape: Shape = RoundedCornerShape(22.dp),
) {
    SkeletonHeroCard(
        modifier = modifier,
        height = height,
        shape = shape,
    )
}

/**
 * Layout-matched smart feed hero + compact mini cards row skeleton.
 */
@Composable
fun SkeletonSmartFeedRow(
    modifier: Modifier = Modifier,
    horizontalPadding: Dp = 44.dp,
    cardHeight: Dp = 128.dp,
    miniCount: Int = 3,
) {
    LazyRow(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = horizontalPadding),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        userScrollEnabled = false,
    ) {
        item(key = "skel_feed_hero") {
            Box(
                modifier = Modifier
                    .width(340.dp)
                    .height(cardHeight)
                    .clip(RoundedCornerShape(FaserfGlass.RadiusLg))
                    .background(FaserfDarkColors.Surface)
                    .border(1.dp, FaserfGlass.Hairline, RoundedCornerShape(FaserfGlass.RadiusLg))
                    .padding(16.dp),
            ) {
                Column(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.SpaceBetween,
                ) {
                    FaserfSkeleton(Modifier.width(92.dp).height(14.dp), shape = CircleShape)
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        FaserfSkeleton(Modifier.fillMaxWidth(0.70f).height(16.dp), shape = RoundedCornerShape(6.dp))
                        FaserfSkeleton(Modifier.fillMaxWidth(0.48f).height(11.dp), shape = RoundedCornerShape(5.dp))
                    }
                    FaserfSkeleton(Modifier.width(88.dp).height(20.dp), shape = CircleShape)
                }
            }
        }
        items(miniCount, key = { "skel_feed_mini_$it" }) {
            Box(
                modifier = Modifier
                    .width(188.dp)
                    .height(cardHeight)
                    .clip(RoundedCornerShape(FaserfGlass.RadiusLg))
                    .background(FaserfDarkColors.Surface)
                    .border(1.dp, FaserfGlass.Hairline, RoundedCornerShape(FaserfGlass.RadiusLg))
                    .padding(14.dp),
            ) {
                Column(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.SpaceBetween,
                ) {
                    FaserfSkeleton(Modifier.size(22.dp), shape = CircleShape)
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        FaserfSkeleton(Modifier.fillMaxWidth(0.82f).height(13.dp), shape = RoundedCornerShape(5.dp))
                        FaserfSkeleton(Modifier.fillMaxWidth(0.55f).height(10.dp), shape = RoundedCornerShape(5.dp))
                    }
                }
            }
        }
    }
}

/**
 * Layout-matched bento widget grid skeleton sharing [LocalSkeletonPhase].
 * Never starts an independent `rememberInfiniteTransition`.
 */
@Composable
fun SkeletonWidgetGrid(
    modifier: Modifier = Modifier,
    columns: Int = 3,
    count: Int = 6,
    tileHeight: Dp = 136.dp,
) {
    SkeletonEntityGrid(
        modifier = modifier,
        columns = columns,
        count = count,
        tileHeight = tileHeight,
    )
}
