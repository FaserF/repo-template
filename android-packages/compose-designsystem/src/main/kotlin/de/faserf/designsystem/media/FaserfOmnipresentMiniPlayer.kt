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
import androidx.compose.runtime.Immutable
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
import de.faserf.designsystem.dpad.faserfFocus
import de.faserf.designsystem.theme.LocalFaserfEcosystemLook

enum class NowPlayingSource {
    NONE,
    MUSIC,
    VIDEO,
    CINEMA,
    SYSTEM_MEDIA,
    REMOTE_DEVICE,
}

enum class MiniPlayerPresentation {
    TV_TOP_PILL,
    PHONE_DOCK_ISLAND,
    OVERLAY_BAR,
}

/**
 * Single cross-surface playback envelope unifying Music Hub, Video Hub, Cinema `:player`,
 * and platform `MediaSession` playback.
 */
@Immutable
data class NowPlayingEnvelope(
    val source: NowPlayingSource = NowPlayingSource.NONE,
    val title: String = "",
    val subtitle: String = "",
    val artworkUrl: String = "",
    val isPlaying: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val mediaId: String = "",
    val streamUrl: String = "",
    val packageName: String = "",
    val canSwitchAudioVideo: Boolean = false,
    val canSkipPrev: Boolean = false,
    val canSkipNext: Boolean = false,
    val isRetained: Boolean = false,
    val canDismiss: Boolean = false,
    val sessionFingerprint: String = "",
    val controlKind: MediaControlKind = MediaControlKind.MUSIC,
    val targetDeviceId: String = "",
    val targetDeviceName: String = "",
    val targetDeviceKind: TargetDeviceKind = TargetDeviceKind.LOCAL,
    val appLabel: String = "",
    val canSeek: Boolean = true,
    val canHandoff: Boolean = false,
    val handoffHint: String = "",
    val volumePercent: Int? = null,
    val isMuted: Boolean = false,
    val playbackSpeed: Float = 1.0f,
) {
    val isActive: Boolean get() = source != NowPlayingSource.NONE && (title.isNotBlank() || source == NowPlayingSource.REMOTE_DEVICE)

    val progressFraction: Float
        get() = if (durationMs > 0L) (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else 0f

    val sourceLabel: String
        get() = when (source) {
            NowPlayingSource.MUSIC -> "Music"
            NowPlayingSource.VIDEO -> "Video"
            NowPlayingSource.CINEMA -> "Cinema"
            NowPlayingSource.SYSTEM_MEDIA -> "Media"
            NowPlayingSource.REMOTE_DEVICE -> targetDeviceName.ifBlank { "TV" }
            NowPlayingSource.NONE -> ""
        }

    companion object {
        val Empty = NowPlayingEnvelope()
    }
}

/**
 * Priority resolver for [NowPlayingEnvelope]:
 * 1. Actively playing source wins in order: CINEMA -> VIDEO -> MUSIC -> SYSTEM_MEDIA.
 * 2. Otherwise paused source wins in order: MUSIC -> VIDEO -> CINEMA -> SYSTEM_MEDIA.
 */
fun resolveNowPlayingEnvelope(
    music: NowPlayingEnvelope? = null,
    video: NowPlayingEnvelope? = null,
    cinema: NowPlayingEnvelope? = null,
    systemMedia: NowPlayingEnvelope? = null,
): NowPlayingEnvelope {
    val candidates = listOfNotNull(cinema, video, music, systemMedia).filter { it.isActive }
    candidates.firstOrNull { it.isPlaying }?.let { return it }
    val pausedOrder = listOfNotNull(music, video, cinema, systemMedia).filter { it.isActive }
    return pausedOrder.firstOrNull() ?: NowPlayingEnvelope.Empty
}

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
                Box(
                    modifier = Modifier
                        .size(26.dp)
                        .clip(CircleShape)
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
                    if (envelope.subtitle.isNotBlank()) {
                        Text(
                            text = envelope.subtitle,
                            color = cs.onSurfaceVariant,
                            fontSize = 9.5.sp,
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
) {
    val look = LocalFaserfEcosystemLook.current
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
        color = cs.surfaceContainerHigh.copy(alpha = look.defaultTintAlpha.coerceIn(0.76f, 1.0f)),
        border = BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.5f)),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp)
            .then(swipeMod),
    ) {
        Column {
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
                        .size(38.dp)
                        .clip(RoundedCornerShape(11.dp))
                        .background(cs.surfaceContainerHighest),
                    contentAlignment = Alignment.Center,
                ) {
                    if (artworkSlot != null) artworkSlot()
                    else Icon(envelopeIcon(envelope), null, tint = cs.primary, modifier = Modifier.size(19.dp))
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
                    Text(
                        text = envelope.subtitle.ifBlank { envelope.appLabel.ifBlank { envelope.sourceLabel } },
                        color = cs.onSurfaceVariant,
                        fontSize = 11.sp,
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
            if (envelope.durationMs > 0L) {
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
        MediaControlKind.TV_REMOTE_GENERIC -> Icons.Rounded.Tv
        MediaControlKind.MUSIC -> if (envelope.source == NowPlayingSource.REMOTE_DEVICE) Icons.Rounded.Tv else Icons.Rounded.MusicNote
    }
    NowPlayingSource.MUSIC, NowPlayingSource.NONE -> Icons.Rounded.MusicNote
}
