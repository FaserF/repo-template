// SPDX-License-Identifier: MIT
package de.faserf.designsystem.media

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeDown
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.Forward10
import androidx.compose.material.icons.rounded.Forward30
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material.icons.rounded.SettingsRemote
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun targetDeviceIcon(kind: TargetDeviceKind): ImageVector = when (kind) {
    TargetDeviceKind.TV -> Icons.Rounded.Tv
    TargetDeviceKind.DESKTOP -> Icons.Rounded.Computer
    TargetDeviceKind.LOCAL -> Icons.Rounded.PhoneAndroid
}

/**
 * Compact header badge row rendered inside the Phone Dock Island when multiple targets exist
 * or when a proactive handoff suggestion is available.
 */
@Composable
internal fun MiniPlayerTopContextRow(
    envelope: NowPlayingEnvelope,
    availableTargetsCount: Int,
    onCycleTarget: ((Int) -> Unit)?,
    onProactiveHandoff: (() -> Unit)?,
    onOpenHandoff: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val showTargetChip = availableTargetsCount > 1 || envelope.targetDeviceKind != TargetDeviceKind.LOCAL
    val showHint = envelope.handoffHint.isNotBlank() && onProactiveHandoff != null
    if (!showTargetChip && !showHint) return

    Row(
        modifier = modifier.padding(start = 10.dp, end = 8.dp, top = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (showTargetChip) {
            val deviceLabel = envelope.targetDeviceName.ifBlank {
                when (envelope.targetDeviceKind) {
                    TargetDeviceKind.TV -> "TV"
                    TargetDeviceKind.DESKTOP -> "PC"
                    TargetDeviceKind.LOCAL -> "Phone"
                }
            }
            val cleanAppLabel = envelope.appLabel.trim()
            val showApp = cleanAppLabel.isNotBlank() &&
                !cleanAppLabel.equals(deviceLabel, ignoreCase = true) &&
                !cleanAppLabel.equals("Device", ignoreCase = true)
            val chipLabel = buildString {
                append(deviceLabel)
                if (showApp) {
                    append(" · ")
                    append(cleanAppLabel)
                }
                if (envelope.targetDeviceKind != TargetDeviceKind.LOCAL && !envelope.isPlaying) {
                    append(" · Paused")
                }
            }
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = if (envelope.targetDeviceKind != TargetDeviceKind.LOCAL) {
                    cs.primaryContainer.copy(alpha = 0.85f)
                } else {
                    cs.surfaceContainerHighest.copy(alpha = 0.72f)
                },
                border = BorderStroke(0.5.dp, cs.outlineVariant.copy(alpha = 0.5f)),
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .clickable(enabled = onCycleTarget != null && availableTargetsCount > 1) {
                        onCycleTarget?.invoke(1)
                    },
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(
                        imageVector = targetDeviceIcon(envelope.targetDeviceKind),
                        contentDescription = null,
                        tint = if (envelope.targetDeviceKind != TargetDeviceKind.LOCAL) cs.onPrimaryContainer else cs.onSurfaceVariant,
                        modifier = Modifier.size(12.dp),
                    )
                    Text(
                        text = chipLabel,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Medium,
                        color = if (envelope.targetDeviceKind != TargetDeviceKind.LOCAL) cs.onPrimaryContainer else cs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (availableTargetsCount > 1) {
                        Box(
                            modifier = Modifier
                                .size(5.dp)
                                .clip(CircleShape)
                                .background(cs.primary),
                        )
                    }
                }
            }
        }
        if (showHint) {
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = cs.tertiaryContainer.copy(alpha = 0.9f),
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .clickable { onProactiveHandoff.invoke() },
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Cast,
                        contentDescription = null,
                        tint = cs.onTertiaryContainer,
                        modifier = Modifier.size(11.dp),
                    )
                    Text(
                        text = envelope.handoffHint,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = cs.onTertiaryContainer,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        } else if (envelope.canHandoff && onOpenHandoff != null) {
            Icon(
                imageVector = Icons.Rounded.Cast,
                contentDescription = "Handoff",
                tint = cs.primary.copy(alpha = 0.9f),
                modifier = Modifier
                    .size(16.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onOpenHandoff),
            )
        }
    }
}

