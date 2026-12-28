// SPDX-License-Identifier: MIT
package de.faserf.search

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.ecosystem.platform.PixelHapticsEngine

/**
 * Horizontal poster-card rail for Media Hub (Jellyfin/Seerr, 2:3 posters) and Music Hub (1:1 covers).
 * Shows clean artwork with a subtle top-right pill badge, 1-line title, and concise non-duplicate subtitle.
 */
@Composable
fun UniversalSearchMediaRail(
    items: List<UniversalSearchItem>,
    isSquareArtwork: Boolean,
    onSelect: (UniversalSearchItem) -> Unit,
    modifier: Modifier = Modifier,
    artworkContent: @Composable (item: UniversalSearchItem, imageModifier: Modifier) -> Unit = { item, mod ->
        DefaultMediaArtworkFallback(item = item, modifier = mod)
    },
) {
    val scheme = MaterialTheme.colorScheme
    val view = LocalView.current
    val cardWidth = if (isSquareArtwork) 112.dp else 112.dp
    val artHeight = if (isSquareArtwork) 112.dp else 164.dp

    LazyRow(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(horizontal = 2.dp, vertical = 2.dp),
    ) {
        items(items, key = { it.id }) { item ->
            Column(
                modifier = Modifier
                    .width(cardWidth)
                    .clip(RoundedCornerShape(16.dp))
                    .clickable {
                        runCatching { PixelHapticsEngine.elasticTick(view.context, view) }
                        onSelect(item)
                    },
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(artHeight)
                        .clip(RoundedCornerShape(16.dp))
                        .background(scheme.surfaceContainerHigh)
                        .border(0.5.dp, scheme.outlineVariant.copy(alpha = 0.24f), RoundedCornerShape(16.dp)),
                ) {
                    if (!item.imageUrl.isNullOrBlank()) {
                        artworkContent(item, Modifier.fillMaxSize())
                    } else {
                        DefaultMediaArtworkFallback(item = item, modifier = Modifier.fillMaxSize())
                    }
                    item.badge?.takeIf { it.isNotBlank() }?.let { badge ->
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = Color(0xCC0B0F1A),
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(6.dp),
                        ) {
                            Text(
                                text = badge,
                                color = Color.White,
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        }
                    }
                }
                Text(
                    text = item.title,
                    color = scheme.onSurface,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (item.subtitle.isNotBlank()) {
                    Text(
                        text = item.subtitle,
                        color = scheme.onSurfaceVariant,
                        fontSize = 10.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun DefaultMediaArtworkFallback(
    item: UniversalSearchItem,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    Box(
        modifier = modifier.background(
            Brush.verticalGradient(
                listOf(
                    scheme.primaryContainer.copy(alpha = 0.72f),
                    scheme.surfaceContainerHighest.copy(alpha = 0.92f),
                ),
            ),
        ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = UniversalSearchIcons.resolve(item.iconKey, item.kind),
            contentDescription = item.title,
            tint = scheme.onPrimaryContainer.copy(alpha = 0.85f),
            modifier = Modifier.size(30.dp),
        )
    }
}
