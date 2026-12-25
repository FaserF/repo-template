// SPDX-License-Identifier: MIT
package de.faserf.designsystem.tv

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.OpenInFull
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import de.faserf.designsystem.dpad.faserfFocus
import de.faserf.designsystem.dpad.rememberIsReducedMotion
import de.faserf.designsystem.glass.FaserfGlass
import de.faserf.designsystem.motion.FaserfMotion

@Immutable
data class TvInAppPipState(
    val visible: Boolean = false,
    val corner: TvPipCorner = TvPipCorner.BOTTOM_RIGHT,
    val isPlaying: Boolean = true,
    val title: String = "",
    val subtitle: String = "",
)

/**
 * D-pad focusable floating corner-PiP dock fallback for Google TV 11–13 and OEM devices
 * without native System TV PiP. Animates corner snaps smoothly via spring physics and respects
 * [TvGraphicsCapabilityTier] and Android reduced-motion settings.
 */
@Composable
fun TvInAppPipHost(
    state: TvInAppPipState,
    onExpand: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onCycleCorner: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    dockWidth: Dp = 296.dp,
    dockHeight: Dp = 188.dp,
    edgeMargin: Dp = 24.dp,
    tvTier: TvGraphicsCapabilityTier = LocalFaserfTvGraphicsTier.current,
    pipContent: @Composable BoxScope.() -> Unit,
) {
    val reducedMotion = rememberIsReducedMotion()
    val snapSpec: FiniteAnimationSpec<Dp> = if (reducedMotion) snap() else FaserfMotion.spatialSnappy()
    val colorScheme = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(FaserfGlass.RadiusLg)

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val targetX = when (state.corner) {
            TvPipCorner.TOP_LEFT, TvPipCorner.BOTTOM_LEFT -> edgeMargin
            TvPipCorner.TOP_RIGHT, TvPipCorner.BOTTOM_RIGHT -> (maxWidth - dockWidth - edgeMargin).coerceAtLeast(edgeMargin)
        }
        val targetY = when (state.corner) {
            TvPipCorner.TOP_LEFT, TvPipCorner.TOP_RIGHT -> edgeMargin
            TvPipCorner.BOTTOM_LEFT, TvPipCorner.BOTTOM_RIGHT -> (maxHeight - dockHeight - edgeMargin).coerceAtLeast(edgeMargin)
        }
        val offsetX by animateDpAsState(targetValue = targetX, animationSpec = snapSpec, label = "tv_pip_x")
        val offsetY by animateDpAsState(targetValue = targetY, animationSpec = snapSpec, label = "tv_pip_y")

        AnimatedVisibility(
            visible = state.visible,
            enter = if (reducedMotion) fadeIn(snap()) else fadeIn() + scaleIn(initialScale = 0.90f),
            exit = if (reducedMotion) fadeOut(snap()) else fadeOut() + scaleOut(targetScale = 0.90f),
            modifier = Modifier
                .offset(x = offsetX, y = offsetY)
                .width(dockWidth)
                .height(dockHeight),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .tvAdaptiveGlass(tier = tvTier, shape = shape)
                    .padding(8.dp)
                    .focusGroup(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(FaserfGlass.RadiusMd))
                        .background(colorScheme.surfaceContainerLowest),
                    content = pipContent,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 6.dp)) {
                        if (state.title.isNotBlank()) {
                            Text(
                                text = state.title,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (state.subtitle.isNotBlank()) {
                            Text(
                                text = state.subtitle,
                                style = MaterialTheme.typography.labelSmall,
                                color = colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        PipQuickAction(
                            icon = Icons.Rounded.OpenInFull,
                            description = "Expand PiP",
                            tvTier = tvTier,
                            onClick = onExpand,
                        )
                        PipQuickAction(
                            icon = if (state.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                            description = if (state.isPlaying) "Pause" else "Play",
                            tvTier = tvTier,
                            onClick = onTogglePlayPause,
                        )
                        PipQuickAction(
                            icon = Icons.Rounded.SwapHoriz,
                            description = "Move PiP corner",
                            tvTier = tvTier,
                            onClick = onCycleCorner,
                        )
                        PipQuickAction(
                            icon = Icons.Rounded.Close,
                            description = "Dismiss PiP",
                            tvTier = tvTier,
                            onClick = onDismiss,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PipQuickAction(
    icon: ImageVector,
    description: String,
    tvTier: TvGraphicsCapabilityTier,
    onClick: () -> Unit,
) {
    val colorScheme = MaterialTheme.colorScheme
    Box(
        modifier = Modifier
            .size(32.dp)
            .clip(CircleShape)
            .background(colorScheme.surfaceContainerHigh, CircleShape)
            .faserfFocus(
                shape = CircleShape,
                accent = colorScheme.primary,
                glassTier = tvTier.toGlassTier(),
            )
            .semantics { contentDescription = description }
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = description,
            tint = colorScheme.onSurface,
            modifier = Modifier.size(16.dp),
        )
    }
}
