// SPDX-License-Identifier: MIT
package de.faserf.designsystem.media

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Forward10
import androidx.compose.material.icons.rounded.Forward30
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Podcasts
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.SmartDisplay
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Adaptive D-Pad transport control row for [FaserfHeroNowPlayingCard] with deterministic
 * Up/Down/Left/Right focus traversal.
 */
@Composable
internal fun HeroCardTransportRow(
    envelope: NowPlayingEnvelope,
    compact: Boolean,
    accentColor: Color,
    playFocusModifier: Modifier,
    playBtnFocus: FocusRequester,
    leftActionFocus: FocusRequester,
    rightActionFocus: FocusRequester,
    openBtnFocus: FocusRequester,
    onTogglePlayPause: () -> Unit,
    onSkipPrevious: (() -> Unit)?,
    onSkipNext: (() -> Unit)?,
    onSeekDelta: ((Long) -> Unit)?,
    onCycleSpeed: (() -> Unit)?,
    onSwitchAudioVideo: (() -> Unit)?,
    rightEscapeFocusRequester: FocusRequester? = null,
    onTransportFocusChanged: ((Boolean) -> Unit)? = null,
) {
    val sideSize = if (compact) 32.dp else 38.dp
    val sideIcon = if (compact) 18.dp else 20.dp
    val playSize = if (compact) 36.dp else 44.dp
    val playIcon = if (compact) 20.dp else 24.dp

    val showSeek = onSeekDelta != null && envelope.controlKind in setOf(
        MediaControlKind.VIDEO_YT,
        MediaControlKind.MOVIE_SERIES,
        MediaControlKind.PODCAST,
    )
    val leftIsSeek = showSeek
    val rightIsSeek = showSeek

    val backDeltaMs = if (envelope.controlKind == MediaControlKind.PODCAST) -15_000L else -10_000L
    val fwdDeltaMs = if (envelope.controlKind == MediaControlKind.VIDEO_YT) 10_000L else 30_000L
    val fwdIcon = if (envelope.controlKind == MediaControlKind.VIDEO_YT) Icons.Rounded.Forward10 else Icons.Rounded.Forward30

    val hasLeft = if (leftIsSeek) true else (onSkipPrevious != null && (envelope.canSkipPrev || envelope.controlKind == MediaControlKind.LIVE_TV || envelope.controlKind == MediaControlKind.TV_REMOTE_GENERIC))
    val hasRight = if (rightIsSeek) true else (onSkipNext != null && (envelope.canSkipNext || envelope.controlKind == MediaControlKind.LIVE_TV || envelope.controlKind == MediaControlKind.TV_REMOTE_GENERIC))
    val showSpeed = !compact && envelope.controlKind == MediaControlKind.PODCAST && onCycleSpeed != null
    val showAvSwitch = !compact && envelope.controlKind == MediaControlKind.VIDEO_YT && envelope.canSwitchAudioVideo && onSwitchAudioVideo != null
    val speedFocus = remember { FocusRequester() }
    val avSwitchFocus = remember { FocusRequester() }
    val escapeRight = rightEscapeFocusRequester ?: FocusRequester.Default

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .onFocusChanged { onTransportFocusChanged?.invoke(it.hasFocus) },
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (hasLeft) {
            HeroCardIconBtn(
                icon = if (leftIsSeek) Icons.Rounded.Replay10 else Icons.Rounded.SkipPrevious,
                desc = if (leftIsSeek) "Seek back" else "Previous",
                size = sideSize,
                iconSize = sideIcon,
                accent = accentColor,
                modifier = Modifier
                    .focusRequester(leftActionFocus)
                    .focusProperties {
                        up = openBtnFocus
                        right = playBtnFocus
                    },
                onClick = {
                    if (leftIsSeek) onSeekDelta.invoke(backDeltaMs) else onSkipPrevious?.invoke()
                },
            )
        }
        val playRight = when {
            hasRight -> rightActionFocus
            showSpeed -> speedFocus
            showAvSwitch -> avSwitchFocus
            else -> escapeRight
        }
        Box(
            modifier = playFocusModifier
                .size(playSize)
                .focusRequester(playBtnFocus)
                .focusProperties {
                    up = openBtnFocus
                    if (hasLeft) left = leftActionFocus
                    right = playRight
                }
                .heroCardButton(
                    shape = CircleShape,
                    accent = Color.White,
                    defaultBorderWidth = 0.dp,
                    defaultBorderColor = Color.Transparent,
                    onClick = onTogglePlayPause,
                )
                .background(accentColor, CircleShape)
                .semantics {
                    contentDescription = if (envelope.isPlaying) "Pause" else "Resume playback"
                },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = if (envelope.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                contentDescription = null,
                tint = Color(0xFF070C18),
                modifier = Modifier.size(playIcon),
            )
        }
        if (hasRight) {
            val rightNext = when {
                showSpeed -> speedFocus
                showAvSwitch -> avSwitchFocus
                else -> escapeRight
            }
            HeroCardIconBtn(
                icon = if (rightIsSeek) fwdIcon else Icons.Rounded.SkipNext,
                desc = if (rightIsSeek) "Seek forward" else "Next",
                size = sideSize,
                iconSize = sideIcon,
                accent = accentColor,
                modifier = Modifier
                    .focusRequester(rightActionFocus)
                    .focusProperties {
                        up = openBtnFocus
                        left = playBtnFocus
                        right = rightNext
                    },
                onClick = {
                    if (rightIsSeek) onSeekDelta.invoke(fwdDeltaMs) else onSkipNext?.invoke()
                },
            )
        }
        if (showSpeed) {
            val speedLeft = if (hasRight) rightActionFocus else playBtnFocus
            val speedRight = if (showAvSwitch) avSwitchFocus else escapeRight
            Box(
                modifier = Modifier
                    .focusRequester(speedFocus)
                    .focusProperties {
                        up = openBtnFocus
                        left = speedLeft
                        right = speedRight
                    }
                    .heroCardButton(
                        shape = RoundedCornerShape(999.dp),
                        accent = accentColor,
                        defaultBorderWidth = 0.75.dp,
                        defaultBorderColor = Color.White.copy(alpha = 0.22f),
                        onClick = { onCycleSpeed.invoke() },
                    )
                    .background(Color(0x52060B17), RoundedCornerShape(999.dp))
                    .padding(horizontal = 8.dp, vertical = 6.dp)
                    .semantics { contentDescription = "Playback speed ${formatPlaybackSpeed(envelope.playbackSpeed)}" },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = formatPlaybackSpeed(envelope.playbackSpeed),
                    color = Color.White,
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
        if (showAvSwitch) {
            val avLeft = when {
                showSpeed -> speedFocus
                hasRight -> rightActionFocus
                else -> playBtnFocus
            }
            HeroCardIconBtn(
                icon = Icons.Rounded.SwapHoriz,
                desc = "Switch audio and video",
                size = sideSize,
                iconSize = sideIcon,
                accent = accentColor,
                modifier = Modifier
                    .focusRequester(avSwitchFocus)
                    .focusProperties {
                        up = openBtnFocus
                        left = avLeft
                        right = escapeRight
                    },
                onClick = { onSwitchAudioVideo.invoke() },
            )
        }
    }
}

private fun Modifier.heroCardButton(
    shape: Shape,
    accent: Color,
    defaultBorderWidth: Dp = 0.75.dp,
    defaultBorderColor: Color = Color.White.copy(alpha = 0.22f),
    onFocusChange: ((Boolean) -> Unit)? = null,
    onClick: () -> Unit,
): Modifier = composed {
    var focused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(
        targetValue = if (focused) 1.08f else 1f,
        animationSpec = tween(140),
        label = "heroCardBtnScale",
    )
    this
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
        }
        .clip(shape)
        .border(
            width = if (focused) 2.dp else defaultBorderWidth,
            color = if (focused) accent else defaultBorderColor,
            shape = shape,
        )
        .onFocusChanged { state ->
            val now = state.isFocused || state.hasFocus
            if (now != focused) {
                focused = now
                onFocusChange?.invoke(now)
            }
        }
        .onPreviewKeyEvent { ev ->
            if (ev.type == KeyEventType.KeyDown &&
                ev.nativeKeyEvent.repeatCount == 0 &&
                (ev.key == Key.DirectionCenter || ev.key == Key.Enter || ev.key == Key.NumPadEnter)
            ) {
                onClick()
                true
            } else {
                false
            }
        }
        .clickable(role = Role.Button, onClick = onClick)
}

