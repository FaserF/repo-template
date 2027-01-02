// SPDX-License-Identifier: MIT
package de.faserf.tvui

import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Rounded 16:9 Android TV app tile matching `docs/screenshots/home.png`. */
@Composable
fun TvAppCard(
    title: String,
    icon: ImageVector? = null,
    artworkUrl: String? = null,
    accentColor: Color = Color(0xFF1F2B3F),
    badge: String? = null,
    compact: Boolean = false,
    tileWidth: Dp = TvLayout.appTileWidth(compact),
    onFocusChanged: ((Boolean) -> Unit)? = null,
    onClick: () -> Unit,
) {
    val bridge = LocalTvPlatformBridge.current
    TvFocusSurface(
        onClick = onClick,
        onFocusChanged = onFocusChanged,
        shape = RoundedCornerShape(TvLayout.CardRadius),
        containerColor = accentColor,
        focusedContainerColor = accentColor,
        focusedContentColor = Color.White,
        unfocusedContentColor = Color.White,
        focusedScale = 1.07f,
        modifier = Modifier.width(tileWidth).aspectRatio(16f / 9f),
    ) { isFocused ->
        if (!artworkUrl.isNullOrBlank()) {
            bridge.AsyncImage(
                model = artworkUrl,
                contentDescription = title,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
                fallback = { TvAppTileFallback(title, icon) },
            )
        } else {
            TvAppTileFallback(title, icon)
        }
        if (!badge.isNullOrBlank()) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(6.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(Color(0xCC0B101A))
                    .padding(horizontal = 5.dp, vertical = 2.dp),
            ) {
                Text(badge, style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp, fontWeight = FontWeight.SemiBold), color = TvColors.Accent)
            }
        }
        if (isFocused && !artworkUrl.isNullOrBlank()) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xAA000000))))
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            ) {
                Text(title, style = MaterialTheme.typography.labelSmall, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun TvAppTileFallback(title: String, icon: ImageVector?) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        if (icon != null) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Icon(icon, contentDescription = title, tint = Color.White, modifier = Modifier.size(28.dp))
                Text(title, style = MaterialTheme.typography.labelSmall, color = Color(0xE6FFFFFF), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        } else {
            Text(
                title,
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 10.dp),
            )
        }
    }
}

/** Exact 3x3 grid "All Apps" tile from the Android TV dock (`docs/screenshots/home.png`). */
@Composable
fun TvAllAppsTile(
    compact: Boolean = false,
    tileWidth: Dp = TvLayout.appTileWidth(compact),
    onClick: () -> Unit,
) {
    TvFocusSurface(
        onClick = onClick,
        shape = RoundedCornerShape(TvLayout.CardRadius),
        containerColor = Color(0xCC202938),
        focusedContainerColor = TvColors.FocusBackground,
        focusedContentColor = TvColors.FocusForeground,
        unfocusedContentColor = Color.White,
        focusedScale = 1.07f,
        modifier = Modifier.width(tileWidth).aspectRatio(16f / 9f),
    ) {
        Icon(
            Icons.Default.GridView,
            contentDescription = "All apps",
            modifier = Modifier.align(Alignment.Center).size(30.dp),
        )
    }
}

@Composable
fun TvMediaPosterCard(
    title: String,
    subtitle: String = "",
    artworkUrl: String? = null,
    progress: Float = 0f,
    landscape: Boolean = true,
    onFocusChanged: ((Boolean) -> Unit)? = null,
    onClick: () -> Unit,
) {
    val bridge = LocalTvPlatformBridge.current
    val width = if (landscape) 220.dp else 148.dp
    val ratio = if (landscape) 16f / 9f else 2f / 3f
    Column(modifier = Modifier.width(width), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        TvFocusSurface(
            onClick = onClick,
            onFocusChanged = onFocusChanged,
            shape = RoundedCornerShape(16.dp),
            containerColor = Color(0xFF151E2E),
            focusedContainerColor = Color(0xFF1E293D),
            focusedScale = 1.05f,
            modifier = Modifier.fillMaxWidth().aspectRatio(ratio),
        ) {
            bridge.AsyncImage(
                model = artworkUrl,
                contentDescription = title,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
                fallback = {
                    Box(Modifier.fillMaxSize().background(Brush.linearGradient(listOf(Color(0xFF1A2538), Color(0xFF0E1522)))), contentAlignment = Alignment.Center) {
                        Text(title.take(18), style = MaterialTheme.typography.titleSmall, color = Color(0xCCFFFFFF), maxLines = 2, modifier = Modifier.padding(12.dp))
                    }
                },
            )
            if (progress > 0.01f) {
                LinearProgressIndicator(
                    progress = { progress.coerceIn(0f, 1f) },
                    modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(3.dp),
                    color = TvColors.Accent,
                    trackColor = Color(0x66000000),
                )
            }
        }
        Text(title, style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium), color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (subtitle.isNotBlank()) {
            Text(subtitle, style = MaterialTheme.typography.labelSmall, color = TvColors.Secondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
fun TvHeroBannerCard(
    title: String,
    subtitle: String,
    ctaLabel: String,
    onPrimaryClick: () -> Unit,
    secondaryLabel: String? = null,
    onSecondaryClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth().padding(horizontal = TvLayout.SafeHorizontal),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.displayLarge.copy(fontSize = 36.sp, lineHeight = 42.sp, fontWeight = FontWeight.Bold),
            color = Color.White,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodyLarge,
            color = Color(0xD8E4ECF8),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth(0.62f),
        )
        Spacer(Modifier.height(4.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            TvFocusSurface(
                onClick = onPrimaryClick,
                shape = RoundedCornerShape(999.dp),
                containerColor = Color.White,
                focusedContainerColor = TvColors.Accent,
                focusedContentColor = Color(0xFF0A0E17),
                unfocusedContentColor = Color(0xFF0A0E17),
                focusedScale = 1.05f,
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 22.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                    Text(ctaLabel, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                }
            }
            if (!secondaryLabel.isNullOrBlank() && onSecondaryClick != null) {
                TvFocusSurface(
                    onClick = onSecondaryClick,
                    shape = RoundedCornerShape(999.dp),
                    containerColor = Color(0x551F293B),
                    focusedContainerColor = Color.White,
                    focusedContentColor = Color(0xFF0A0E17),
                    unfocusedContentColor = Color.White,
                    focusedScale = 1.05f,
                ) {
                    Text(
                        secondaryLabel,
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
                    )
                }
            }
        }
    }
}

@Composable
fun TvShelfRow(
    title: String,
    modifier: Modifier = Modifier,
    content: androidx.compose.foundation.lazy.LazyListScope.() -> Unit,
) {
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
            color = Color(0xF0F1F5F9),
            modifier = Modifier.padding(horizontal = TvLayout.SafeHorizontal),
        )
        LazyRow(
            contentPadding = PaddingValues(horizontal = TvLayout.SafeHorizontal),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            content = content,
        )
    }
}
