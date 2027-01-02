// SPDX-License-Identifier: MIT
package de.faserf.designsystem.media

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Podcasts
import androidx.compose.material.icons.rounded.SettingsRemote
import androidx.compose.material.icons.rounded.SmartDisplay
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.designsystem.components.faserfBlockUnderlyingTouches
import de.faserf.designsystem.dpad.faserfFocus
import de.faserf.designsystem.theme.LocalFaserfEcosystemLook

/**
 * Unified omnipresent Mini-Player supporting TV top bar pill, Phone dock island, and overlay bar.
 */
@Composable
fun FaserfOmnipresentMiniPlayer(
    envelope: NowPlayingEnvelope,
    presentation: MiniPlayerPresentation,
    onOpenPlayer: () -> Unit,
    onTogglePlayPause: () -> Unit,
    modifier: Modifier = Modifier,
    onSkipPrevious: (() -> Unit)? = null,
    onSkipNext: (() -> Unit)? = null,
    onSwitchAudioVideo: (() -> Unit)? = null,
    onOpenQuickRemote: (() -> Unit)? = null,
    onDismiss: (() -> Unit)? = null,
    showQuickRemote: Boolean = false,
    artworkSlot: (@Composable () -> Unit)? = null,
    onSeekDelta: ((Long) -> Unit)? = null,
    onVolumeStep: ((Int) -> Unit)? = null,
    onCycleSpeed: (() -> Unit)? = null,
    onOpenHandoff: (() -> Unit)? = null,
    onProactiveHandoff: (() -> Unit)? = null,
    onCycleTarget: ((Int) -> Unit)? = null,
    availableTargetsCount: Int = 1,
) {
    AnimatedVisibility(
        visible = envelope.isActive,
        enter = fadeIn(),
        exit = fadeOut(),
        modifier = modifier,
    ) {
        when (presentation) {
            MiniPlayerPresentation.TV_TOP_PILL -> TvTopPillPlayer(
                envelope = envelope,
                onOpenPlayer = onOpenPlayer,
                onTogglePlayPause = onTogglePlayPause,
                onOpenQuickRemote = if (showQuickRemote) onOpenQuickRemote else null,
                artworkSlot = artworkSlot,
            )
            MiniPlayerPresentation.PHONE_DOCK_ISLAND -> PhoneDockIslandPlayer(
                envelope = envelope,
                onOpenPlayer = onOpenPlayer,
                onTogglePlayPause = onTogglePlayPause,
                onSkipPrevious = onSkipPrevious,
                onSkipNext = onSkipNext,
                onSeekDelta = onSeekDelta,
                onVolumeStep = onVolumeStep,
                onCycleSpeed = onCycleSpeed,
                onSwitchAudioVideo = onSwitchAudioVideo,
                onOpenQuickRemote = onOpenQuickRemote,
                onOpenHandoff = onOpenHandoff,
                onProactiveHandoff = onProactiveHandoff,
                onCycleTarget = onCycleTarget,
                availableTargetsCount = availableTargetsCount,
                onDismiss = onDismiss,
                artworkSlot = artworkSlot,
            )
            MiniPlayerPresentation.OVERLAY_BAR -> OverlayBarPlayer(
                envelope = envelope,
                onOpenPlayer = onOpenPlayer,
                onTogglePlayPause = onTogglePlayPause,
                onSkipPrevious = onSkipPrevious,
                onSkipNext = onSkipNext,
                onSeekDelta = onSeekDelta,
                onVolumeStep = onVolumeStep,
                onCycleSpeed = onCycleSpeed,
                onSwitchAudioVideo = onSwitchAudioVideo,
                onOpenQuickRemote = onOpenQuickRemote,
                onOpenHandoff = onOpenHandoff,
                onProactiveHandoff = onProactiveHandoff,
                onCycleTarget = onCycleTarget,
                availableTargetsCount = availableTargetsCount,
                onDismiss = onDismiss,
                artworkSlot = artworkSlot,
            )
        }
    }
}

