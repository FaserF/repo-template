// SPDX-License-Identifier: MIT
package de.faserf.designsystem.media

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.relocation.BringIntoViewResponder
import androidx.compose.foundation.relocation.bringIntoViewResponder
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * D-Pad-first adaptive Now Playing card shared by:
 * - Android TV **Split Hero Stage** (left card matching HeroCarouselRow height)
 * - Compact **Continue Watching** lead card (`compact = true`) when Hero Carousel is hidden
 */
@OptIn(ExperimentalFoundationApi::class)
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
    onSeekDelta: ((Long) -> Unit)? = null,
    onCycleSpeed: (() -> Unit)? = null,
    onOpenHandoff: (() -> Unit)? = null,
    onSwitchAudioVideo: (() -> Unit)? = null,
    backdropSlot: (@Composable () -> Unit)? = null,
    artworkSlot: (@Composable () -> Unit)? = null,
    accentColor: Color = MaterialTheme.colorScheme.primary,
    livePositionMs: Long = envelope.positionMs,
    openFocusModifier: Modifier = Modifier,
    playFocusModifier: Modifier = Modifier,
    rightEscapeFocusRequester: FocusRequester? = null,
    onCardFocusChanged: ((Boolean) -> Unit)? = null,
    onVerticalZoneChanged: ((canMoveUpInside: Boolean, canMoveDownInside: Boolean) -> Unit)? = null,
) {
    if (!envelope.isActive) return
    val shape = RoundedCornerShape(if (compact) 18.dp else 22.dp)
    var isCardFocused by remember { mutableStateOf(false) }
    var topRowFocused by remember { mutableStateOf(false) }
    var bottomRowFocused by remember { mutableStateOf(false) }
    var cardSize by remember { mutableStateOf(IntSize.Zero) }
    val focusScale by animateFloatAsState(
        targetValue = if (isCardFocused && !compact) 1.012f else 1.0f,
        animationSpec = tween(180),
        label = "heroMediaCardScale",
    )
    LaunchedEffect(topRowFocused, bottomRowFocused) {
        onVerticalZoneChanged?.invoke(bottomRowFocused, topRowFocused)
    }
    DisposableEffect(Unit) {
        onDispose { onVerticalZoneChanged?.invoke(false, false) }
    }
    val cardBringIntoViewResponder = remember {
        object : BringIntoViewResponder {
            override fun calculateRectForParent(localRect: Rect): Rect =
                if (cardSize.width > 0 && cardSize.height > 0) {
                    Rect(0f, 0f, cardSize.width.toFloat(), cardSize.height.toFloat())
                } else {
                    localRect
                }

            override suspend fun bringChildIntoView(localRect: () -> Rect?) {}
        }
    }
    val isLive = envelope.controlKind == MediaControlKind.LIVE_TV
    val isWide = envelope.controlKind.isWidescreenArtwork()
    val sourceLbl = envelope.appLabel.ifBlank { envelope.sourceLabel.ifBlank { "Media" } }
    val badgeText = when {
        isLive -> "LIVE · $sourceLbl".uppercase()
        envelope.isPlaying -> sourceLbl.uppercase()
        else -> "$sourceLbl · PAUSED".uppercase()
    }
    val badgeDotColor = if (isLive) Color(0xFFEF4444) else accentColor
    val progress = if (envelope.durationMs > 0L && !isLive) {
        (livePositionMs.toFloat() / envelope.durationMs.toFloat()).coerceIn(0f, 1f)
    } else 0f

    val openBtnFocus = remember { FocusRequester() }
    val handoffBtnFocus = remember { FocusRequester() }
    val dismissBtnFocus = remember { FocusRequester() }
    val playBtnFocus = remember { FocusRequester() }
    val leftActionFocus = remember { FocusRequester() }
    val rightActionFocus = remember { FocusRequester() }
    val showHandoff = onOpenHandoff != null && envelope.canHandoff && !compact
    val showDismiss = onDismiss != null && envelope.canDismiss
    val escapeRight = rightEscapeFocusRequester ?: FocusRequester.Default

    Box(
        modifier = modifier
            .height(cardHeight)
            .onSizeChanged { cardSize = it }
            .bringIntoViewResponder(cardBringIntoViewResponder)
            .let { m -> if (focusScale > 1.001f) m.graphicsLayer { scaleX = focusScale; scaleY = focusScale } else m }
            .clip(shape)
            .background(
                Brush.linearGradient(
                    listOf(accentColor.copy(alpha = 0.24f), Color(0xFF070D1B), Color(0xFF0B1222)),
                ),
            )
            .border(
                width = if (isCardFocused) 2.dp else 1.dp,
                color = if (isCardFocused) Color.White.copy(alpha = 0.94f) else accentColor.copy(alpha = 0.26f),
                shape = shape,
            )
            .onFocusChanged { fs ->
                val focused = fs.hasFocus
                if (focused != isCardFocused) {
                    isCardFocused = focused
                    onCardFocusChanged?.invoke(focused)
                }
            },
    ) {
        if (backdropSlot != null) {
            Box(Modifier.fillMaxSize()) { backdropSlot() }
        }
        Box(
            Modifier
                .fillMaxSize()
                .background(
                    Brush.horizontalGradient(
                        0.0f to Color(0xD8060B17),
                        0.55f to Color(0x99060B17),
                        1.0f to Color(0x33060B17),
                    ),
                ),
        )
        Box(
            Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0.0f to Color(0x28060B17),
                        0.50f to Color(0x18060B17),
                        1.0f to Color(0xE8060B17),
                    ),
                ),
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = if (compact) 12.dp else 16.dp, vertical = if (compact) 10.dp else 14.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            // Top badge + explicit D-Pad utility row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(if (isLive) Color(0x88450A0A) else Color(0x66060B17))
                        .border(0.75.dp, if (isLive) Color(0xAAEF4444) else Color.White.copy(alpha = 0.24f), RoundedCornerShape(999.dp))
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (isLive) {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(badgeDotColor),
                        )
                    } else {
                        Icon(
                            imageVector = heroCardEnvelopeIcon(envelope),
                            contentDescription = null,
                            tint = accentColor,
                            modifier = Modifier.size(11.dp),
                        )
                    }
                    Text(
                        text = badgeText,
                        color = Color.White,
                        fontSize = 9.5.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                    )
                }
                Row(
                    modifier = Modifier.onFocusChanged { topRowFocused = it.hasFocus },
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    HeroCardIconBtn(
                        icon = Icons.AutoMirrored.Rounded.OpenInNew,
                        desc = "Open $sourceLbl",
                        size = if (compact) 26.dp else 30.dp,
                        iconSize = if (compact) 14.dp else 15.dp,
                        accent = accentColor,
                        modifier = openFocusModifier
                            .focusRequester(openBtnFocus)
                            .focusProperties {
                                down = playBtnFocus
                                right = when {
                                    showHandoff -> handoffBtnFocus
                                    showDismiss -> dismissBtnFocus
                                    else -> escapeRight
                                }
                            },
                        onClick = onOpenPlayer,
                    )
                    if (showHandoff) {
                        HeroCardIconBtn(
                            icon = Icons.Rounded.Cast,
                            desc = "Cast or handoff",
                            size = 30.dp,
                            iconSize = 15.dp,
                            accent = accentColor,
                            modifier = Modifier
                                .focusRequester(handoffBtnFocus)
                                .focusProperties {
                                    down = playBtnFocus
                                    left = openBtnFocus
                                    right = if (showDismiss) dismissBtnFocus else escapeRight
                                },
                            onClick = { onOpenHandoff.invoke() },
                        )
                    }
                    if (showDismiss) {
                        HeroCardIconBtn(
                            icon = Icons.Rounded.Close,
                            desc = "Dismiss media card",
                            size = if (compact) 26.dp else 30.dp,
                            iconSize = if (compact) 14.dp else 15.dp,
                            accent = Color(0xFFF87171),
                            modifier = Modifier
                                .focusRequester(dismissBtnFocus)
                                .focusProperties {
                                    down = playBtnFocus
                                    left = if (showHandoff) handoffBtnFocus else openBtnFocus
                                    right = escapeRight
                                },
                            onClick = { onDismiss.invoke() },
                        )
                    }
                }
            }

            // Adaptive artwork (16:9 for Video/Movie/Live TV, 1:1 for Music/Podcast) + Title + Subtitle
            val artWidth = when {
                isWide && compact -> 68.dp
                isWide -> 96.dp
                compact -> 46.dp
                else -> 64.dp
            }
            val artHeight = when {
                isWide && compact -> 40.dp
                isWide -> 54.dp
                compact -> 46.dp
                else -> 64.dp
            }
            val artCorner = if (isWide) 10.dp else if (compact) 10.dp else 14.dp
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(if (compact) 10.dp else 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .width(artWidth)
                        .height(artHeight)
                        .clip(RoundedCornerShape(artCorner))
                        .background(Color(0xFF162036))
                        .border(0.75.dp, accentColor.copy(alpha = if (isWide) 0.25f else 0.42f), RoundedCornerShape(artCorner)),
                    contentAlignment = Alignment.Center,
                ) {
                    if (artworkSlot != null) artworkSlot()
                    else Icon(heroCardEnvelopeIcon(envelope), null, tint = accentColor, modifier = Modifier.size(if (compact) 22.dp else 28.dp))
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

            // Progress bar / LIVE indicator + adaptive D-Pad transport row
            Column(verticalArrangement = Arrangement.spacedBy(if (compact) 6.dp else 8.dp)) {
                if (isLive) {
                    if (!compact) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Box(Modifier.size(6.dp).clip(CircleShape).background(Color(0xFFEF4444)))
                            Text("LIVE", color = Color(0xFFFCA5A5), fontSize = 10.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                } else if (envelope.durationMs > 0L) {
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
                            val rightLabel = if (isWide || envelope.controlKind == MediaControlKind.PODCAST) {
                                formatRemainingDuration(envelope.durationMs, livePositionMs)
                            } else {
                                formatHeroDurationMs(envelope.durationMs)
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(formatHeroDurationMs(livePositionMs), color = Color(0xFF9FB0C8), fontSize = 10.sp)
                                Text(rightLabel, color = Color(0xFF9FB0C8), fontSize = 10.sp)
                            }
                        }
                    }
                } else {
                    Spacer(Modifier.height(2.dp))
                }

                HeroCardTransportRow(
                    envelope = envelope,
                    compact = compact,
                    accentColor = accentColor,
                    playFocusModifier = playFocusModifier,
                    playBtnFocus = playBtnFocus,
                    leftActionFocus = leftActionFocus,
                    rightActionFocus = rightActionFocus,
                    openBtnFocus = openBtnFocus,
                    onTogglePlayPause = onTogglePlayPause,
                    onSkipPrevious = onSkipPrevious,
                    onSkipNext = onSkipNext,
                    onSeekDelta = onSeekDelta,
                    onCycleSpeed = onCycleSpeed,
                    onSwitchAudioVideo = onSwitchAudioVideo,
                    rightEscapeFocusRequester = rightEscapeFocusRequester,
                    onTransportFocusChanged = { bottomRowFocused = it },
                )
            }
        }
    }
}
