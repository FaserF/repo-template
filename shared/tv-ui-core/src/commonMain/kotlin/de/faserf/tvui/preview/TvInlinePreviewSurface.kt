// SPDX-License-Identifier: MIT
package de.faserf.tvui.preview

import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import de.faserf.tvui.TvColors
import de.faserf.tvui.TvLayout

private const val HERO_CROSSFADE_MS = 380
private const val PREVIEW_SPRING_DAMPING = 0.85f
private const val PREVIEW_SPRING_STIFFNESS = 380f
private const val PREVIEW_CARD_ASPECT_16_9 = 16f / 9f

/**
 * Full-bleed hero backdrop shell supporting smooth crossfade from static artwork
 * into a muted inline video player slot with corner mute badge and hairline progress.
 */
@Composable
fun TvInlinePreviewHeroBackdrop(
    previewState: TvActivePreviewState,
    modifier: Modifier = Modifier,
    itemId: String? = null,
    reducedMotion: Boolean = false,
    showMuteBadge: Boolean = true,
    showProgressBar: Boolean = true,
    badgeAlignment: Alignment = Alignment.TopEnd,
    onProgress: (positionMs: Long, durationMs: Long, isPlaying: Boolean, isBuffering: Boolean) -> Unit,
    artworkSlot: @Composable () -> Unit,
    videoPlayerSlot: @Composable (
        state: TvActivePreviewState,
        onProgress: (Long, Long, Boolean, Boolean) -> Unit,
    ) -> Unit,
) {
    val isActiveForHero = previewState.hasActiveStream &&
        (itemId == null || previewState.activeItemId == itemId)
    val isVideoVisible = isActiveForHero && previewState.isPlaying

    val videoAlpha by animateFloatAsState(
        targetValue = if (isVideoVisible) 1f else 0f,
        animationSpec = if (reducedMotion) snap() else tween(durationMillis = HERO_CROSSFADE_MS),
        label = "tv-inline-hero-alpha",
    )

    Box(modifier = modifier.fillMaxSize()) {
        Box(modifier = Modifier.fillMaxSize()) {
            artworkSlot()
        }

        if (isActiveForHero) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer { alpha = videoAlpha },
            ) {
                videoPlayerSlot(previewState, onProgress)
            }
        }

        if (videoAlpha > 0.01f) {
            if (showMuteBadge) {
                TvPreviewMuteBadge(
                    modifier = Modifier
                        .align(badgeAlignment)
                        .padding(14.dp)
                        .graphicsLayer { alpha = videoAlpha },
                )
            }
            if (showProgressBar) {
                TvPreviewProgressBar(
                    progress = previewState.progressFraction,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .graphicsLayer { alpha = videoAlpha },
                )
            }
        }
    }
}

/**
 * Spring-animated expandable 16:9 preview card shell for focused TV shelf items.
 * Keeps `artworkSlot` visible during buffering, elevates (`zIndex(10f)`) with a subtle
 * backdrop dim halo while active, and disables expansion when [reducedMotion] is enabled.
 */
@Composable
fun TvInlinePreviewExpandableCover(
    focused: Boolean,
    previewState: TvActivePreviewState,
    itemId: String,
    modifier: Modifier = Modifier,
    reducedMotion: Boolean = false,
    baseAspectRatio: Float = PREVIEW_CARD_ASPECT_16_9,
    expandedScale: Float = 1.16f,
    cornerRadius: Dp = TvLayout.CardRadius,
    showMuteBadge: Boolean = true,
    showProgressBar: Boolean = true,
    onProgress: (positionMs: Long, durationMs: Long, isPlaying: Boolean, isBuffering: Boolean) -> Unit,
    artworkSlot: @Composable () -> Unit,
    videoPlayerSlot: @Composable (
        state: TvActivePreviewState,
        onProgress: (Long, Long, Boolean, Boolean) -> Unit,
    ) -> Unit,
) {
    val isActiveForCard = focused && previewState.hasActiveStream && previewState.activeItemId == itemId
    val isVideoVisible = isActiveForCard && previewState.isPlaying

    val motionSpring: FiniteAnimationSpec<Float> = if (reducedMotion) {
        snap()
    } else {
        spring(dampingRatio = PREVIEW_SPRING_DAMPING, stiffness = PREVIEW_SPRING_STIFFNESS)
    }

    val scale by animateFloatAsState(
        targetValue = if (!reducedMotion && isActiveForCard) expandedScale else 1f,
        animationSpec = motionSpring,
        label = "tv-inline-cover-scale",
    )
    val aspectRatio by animateFloatAsState(
        targetValue = if (!reducedMotion && isActiveForCard) PREVIEW_CARD_ASPECT_16_9 else baseAspectRatio,
        animationSpec = motionSpring,
        label = "tv-inline-cover-aspect",
    )
    val haloAlpha by animateFloatAsState(
        targetValue = if (!reducedMotion && isActiveForCard) 0.55f else 0f,
        animationSpec = motionSpring,
        label = "tv-inline-cover-halo",
    )
    val videoAlpha by animateFloatAsState(
        targetValue = if (isVideoVisible) 1f else 0f,
        animationSpec = if (reducedMotion) snap() else tween(durationMillis = HERO_CROSSFADE_MS),
        label = "tv-inline-cover-alpha",
    )

    val cardShape = RoundedCornerShape(cornerRadius)
    val elevated = isActiveForCard || haloAlpha > 0.01f

    Box(
        modifier = modifier
            .then(if (elevated) Modifier.zIndex(10f) else Modifier)
            .aspectRatio(aspectRatio.coerceAtLeast(0.5f)),
    ) {
        if (haloAlpha > 0.01f) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = scale * 1.06f
                        scaleY = scale * 1.08f
                        alpha = haloAlpha
                    }
                    .clip(RoundedCornerShape(cornerRadius + 4.dp))
                    .background(Color(0xFF020617)),
            )
        }

        val cardModifier = if (elevated) {
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                }
                .clip(cardShape)
                .border(1.dp, Color(0x55FFFFFF), cardShape)
        } else {
            Modifier
                .fillMaxSize()
                .clip(cardShape)
        }

        Box(modifier = cardModifier) {
            artworkSlot()

            if (isActiveForCard) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer { alpha = videoAlpha },
                ) {
                    videoPlayerSlot(previewState, onProgress)
                }
            }

            if (videoAlpha > 0.01f) {
                if (showMuteBadge) {
                    TvPreviewMuteBadge(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(8.dp)
                            .graphicsLayer { alpha = videoAlpha },
                    )
                }
                if (showProgressBar) {
                    TvPreviewProgressBar(
                        progress = previewState.progressFraction,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .graphicsLayer { alpha = videoAlpha },
                    )
                }
            }
        }
    }
}

@Composable
private fun TvPreviewMuteBadge(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .size(26.dp)
            .clip(CircleShape)
            .background(Color(0xA6050810))
            .border(0.5.dp, Color(0x40FFFFFF), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = Icons.AutoMirrored.Rounded.VolumeOff,
            contentDescription = "Muted preview",
            tint = Color(0xE6FFFFFF),
            modifier = Modifier.size(14.dp),
        )
    }
}

@Composable
private fun TvPreviewProgressBar(
    progress: Float,
    modifier: Modifier = Modifier,
) {
    val clamped = progress.coerceIn(0f, 1f)
    Box(
        modifier = modifier
            .height(2.dp)
            .background(Color(0x40FFFFFF)),
    ) {
        if (clamped > 0f) {
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .fillMaxWidth(fraction = clamped)
                    .background(TvColors.Accent),
            )
        }
    }
}
