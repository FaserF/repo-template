// SPDX-License-Identifier: MIT
package de.faserf.designsystem.media

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.SmartDisplay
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.designsystem.dpad.faserfFocus

/**
 * D-Pad-first Now Playing card shared by:
 * - Android TV **Split Hero Stage** (left card matching HeroCarouselRow height)
 * - Compact **Continue Watching** lead card (`compact = true`) when Hero Carousel is hidden
 */
@Composable
fun FaserfHeroNowPlayingCard(
    envelope: NowPlayingEnvelope,
    onOpenPlayer: () -> Unit,
    onTogglePlayPause: () -> Unit,
    modifier: Modifier = Modifier,
    cardHeight: Dp = 248.dp,
    compact: Boolean = false,
    onSkipPrevious: (() -> Unit)? = null,
    onSkipNext: (() -> Unit)? = null,
    onDismiss: (() -> Unit)? = null,
    backdropSlot: (@Composable () -> Unit)? = null,
    artworkSlot: (@Composable () -> Unit)? = null,
    accentColor: Color = MaterialTheme.colorScheme.primary,
    livePositionMs: Long = envelope.positionMs,
    openFocusModifier: Modifier = Modifier,
    playFocusModifier: Modifier = Modifier,
) {
    if (!envelope.isActive) return
    val shape = RoundedCornerShape(if (compact) 18.dp else 22.dp)
    val badgeText = when {
        envelope.isPlaying -> envelope.sourceLabel.ifBlank { "Playing" }.uppercase()
        envelope.isRetained -> "${envelope.sourceLabel.ifBlank { "Media" }} · PAUSED".uppercase()
        else -> "${envelope.sourceLabel.ifBlank { "Media" }} · PAUSED".uppercase()
    }
    val progress = if (envelope.durationMs > 0L) {
        (livePositionMs.toFloat() / envelope.durationMs.toFloat()).coerceIn(0f, 1f)
    } else envelope.progressFraction

    Box(
        modifier = modifier
            .height(cardHeight)
            .clip(shape)
            .background(Color(0xFF0A101E))
            .border(1.dp, if (envelope.isPlaying) accentColor.copy(alpha = 0.55f) else Color.White.copy(alpha = 0.16f), shape),
    ) {
        if (backdropSlot != null) {
            Box(Modifier.fillMaxSize()) { backdropSlot() }
        }
        Box(
            Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0.0f to Color(0x80070B16),
                        0.45f to Color(0xC2070B16),
                        1.0f to Color(0xF5070B16),
                    ),
                ),
        )
        Box(
            Modifier
                .fillMaxSize()
                .background(
                    Brush.radialGradient(
                        colors = listOf(accentColor.copy(alpha = if (envelope.isPlaying) 0.28f else 0.14f), Color.Transparent),
                        radius = 520f,
                    ),
                ),
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = if (compact) 12.dp else 16.dp, vertical = if (compact) 10.dp else 14.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            // Top badge + optional Dismiss / Open
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(accentColor.copy(alpha = if (envelope.isPlaying) 0.24f else 0.14f))
                        .border(0.75.dp, accentColor.copy(alpha = 0.6f), RoundedCornerShape(999.dp))
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = heroCardSourceIcon(envelope.source),
                        contentDescription = null,
                        tint = accentColor,
                        modifier = Modifier.size(11.dp),
                    )
                    Text(
                        text = badgeText,
                        color = Color.White,
                        fontSize = 9.5.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    HeroCardIconBtn(
                        icon = Icons.AutoMirrored.Rounded.OpenInNew,
                        desc = "Open ${envelope.sourceLabel.ifBlank { "player" }}",
                        size = if (compact) 26.dp else 30.dp,
                        iconSize = if (compact) 14.dp else 15.dp,
                        accent = accentColor,
                        modifier = openFocusModifier,
                        onClick = onOpenPlayer,
                    )
                    if (onDismiss != null && envelope.canDismiss) {
                        HeroCardIconBtn(
                            icon = Icons.Rounded.Close,
                            desc = "Dismiss media card",
                            size = if (compact) 26.dp else 30.dp,
                            iconSize = if (compact) 14.dp else 15.dp,
                            accent = Color(0xFFF87171),
                            onClick = onDismiss,
                        )
                    }
                }
            }

            // Artwork + Title + Subtitle
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(role = Role.Button, onClick = onOpenPlayer)
                    .padding(vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(if (compact) 10.dp else 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(if (compact) 46.dp else 64.dp)
                        .clip(RoundedCornerShape(if (compact) 10.dp else 14.dp))
                        .background(Color(0xFF162036))
                        .border(0.75.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(if (compact) 10.dp else 14.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    if (artworkSlot != null) artworkSlot()
                    else Icon(heroCardSourceIcon(envelope.source), null, tint = accentColor, modifier = Modifier.size(if (compact) 22.dp else 28.dp))
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = envelope.title,
                        color = Color.White,
                        fontSize = if (compact) 13.sp else 16.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = if (compact) 1 else 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (envelope.subtitle.isNotBlank()) {
                        Text(
                            text = envelope.subtitle,
                            color = Color(0xFFC2CEE0),
                            fontSize = if (compact) 11.sp else 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            // Progress bar + inline D-Pad transport controls
            Column(verticalArrangement = Arrangement.spacedBy(if (compact) 6.dp else 8.dp)) {
                if (envelope.durationMs > 0L) {
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        LinearProgressIndicator(
                            progress = { progress },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(3.dp)
                                .clip(CircleShape),
                            color = accentColor,
                            trackColor = Color.White.copy(alpha = 0.18f),
                        )
                        if (!compact) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(formatDurationMs(livePositionMs), color = Color(0xFF9FB0C8), fontSize = 10.sp)
                                Text(formatDurationMs(envelope.durationMs), color = Color(0xFF9FB0C8), fontSize = 10.sp)
                            }
                        }
                    }
                } else {
                    Spacer(Modifier.height(2.dp))
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (onSkipPrevious != null && envelope.canSkipPrev) {
                        HeroCardIconBtn(
                            icon = Icons.Rounded.SkipPrevious,
                            desc = "Previous track",
                            size = if (compact) 32.dp else 38.dp,
                            iconSize = if (compact) 18.dp else 21.dp,
                            accent = accentColor,
                            onClick = onSkipPrevious,
                        )
                    }
                    Box(
                        modifier = playFocusModifier
                            .size(if (compact) 36.dp else 44.dp)
                            .clip(CircleShape)
                            .background(accentColor)
                            .faserfFocus(shape = CircleShape, accent = Color.White)
                            .clickable(role = Role.Button, onClick = onTogglePlayPause)
                            .semantics {
                                contentDescription = if (envelope.isPlaying) "Pause" else "Resume playback"
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = if (envelope.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            contentDescription = null,
                            tint = Color(0xFF070C18),
                            modifier = Modifier.size(if (compact) 20.dp else 24.dp),
                        )
                    }
                    if (onSkipNext != null && envelope.canSkipNext) {
                        HeroCardIconBtn(
                            icon = Icons.Rounded.SkipNext,
                            desc = "Next track",
                            size = if (compact) 32.dp else 38.dp,
                            iconSize = if (compact) 18.dp else 21.dp,
                            accent = accentColor,
                            onClick = onSkipNext,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun HeroCardIconBtn(
    icon: ImageVector,
    desc: String,
    size: Dp,
    iconSize: Dp,
    accent: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(Color(0x99131C30))
            .border(0.75.dp, Color.White.copy(alpha = 0.20f), CircleShape)
            .faserfFocus(shape = CircleShape, accent = accent)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = desc },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(iconSize))
    }
}

private fun heroCardSourceIcon(source: NowPlayingSource): ImageVector = when (source) {
    NowPlayingSource.CINEMA -> Icons.Rounded.Movie
    NowPlayingSource.VIDEO -> Icons.Rounded.SmartDisplay
    NowPlayingSource.MUSIC, NowPlayingSource.SYSTEM_MEDIA, NowPlayingSource.NONE -> Icons.Rounded.MusicNote
}

private fun formatDurationMs(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val h = totalSec / 3600L
    val m = (totalSec % 3600L) / 60L
    val s = totalSec % 60L
    return if (h > 0L) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}
