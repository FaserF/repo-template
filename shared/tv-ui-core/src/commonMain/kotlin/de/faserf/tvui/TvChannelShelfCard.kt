// SPDX-License-Identifier: MIT
package de.faserf.tvui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Centralized Android TV & Desktop Home channel shelf card matching the launcher's
 * `ContinueCard` / `TvFocusSurface` design language (white focus ring, smooth scale,
 * rounded corners, optional source badge pill, and bottom scrim title overlay).
 */
@Composable
fun TvChannelShelfCard(
    title: String,
    cardWidth: Dp,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    badge: String? = null,
    aspectRatio: Float = 16f / 9f,
    focusedScale: Float = 1.07f,
    showSourceBadge: Boolean = true,
    showItemTitle: Boolean = true,
    enabled: Boolean = true,
    onFocusChanged: ((Boolean) -> Unit)? = null,
    artworkContent: @Composable BoxScope.(focused: Boolean) -> Unit,
) {
    val safeAspect = aspectRatio.coerceIn(0.5f, 2.5f)
    Column(
        modifier = modifier.width(cardWidth),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        TvFocusSurface(
            onClick = onClick,
            onFocusChanged = onFocusChanged,
            enabled = enabled,
            focusedScale = focusedScale,
            focusedBorderColor = Color.White,
            focusedBorderWidth = 2.5.dp,
            shape = RoundedCornerShape(TvLayout.CardRadius),
            containerColor = TvColors.Surface,
            focusedContainerColor = TvColors.Surface,
            focusedContentColor = Color.White,
            unfocusedContentColor = Color.White,
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(safeAspect),
        ) { focused ->
            Box(modifier = Modifier.fillMaxSize()) {
                artworkContent(focused)
                if (showSourceBadge && !badge.isNullOrBlank()) {
                    Text(
                        text = badge,
                        color = Color.White,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(8.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(Color(0xC8020617))
                            .padding(horizontal = 8.dp, vertical = 2.dp),
                    )
                }
                if (showItemTitle) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .fillMaxWidth()
                            .background(
                                Brush.verticalGradient(
                                    listOf(
                                        Color.Transparent,
                                        Color(if (focused) 0xD9000000 else 0xB3000000),
                                    ),
                                ),
                            )
                            .padding(horizontal = 10.dp, vertical = 7.dp),
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                            Text(
                                text = title,
                                color = Color.White,
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontSize = 12.sp,
                                    fontWeight = if (focused) FontWeight.SemiBold else FontWeight.Medium,
                                ),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (!subtitle.isNullOrBlank()) {
                                Text(
                                    text = subtitle,
                                    color = Color(0xCCD1D5DB),
                                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
