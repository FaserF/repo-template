// SPDX-License-Identifier: MIT
package de.faserf.designsystem.media

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.designsystem.dpad.faserfFocus
import de.faserf.designsystem.shell.MediaArtworkPlaceholder
import de.faserf.designsystem.tokens.FaserfDarkColors

/**
 * Pure slot-based 2:3 Portrait poster card with watched checkmark, unplayed count pill,
 * favorite indicator, optional codec/source badge, and deterministic placeholder fallback.
 */
@Composable
fun FaserfPosterCard(
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String = "",
    width: Dp = 144.dp,
    watched: Boolean = false,
    unplayedCount: Int = 0,
    favorite: Boolean = false,
    badge: String? = null,
    progressFraction: Float = 0f,
    isTv: Boolean = false,
    accentColor: Color = MaterialTheme.colorScheme.primary,
    onFocused: (() -> Unit)? = null,
    imageContent: (@Composable BoxScope.() -> Unit)? = null,
) {
    val shape = RoundedCornerShape(14.dp)
    Column(
        modifier = modifier
            .width(width)
            .onFocusChanged { if (it.isFocused) onFocused?.invoke() }
            .let { if (isTv) it.faserfFocus(shape, accent = accentColor, focusedScale = 1.05f) else it }
            .clip(shape)
            .clickable(onClick = onClick),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(2f / 3f)
                .clip(shape)
                .border(0.75.dp, Color.White.copy(alpha = 0.08f), shape),
        ) {
            if (imageContent != null) {
                imageContent()
            } else {
                MediaArtworkPlaceholder(seedKey = title, glyph = Icons.Rounded.Movie, modifier = Modifier.fillMaxSize(), shape = shape)
            }

            if (!badge.isNullOrBlank()) {
                Text(
                    text = badge,
                    color = Color.White,
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(7.dp)
                        .background(Color(0xB8070B14), RoundedCornerShape(6.dp))
                        .border(0.5.dp, Color.White.copy(alpha = 0.2f), RoundedCornerShape(6.dp))
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }

            Row(
                modifier = Modifier.align(Alignment.TopEnd).padding(7.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (favorite) {
                    Icon(Icons.Rounded.Favorite, null, tint = Color(0xFFFB7185), modifier = Modifier.size(16.dp))
                }
                when {
                    unplayedCount > 0 -> Box(
                        modifier = Modifier.background(accentColor, CircleShape).padding(horizontal = 6.dp, vertical = 2.dp),
                    ) {
                        Text("$unplayedCount", color = Color(0xFF070B14), fontSize = 10.sp, fontWeight = FontWeight.ExtraBold)
                    }
                    watched -> Icon(
                        Icons.Rounded.CheckCircle,
                        null,
                        tint = Color(0xFF22C55E),
                        modifier = Modifier.size(20.dp).background(Color(0xAA070B14), CircleShape),
                    )
                }
            }

            if (progressFraction > 0.01f) {
                Box(
                    modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(4.dp).background(Color(0x99000000)),
                ) {
                    Box(modifier = Modifier.fillMaxHeight().fillMaxWidth(progressFraction.coerceIn(0f, 1f)).background(accentColor))
                }
            }
        }
        Text(
            text = title,
            color = Color.White,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 2.dp),
        )
        if (subtitle.isNotBlank()) {
            Text(
                text = subtitle,
                color = FaserfDarkColors.TextMuted,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 2.dp),
            )
        }
    }
}