/**
 * Adaptive primary control cluster for the compact Phone Dock Island pill.
 */
@Composable
internal fun AdaptiveMiniPlayerActions(
    envelope: NowPlayingEnvelope,
    onTogglePlayPause: () -> Unit,
    onSkipPrevious: (() -> Unit)?,
    onSkipNext: (() -> Unit)?,
    onSeekDelta: ((Long) -> Unit)?,
    onVolumeStep: ((Int) -> Unit)?,
    onCycleSpeed: (() -> Unit)?,
    onSwitchAudioVideo: (() -> Unit)?,
    onOpenQuickRemote: (() -> Unit)?,
    onOpenHandoff: (() -> Unit)?,
    onDismiss: (() -> Unit)?,
) {
    val cs = MaterialTheme.colorScheme
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        when (envelope.controlKind) {
            MediaControlKind.MUSIC -> {
                if (envelope.canSkipPrev && onSkipPrevious != null) {
                    IconButton(onClick = onSkipPrevious, modifier = Modifier.size(30.dp)) {
                        Icon(Icons.Rounded.SkipPrevious, contentDescription = "Previous", tint = cs.onSurface, modifier = Modifier.size(17.dp))
                    }
                }
                PlayPauseCircleButton(isPlaying = envelope.isPlaying, onClick = onTogglePlayPause)
                if (onSkipNext != null) {
                    IconButton(onClick = onSkipNext, modifier = Modifier.size(30.dp)) {
                        Icon(Icons.Rounded.SkipNext, contentDescription = "Next", tint = cs.onSurface, modifier = Modifier.size(17.dp))
                    }
                }
            }
            MediaControlKind.VIDEO_YT -> {
                if (onSeekDelta != null) {
                    IconButton(onClick = { onSeekDelta(-10_000L) }, modifier = Modifier.size(30.dp)) {
                        Icon(Icons.Rounded.Replay10, contentDescription = "Back 10s", tint = cs.onSurface, modifier = Modifier.size(17.dp))
                    }
                }
                PlayPauseCircleButton(isPlaying = envelope.isPlaying, onClick = onTogglePlayPause)
                if (onSeekDelta != null) {
                    IconButton(onClick = { onSeekDelta(10_000L) }, modifier = Modifier.size(30.dp)) {
                        Icon(Icons.Rounded.Forward10, contentDescription = "Forward 10s", tint = cs.onSurface, modifier = Modifier.size(17.dp))
                    }
                } else if (onSkipNext != null) {
                    IconButton(onClick = onSkipNext, modifier = Modifier.size(30.dp)) {
                        Icon(Icons.Rounded.SkipNext, contentDescription = "Next", tint = cs.onSurface, modifier = Modifier.size(17.dp))
                    }
                }
            }
            MediaControlKind.MOVIE_SERIES -> {
                if (onSeekDelta != null) {
                    IconButton(onClick = { onSeekDelta(-10_000L) }, modifier = Modifier.size(30.dp)) {
                        Icon(Icons.Rounded.Replay10, contentDescription = "Back 10s", tint = cs.onSurface, modifier = Modifier.size(17.dp))
                    }
                }
                PlayPauseCircleButton(isPlaying = envelope.isPlaying, onClick = onTogglePlayPause)
                if (onSeekDelta != null) {
                    IconButton(onClick = { onSeekDelta(30_000L) }, modifier = Modifier.size(30.dp)) {
                        Icon(Icons.Rounded.Forward30, contentDescription = "Forward 30s", tint = cs.onSurface, modifier = Modifier.size(17.dp))
                    }
                }
            }
            MediaControlKind.PODCAST -> {
                if (onSeekDelta != null) {
                    IconButton(onClick = { onSeekDelta(-15_000L) }, modifier = Modifier.size(30.dp)) {
                        Icon(Icons.Rounded.Replay10, contentDescription = "Back 15s", tint = cs.onSurface, modifier = Modifier.size(17.dp))
                    }
                }
                PlayPauseCircleButton(isPlaying = envelope.isPlaying, onClick = onTogglePlayPause)
                if (onSeekDelta != null) {
                    IconButton(onClick = { onSeekDelta(30_000L) }, modifier = Modifier.size(30.dp)) {
                        Icon(Icons.Rounded.Forward30, contentDescription = "Forward 30s", tint = cs.onSurface, modifier = Modifier.size(17.dp))
                    }
                }
                if (onCycleSpeed != null) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = cs.surfaceContainerHighest,
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .clickable(onClick = onCycleSpeed),
                    ) {
                        Text(
                            text = formatPlaybackSpeed(envelope.playbackSpeed),
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            color = cs.primary,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp),
                        )
                    }
                }
            }
            MediaControlKind.LIVE_TV -> {
                if (onSkipPrevious != null) {
                    IconButton(onClick = onSkipPrevious, modifier = Modifier.size(30.dp)) {
                        Icon(Icons.Rounded.SkipPrevious, contentDescription = "Previous channel", tint = cs.onSurface, modifier = Modifier.size(17.dp))
                    }
                }
                PlayPauseCircleButton(isPlaying = envelope.isPlaying, onClick = onTogglePlayPause)
                if (onSkipNext != null) {
                    IconButton(onClick = onSkipNext, modifier = Modifier.size(30.dp)) {
                        Icon(Icons.Rounded.SkipNext, contentDescription = "Next channel", tint = cs.onSurface, modifier = Modifier.size(17.dp))
                    }
                }
            }
            MediaControlKind.TV_REMOTE_GENERIC -> {
                if (onVolumeStep != null) {
                    IconButton(onClick = { onVolumeStep(-1) }, modifier = Modifier.size(30.dp)) {
                        Icon(Icons.AutoMirrored.Rounded.VolumeDown, contentDescription = "Volume down", tint = cs.onSurface, modifier = Modifier.size(17.dp))
                    }
                }
                PlayPauseCircleButton(isPlaying = envelope.isPlaying, onClick = onTogglePlayPause)
                if (onVolumeStep != null) {
                    IconButton(onClick = { onVolumeStep(1) }, modifier = Modifier.size(30.dp)) {
                        Icon(Icons.AutoMirrored.Rounded.VolumeUp, contentDescription = "Volume up", tint = cs.onSurface, modifier = Modifier.size(17.dp))
                    }
                }
            }
        }
        if (envelope.canSwitchAudioVideo && onSwitchAudioVideo != null && envelope.targetDeviceKind == TargetDeviceKind.LOCAL) {
            IconButton(onClick = onSwitchAudioVideo, modifier = Modifier.size(28.dp)) {
                Icon(Icons.Rounded.SwapHoriz, contentDescription = "Switch audio and video", tint = cs.primary, modifier = Modifier.size(16.dp))
            }
        } else if (onOpenHandoff != null && envelope.canHandoff) {
            IconButton(onClick = onOpenHandoff, modifier = Modifier.size(28.dp)) {
                Icon(Icons.Rounded.Cast, contentDescription = "Cast or handoff", tint = cs.primary, modifier = Modifier.size(16.dp))
            }
        }
        if (onOpenQuickRemote != null) {
            IconButton(onClick = onOpenQuickRemote, modifier = Modifier.size(28.dp)) {
                Icon(Icons.Rounded.SettingsRemote, contentDescription = "TV Remote", tint = cs.onSurfaceVariant, modifier = Modifier.size(16.dp))
            }
        }
        if (onDismiss != null && envelope.canDismiss) {
            IconButton(onClick = onDismiss, modifier = Modifier.size(26.dp)) {
                Icon(Icons.Rounded.Close, contentDescription = "Dismiss", tint = cs.onSurfaceVariant, modifier = Modifier.size(15.dp))
            }
        }
    }
}

@Composable
private fun PlayPauseCircleButton(
    isPlaying: Boolean,
    onClick: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    IconButton(
        onClick = onClick,
        modifier = Modifier
            .size(34.dp)
            .clip(CircleShape)
            .background(cs.primary),
    ) {
        Icon(
            imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
            contentDescription = if (isPlaying) "Pause" else "Play",
            tint = cs.onPrimary,
            modifier = Modifier.size(18.dp),
        )
    }
}
