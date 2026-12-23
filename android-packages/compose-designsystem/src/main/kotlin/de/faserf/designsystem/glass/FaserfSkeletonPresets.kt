// SPDX-License-Identifier: MIT
package de.faserf.designsystem.glass

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.designsystem.tokens.FaserfDarkColors

/**
 * Layout-matched skeleton presets sharing the single [LocalSkeletonPhase] clock.
 * On [FaserfGlassTier.OLED_ZERO_BLUR] / static mode they render zero-cost tonal shapes.
 */
@Composable
fun SkeletonHeroCard(
    modifier: Modifier = Modifier,
    height: Dp = 142.dp,
    shape: Shape = RoundedCornerShape(22.dp),
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .clip(shape)
            .background(FaserfDarkColors.Surface)
            .border(1.dp, FaserfGlass.Hairline, shape)
            .padding(horizontal = 22.dp, vertical = 16.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                FaserfSkeleton(Modifier.width(78.dp).height(18.dp), shape = CircleShape)
                FaserfSkeleton(Modifier.width(64.dp).height(14.dp), shape = CircleShape)
            }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FaserfSkeleton(Modifier.fillMaxWidth(0.45f).height(22.dp), shape = RoundedCornerShape(8.dp))
                FaserfSkeleton(Modifier.fillMaxWidth(0.68f).height(14.dp), shape = RoundedCornerShape(6.dp))
            }
            FaserfSkeleton(Modifier.fillMaxWidth(0.32f).height(12.dp), shape = RoundedCornerShape(6.dp))
        }
    }
}

@Composable
fun SkeletonAppRow(
    modifier: Modifier = Modifier,
    count: Int = 7,
    tileWidth: Dp = 144.dp,
    aspectRatio: Float = 16f / 9f,
    horizontalPadding: Dp = 44.dp,
) {
    LazyRow(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = horizontalPadding),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        userScrollEnabled = false,
    ) {
        items(count, key = { "skel_app_$it" }) {
            FaserfSkeleton(
                modifier = Modifier.width(tileWidth).aspectRatio(aspectRatio),
                shape = RoundedCornerShape(FaserfGlass.RadiusMd),
            )
        }
    }
}

@Composable
fun SkeletonAppGrid(
    modifier: Modifier = Modifier,
    columns: Int = 4,
    rows: Int = 3,
    itemSize: Dp = 64.dp,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        repeat(rows) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                repeat(columns) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        FaserfSkeleton(
                            modifier = Modifier.size(itemSize),
                            shape = RoundedCornerShape(18.dp),
                        )
                        FaserfSkeleton(
                            modifier = Modifier.width(itemSize * 0.85f).height(10.dp),
                            shape = CircleShape,
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun SkeletonMediaRow(
    modifier: Modifier = Modifier,
    titleWidth: Dp = 180.dp,
    count: Int = 5,
    cardWidth: Dp = 220.dp,
    aspectRatio: Float = 16f / 9f,
    horizontalPadding: Dp = 0.dp,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (titleWidth > 0.dp) {
            FaserfSkeleton(
                modifier = Modifier
                    .padding(horizontal = horizontalPadding)
                    .width(titleWidth)
                    .height(16.dp),
                shape = RoundedCornerShape(6.dp),
            )
        }
        LazyRow(
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = horizontalPadding),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            userScrollEnabled = false,
        ) {
            items(count, key = { "skel_media_$it" }) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    FaserfSkeleton(
                        modifier = Modifier.width(cardWidth).aspectRatio(aspectRatio),
                        shape = RoundedCornerShape(FaserfGlass.RadiusMd),
                    )
                    FaserfSkeleton(
                        modifier = Modifier.width(cardWidth * 0.72f).height(12.dp),
                        shape = RoundedCornerShape(5.dp),
                    )
                    FaserfSkeleton(
                        modifier = Modifier.width(cardWidth * 0.44f).height(10.dp),
                        shape = RoundedCornerShape(5.dp),
                    )
                }
            }
        }
    }
}

@Composable
fun SkeletonEntityGrid(
    modifier: Modifier = Modifier,
    columns: Int = 4,
    count: Int = 8,
    tileHeight: Dp = 114.dp,
) {
    val rows = ((count + columns - 1) / columns).coerceAtLeast(1)
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        repeat(rows) { r ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                repeat(columns) { c ->
                    val idx = r * columns + c
                    if (idx < count) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(tileHeight)
                                .clip(RoundedCornerShape(FaserfGlass.RadiusLg))
                                .background(FaserfDarkColors.Surface)
                                .border(1.dp, FaserfGlass.Hairline, RoundedCornerShape(FaserfGlass.RadiusLg))
                                .padding(16.dp),
                        ) {
                            Column(
                                modifier = Modifier.fillMaxSize(),
                                verticalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    FaserfSkeleton(Modifier.size(22.dp), shape = CircleShape)
                                    FaserfSkeleton(Modifier.width(38.dp).height(12.dp), shape = CircleShape)
                                }
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    FaserfSkeleton(Modifier.fillMaxWidth(0.76f).height(14.dp), shape = RoundedCornerShape(5.dp))
                                    FaserfSkeleton(Modifier.fillMaxWidth(0.42f).height(10.dp), shape = RoundedCornerShape(5.dp))
                                }
                            }
                        }
                    } else {
                        Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@Composable
fun SkeletonListRows(
    modifier: Modifier = Modifier,
    count: Int = 5,
    rowHeight: Dp = 64.dp,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        repeat(count) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(rowHeight)
                    .clip(RoundedCornerShape(FaserfGlass.RadiusMd))
                    .background(FaserfDarkColors.Surface)
                    .border(1.dp, FaserfGlass.Hairline, RoundedCornerShape(FaserfGlass.RadiusMd))
                    .padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                FaserfSkeleton(Modifier.size(34.dp), shape = CircleShape)
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    FaserfSkeleton(Modifier.fillMaxWidth(0.52f).height(13.dp), shape = RoundedCornerShape(5.dp))
                    FaserfSkeleton(Modifier.fillMaxWidth(0.78f).height(10.dp), shape = RoundedCornerShape(5.dp))
                }
                FaserfSkeleton(Modifier.width(44.dp).height(20.dp), shape = CircleShape)
            }
        }
    }
}

/**
 * Non-blocking status pill indicating background SWR refresh while cached data stays visible.
 */
@Composable
fun SkeletonSyncBadge(
    syncing: Boolean,
    modifier: Modifier = Modifier,
    label: String = "Syncing",
) {
    AnimatedVisibility(
        visible = syncing,
        enter = fadeIn(),
        exit = fadeOut(),
        modifier = modifier,
    ) {
        Row(
            modifier = Modifier
                .clip(CircleShape)
                .background(Color(0x3338BDF8))
                .border(1.dp, Color(0x6638BDF8), CircleShape)
                .padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            FaserfSkeleton(
                modifier = Modifier.size(6.dp),
                shape = CircleShape,
                baseColor = Color(0xFF38BDF8),
                highlightColor = Color(0xFFE0F2FE),
            )
            BasicText(
                text = label,
                style = TextStyle(
                    color = Color(0xFFE0F2FE),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                ),
            )
        }
    }
}