/** 16:9 Landscape card for Continue Watching, Next Up, Episodes, Seerr Requests & Videos. */
@Composable
fun FaserfLandscapeThumbCard(
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String = "",
    width: Dp = 248.dp,
    progressFraction: Float = 0f,
    topLeftBadge: String? = null,
    topRightBadge: String? = null,
    watched: Boolean = false,
    isTv: Boolean = false,
    accentColor: Color = MaterialTheme.colorScheme.primary,
    onFocused: (() -> Unit)? = null,
    imageContent: (@Composable BoxScope.() -> Unit)? = null,
) {
    val shape = RoundedCornerShape(16.dp)
    Column(
        modifier = modifier
            .width(width)
            .onFocusChanged { if (it.isFocused) onFocused?.invoke() }
            .let { if (isTv) it.faserfFocus(shape, accent = accentColor, focusedScale = 1.045f) else it }
            .clip(shape)
            .clickable(onClick = onClick),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .clip(shape)
                .border(0.75.dp, Color.White.copy(alpha = 0.08f), shape),
        ) {
            if (imageContent != null) {
                imageContent()
            } else {
                MediaArtworkPlaceholder(seedKey = title, glyph = Icons.Rounded.Movie, modifier = Modifier.fillMaxSize(), shape = shape)
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .align(Alignment.BottomCenter)
                    .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xCC070B14)))),
            )
            if (!topLeftBadge.isNullOrBlank()) {
                Text(
                    text = topLeftBadge,
                    color = Color.White,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(8.dp)
                        .background(Color(0xC4070B14), RoundedCornerShape(6.dp))
                        .padding(horizontal = 7.dp, vertical = 2.dp),
                )
            }
            when {
                !topRightBadge.isNullOrBlank() -> Text(
                    text = topRightBadge,
                    color = Color.White,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(8.dp)
                        .background(accentColor.copy(alpha = 0.90f), RoundedCornerShape(6.dp))
                        .padding(horizontal = 7.dp, vertical = 2.dp),
                )
                watched -> Icon(
                    Icons.Rounded.CheckCircle,
                    null,
                    tint = Color(0xFF22C55E),
                    modifier = Modifier.align(Alignment.TopEnd).padding(8.dp).size(20.dp),
                )
            }
            if (progressFraction > 0.01f) {
                Box(
                    modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(4.dp).background(Color(0x88FFFFFF)),
                ) {
                    Box(modifier = Modifier.fillMaxHeight().fillMaxWidth(progressFraction.coerceIn(0f, 1f)).background(accentColor))
                }
            }
        }
        Text(
            text = title,
            color = Color.White,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 2.dp),
        )
        if (subtitle.isNotBlank()) {
            Text(
                text = subtitle,
                color = FaserfDarkColors.TextMuted,
                fontSize = 11.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 2.dp),
            )
        }
    }
}

/** 1:1 borderless square cover card for albums, playlists, mixes, and radio stations. */
@Composable
fun FaserfSquareCoverCard(
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 152.dp,
    badge: String? = null,
    isTv: Boolean = false,
    accentColor: Color = MaterialTheme.colorScheme.primary,
    onFocused: (() -> Unit)? = null,
    imageContent: (@Composable BoxScope.() -> Unit)? = null,
) {
    val shape = RoundedCornerShape(16.dp)
    Column(
        modifier = modifier
            .width(size)
            .onFocusChanged { if (it.isFocused) onFocused?.invoke() }
            .let { if (isTv) it.faserfFocus(shape, accent = accentColor, focusedScale = 1.05f) else it }
            .clip(shape)
            .clickable(onClick = onClick),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier.size(size).clip(shape).border(0.5.dp, Color.White.copy(alpha = 0.08f), shape),
            contentAlignment = Alignment.Center,
        ) {
            if (imageContent != null) {
                imageContent()
            } else {
                MediaArtworkPlaceholder(seedKey = title, glyph = Icons.Rounded.MusicNote, modifier = Modifier.fillMaxSize(), shape = shape)
            }
            if (!badge.isNullOrBlank()) {
                Text(
                    text = badge,
                    color = Color.White,
                    fontSize = 8.5.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(7.dp)
                        .background(Color(0xB8070B14), RoundedCornerShape(999.dp))
                        .padding(horizontal = 7.dp, vertical = 2.dp),
                )
            }
        }
        Text(title, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (subtitle.isNotBlank()) {
            Text(subtitle, color = FaserfDarkColors.TextMuted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Circular artist card with centered name for Music Hub shelves & search results. */
@Composable
fun FaserfArtistCircleCard(
    name: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 124.dp,
    isTv: Boolean = false,
    accentColor: Color = MaterialTheme.colorScheme.primary,
    imageContent: (@Composable BoxScope.() -> Unit)? = null,
) {
    Column(
        modifier = modifier
            .width(size + 12.dp)
            .let { if (isTv) it.faserfFocus(RoundedCornerShape(16.dp), accent = accentColor, focusedScale = 1.05f) else it }
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            modifier = Modifier.size(size).clip(CircleShape).border(1.dp, Color.White.copy(alpha = 0.12f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            if (imageContent != null) {
                imageContent()
            } else {
                MediaArtworkPlaceholder(seedKey = name, glyph = Icons.Rounded.Person, modifier = Modifier.fillMaxSize(), shape = CircleShape)
            }
        }
        Text(
            text = name,
            color = Color.White,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
    }
}