@Composable
private fun TvTopPillPlayer(
    envelope: NowPlayingEnvelope,
    onOpenPlayer: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onOpenQuickRemote: (() -> Unit)?,
    artworkSlot: (@Composable () -> Unit)?,
) {
    val look = LocalFaserfEcosystemLook.current
    val cs = MaterialTheme.colorScheme
    val pillShape = CircleShape
    Row(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Surface(
            shape = pillShape,
            color = cs.surfaceContainerHigh.copy(alpha = look.defaultTintAlpha.coerceIn(0.62f, 1.0f)),
            border = BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.55f)),
            modifier = Modifier
                .height(38.dp)
                .widthIn(min = 128.dp, max = 232.dp)
                .clip(pillShape)
                .faserfFocus(shape = pillShape, accent = cs.primary)
                .clickable(onClick = onOpenPlayer)
                .semantics { contentDescription = "Now playing: ${envelope.title}" },
        ) {
            Row(
                modifier = Modifier.padding(start = 6.dp, end = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                val isWide = envelope.controlKind.isWidescreenArtwork()
                val isLive = envelope.controlKind == MediaControlKind.LIVE_TV
                Box(
                    modifier = Modifier
                        .width(if (isWide) 36.dp else 26.dp)
                        .height(if (isWide) 22.dp else 26.dp)
                        .clip(if (isWide) RoundedCornerShape(6.dp) else CircleShape)
                        .background(cs.primaryContainer),
                    contentAlignment = Alignment.Center,
                ) {
                    if (artworkSlot != null) artworkSlot()
                    else Icon(envelopeIcon(envelope), null, tint = cs.primary, modifier = Modifier.size(15.dp))
                }
                Column(modifier = Modifier.weight(1f, fill = false)) {
                    Text(
                        text = envelope.title,
                        color = cs.onSurface,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val sub = if (isLive) "LIVE" else envelope.subtitle
                    if (sub.isNotBlank()) {
                        Text(
                            text = sub,
                            color = if (isLive) androidx.compose.ui.graphics.Color(0xFFEF4444) else cs.onSurfaceVariant,
                            fontSize = 9.5.sp,
                            fontWeight = if (isLive) FontWeight.Bold else FontWeight.Normal,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                IconButton(
                    onClick = onTogglePlayPause,
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .faserfFocus(shape = CircleShape, accent = cs.primary),
                ) {
                    Icon(
                        imageVector = if (envelope.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = if (envelope.isPlaying) "Pause" else "Play",
                        tint = cs.primary,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }
        if (onOpenQuickRemote != null) {
            QuickRemoteIconChip(onClick = onOpenQuickRemote, isTv = true)
        }
    }
}

@Composable
private fun PhoneDockIslandPlayer(
    envelope: NowPlayingEnvelope,
    onOpenPlayer: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onSkipPrevious: (() -> Unit)?,
    onSkipNext: (() -> Unit)?,
    onSeekDelta: ((Long) -> Unit)?,
    onVolumeStep: ((Int) -> Unit)?,
    onCycleSpeed: (() -> Unit)?,
    onSwitchAudioVideo: (() -> Unit)?,
    onOpenQuickRemote: (() -> Unit)?,
    onOpenHandoff: (() -> Unit)?,
    onProactiveHandoff: (() -> Unit)?,
    onCycleTarget: ((Int) -> Unit)?,
    availableTargetsCount: Int,
    onDismiss: (() -> Unit)?,
    artworkSlot: (@Composable () -> Unit)?,
    showBorder: Boolean = true,
) {
    val cs = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(22.dp)
    var dragAccum by remember { mutableFloatStateOf(0f) }
    val swipeMod = if (availableTargetsCount > 1 && onCycleTarget != null) {
        Modifier.pointerInput(availableTargetsCount) {
            detectHorizontalDragGestures(
                onDragStart = { dragAccum = 0f },
                onDragEnd = {
                    if (dragAccum > 60f) onCycleTarget(-1)
                    else if (dragAccum < -60f) onCycleTarget(1)
                    dragAccum = 0f
                },
                onHorizontalDrag = { _, delta -> dragAccum += delta },
            )
        }
    } else {
        Modifier
    }
    Surface(
        shape = shape,
        color = cs.surfaceContainerHigh,
        border = if (showBorder) BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.55f)) else null,
        tonalElevation = if (showBorder) 6.dp else 0.dp,
        shadowElevation = if (showBorder) 8.dp else 0.dp,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = if (showBorder) 12.dp else 0.dp)
            .faserfBlockUnderlyingTouches()
            .then(swipeMod),
    ) {
        Column {
            val isWide = envelope.controlKind.isWidescreenArtwork()
            val isLive = envelope.controlKind == MediaControlKind.LIVE_TV
            MiniPlayerTopContextRow(
                envelope = envelope,
                availableTargetsCount = availableTargetsCount,
                onCycleTarget = onCycleTarget,
                onProactiveHandoff = onProactiveHandoff,
                onOpenHandoff = onOpenHandoff,
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onOpenPlayer)
                    .padding(horizontal = 10.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    modifier = Modifier
                        .width(if (isWide) 56.dp else 44.dp)
                        .height(if (isWide) 36.dp else 44.dp)
                        .clip(RoundedCornerShape(if (isWide) 9.dp else 11.dp))
                        .background(cs.surfaceContainerHighest),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(envelopeIcon(envelope), null, tint = cs.primary.copy(alpha = 0.85f), modifier = Modifier.size(19.dp))
                    if (artworkSlot != null) artworkSlot()
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = envelope.title.ifBlank { envelope.appLabel.ifBlank { envelope.sourceLabel } },
                        color = cs.onSurface,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val baseSub = envelope.subtitle.ifBlank { envelope.appLabel.ifBlank { envelope.sourceLabel } }
                    val rem = if (!isLive && (isWide || envelope.controlKind == MediaControlKind.PODCAST) && envelope.durationMs > 0L) {
                        formatRemainingDuration(envelope.durationMs, envelope.positionMs)
                    } else ""
                    val fullSub = when {
                        isLive -> listOf("LIVE", baseSub).filter { it.isNotBlank() }.joinToString(" · ")
                        rem.isNotBlank() -> listOf(baseSub, rem).filter { it.isNotBlank() }.joinToString(" · ")
                        else -> baseSub
                    }
                    Text(
                        text = fullSub,
                        color = if (isLive) androidx.compose.ui.graphics.Color(0xFFEF4444) else cs.onSurfaceVariant,
                        fontSize = 11.sp,
                        fontWeight = if (isLive) FontWeight.SemiBold else FontWeight.Normal,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                AdaptiveMiniPlayerActions(
                    envelope = envelope,
                    onTogglePlayPause = onTogglePlayPause,
                    onSkipPrevious = onSkipPrevious,
                    onSkipNext = onSkipNext,
                    onSeekDelta = onSeekDelta,
                    onVolumeStep = onVolumeStep,
                    onCycleSpeed = onCycleSpeed,
                    onSwitchAudioVideo = onSwitchAudioVideo,
                    onOpenQuickRemote = onOpenQuickRemote,
                    onOpenHandoff = onOpenHandoff,
                    onDismiss = onDismiss,
                )
            }
            if (isLive) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.dp)
                        .background(androidx.compose.ui.graphics.Color(0xFFEF4444).copy(alpha = 0.8f)),
                )
            } else if (envelope.durationMs > 0L) {
                LinearProgressIndicator(
                    progress = { envelope.progressFraction },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.dp),
                    color = cs.primary,
                    trackColor = cs.surfaceContainerHighest.copy(alpha = 0.4f),
                )
            }
        }
    }
}

@Composable
private fun OverlayBarPlayer(
    envelope: NowPlayingEnvelope,
    onOpenPlayer: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onSkipPrevious: (() -> Unit)?,
    onSkipNext: (() -> Unit)?,
    onSeekDelta: ((Long) -> Unit)?,
    onVolumeStep: ((Int) -> Unit)?,
    onCycleSpeed: (() -> Unit)?,
    onSwitchAudioVideo: (() -> Unit)?,
    onOpenQuickRemote: (() -> Unit)?,
    onOpenHandoff: (() -> Unit)?,
    onProactiveHandoff: (() -> Unit)?,
    onCycleTarget: ((Int) -> Unit)?,
    availableTargetsCount: Int,
    onDismiss: (() -> Unit)?,
    artworkSlot: (@Composable () -> Unit)?,
) {
    PhoneDockIslandPlayer(
        envelope = envelope,
        onOpenPlayer = onOpenPlayer,
        onTogglePlayPause = onTogglePlayPause,
        onSkipPrevious = onSkipPrevious,
        onSkipNext = onSkipNext,
        onSeekDelta = onSeekDelta,
        onVolumeStep = onVolumeStep,
        onCycleSpeed = onCycleSpeed,
        onSwitchAudioVideo = onSwitchAudioVideo,
        onOpenQuickRemote = onOpenQuickRemote,
        onOpenHandoff = onOpenHandoff,
        onProactiveHandoff = onProactiveHandoff,
        onCycleTarget = onCycleTarget,
        availableTargetsCount = availableTargetsCount,
        onDismiss = onDismiss,
        artworkSlot = artworkSlot,
        showBorder = false,
    )
}

@Composable
private fun QuickRemoteIconChip(onClick: () -> Unit, isTv: Boolean) {
    val cs = MaterialTheme.colorScheme
    IconButton(
        onClick = onClick,
        modifier = Modifier
            .size(if (isTv) 36.dp else 34.dp)
            .clip(CircleShape)
            .background(cs.surfaceContainerHighest.copy(alpha = 0.72f))
            .let { if (isTv) it.faserfFocus(shape = CircleShape, accent = cs.primary) else it },
    ) {
        Icon(
            imageVector = Icons.Rounded.SettingsRemote,
            contentDescription = "Quick remote",
            tint = cs.onSurface,
            modifier = Modifier.size(17.dp),
        )
    }
}

private fun envelopeIcon(envelope: NowPlayingEnvelope): ImageVector = when (envelope.source) {
    NowPlayingSource.CINEMA -> Icons.Rounded.Movie
    NowPlayingSource.VIDEO -> Icons.Rounded.SmartDisplay
    NowPlayingSource.SYSTEM_MEDIA, NowPlayingSource.REMOTE_DEVICE -> when (envelope.controlKind) {
        MediaControlKind.MOVIE_SERIES -> Icons.Rounded.Movie
        MediaControlKind.VIDEO_YT -> Icons.Rounded.SmartDisplay
        MediaControlKind.PODCAST -> Icons.Rounded.Podcasts
        MediaControlKind.LIVE_TV -> Icons.Rounded.Tv
        MediaControlKind.TV_REMOTE_GENERIC -> Icons.Rounded.Tv
        MediaControlKind.MUSIC -> if (envelope.source == NowPlayingSource.REMOTE_DEVICE) Icons.Rounded.Tv else Icons.Rounded.MusicNote
    }
    NowPlayingSource.MUSIC, NowPlayingSource.NONE -> Icons.Rounded.MusicNote
}