@Composable
internal fun HeroCardIconBtn(
    icon: ImageVector,
    desc: String,
    size: Dp,
    iconSize: Dp,
    accent: Color,
    modifier: Modifier = Modifier,
    onFocusChange: ((Boolean) -> Unit)? = null,
    onClick: () -> Unit,
) {
    Box(
        modifier = modifier
            .size(size)
            .heroCardButton(
                shape = CircleShape,
                accent = accent,
                onFocusChange = onFocusChange,
                onClick = onClick,
            )
            .background(Color(0x52060B17), CircleShape)
            .semantics { contentDescription = desc },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(iconSize))
    }
}

internal fun heroCardEnvelopeIcon(envelope: NowPlayingEnvelope): ImageVector = when (envelope.controlKind) {
    MediaControlKind.MOVIE_SERIES -> Icons.Rounded.Movie
    MediaControlKind.VIDEO_YT -> Icons.Rounded.SmartDisplay
    MediaControlKind.PODCAST -> Icons.Rounded.Podcasts
    MediaControlKind.LIVE_TV -> Icons.Rounded.Tv
    MediaControlKind.TV_REMOTE_GENERIC -> Icons.Rounded.Tv
    MediaControlKind.MUSIC -> if (envelope.source == NowPlayingSource.REMOTE_DEVICE) Icons.Rounded.Tv else Icons.Rounded.MusicNote
}

internal fun formatHeroDurationMs(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val h = totalSec / 3600L
    val m = (totalSec % 3600L) / 60L
    val s = totalSec % 60L
    return if (h > 0L) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}
