// SPDX-License-Identifier: MIT
package de.faserf.desktop.shell

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import de.faserf.tokens.FaserfSpatialTokens
import de.faserf.tokens.SpatialDepthMode

/** Desktop-wide spatial depth mode (`OFF` / `SUBTLE` / `CINEMA`). */
val LocalFaserfDesktopSpatialDepthMode = staticCompositionLocalOf { SpatialDepthMode.SUBTLE }

/**
 * Translucent glass card with hairline border and guaranteed explicit [LocalContentColor].
 */
@Composable
fun FaserfGlassCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    contentPadding: PaddingValues = PaddingValues(16.dp),
    containerColor: Color = FaserfColors.GlassSurface,
    contentColor: Color = FaserfColors.Text,
    elevated: Boolean = false,
    enableHoverTilt: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    val palette = LocalFaserfPalette.current
    val depthMode = LocalFaserfDesktopSpatialDepthMode.current
    val depthSpec = FaserfSpatialTokens.specFor(depthMode)
    val depthActive = depthMode != SpatialDepthMode.OFF
    val radius = LocalFaserfMetrics.current.cardCornerRadius
    val shape = RoundedCornerShape(radius)
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val borderColor by animateColorAsState(
        if (hovered && (onClick != null || enableHoverTilt)) palette.accent.copy(alpha = 0.55f) else palette.hairline,
        tween(140),
        label = "glassCardBorder",
    )
    val hoverTilt by animateFloatAsState(
        targetValue = if (hovered && enableHoverTilt && depthActive) depthSpec.focusTiltDeg * 0.65f else 0f,
        animationSpec = tween(180),
        label = "glassCardTilt",
    )
    val hoverLift by animateFloatAsState(
        targetValue = if (hovered && enableHoverTilt && depthActive) -2.5f else 0f,
        animationSpec = tween(180),
        label = "glassCardLift",
    )
    val shadowDp = if (depthActive) {
        val base = depthSpec.elevationDp * (if (elevated || (hovered && enableHoverTilt)) 1.15f else 0.55f)
        base.dp
    } else {
        0.dp
    }
    val rimAlpha = if (depthActive) {
        if (palette.isDark) FaserfSpatialTokens.RimAlphaDark else FaserfSpatialTokens.RimAlphaLight
    } else {
        0f
    }

    Surface(
        modifier = modifier
            .then(if (enableHoverTilt && onClick == null) Modifier.hoverable(interaction) else Modifier)
            .graphicsLayer {
                if (depthActive) {
                    shadowElevation = shadowDp.toPx()
                    this.shape = shape
                    ambientShadowColor = Color.Black.copy(alpha = depthSpec.shadowAlphaAmbient)
                    spotShadowColor = Color.Black.copy(alpha = depthSpec.shadowAlphaKey)
                    translationY = hoverLift
                    if (hoverTilt > 0.01f) {
                        rotationX = hoverTilt * 0.7f
                        rotationY = -hoverTilt * 0.7f
                        cameraDistance = 14f * density
                    }
                    clip = false
                }
            }
            .drawWithContent {
                drawContent()
                if (rimAlpha > 0f) {
                    val outline = shape.createOutline(size, layoutDirection, this)
                    drawOutline(
                        outline = outline,
                        brush = Brush.linearGradient(
                            colors = listOf(
                                Color.White.copy(alpha = rimAlpha),
                                Color.Transparent,
                            ),
                            start = Offset(0f, 0f),
                            end = Offset(0f, size.height * 0.45f),
                        ),
                        style = Stroke(width = 1.dp.toPx()),
                    )
                }
            }
            .then(
                if (onClick != null) {
                    Modifier
                        .clip(shape)
                        .faserfDesktopFocusRing(interaction, shape)
                        .faserfPointerHand()
                        .clickable(
                            interactionSource = interaction,
                            indication = null,
                            onClick = onClick,
                        )
                } else {
                    Modifier
                },
            ),
        shape = shape,
        color = containerColor,
        contentColor = contentColor,
        border = BorderStroke(1.dp, borderColor),
    ) {
        CompositionLocalProvider(LocalContentColor provides contentColor) {
            Column(
                modifier = Modifier.padding(contentPadding),
                content = content,
            )
        }
    }
}

/**
 * Rich hero banner with subtle accent gradient and explicit high-contrast text/actions.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FaserfHeroBanner(
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier,
    badge: String? = null,
    leadingIcon: ImageVector? = null,
    enableHoverTilt: Boolean = true,
    actions: (@Composable RowScope.() -> Unit)? = null,
) {
    val palette = LocalFaserfPalette.current
    val depthMode = LocalFaserfDesktopSpatialDepthMode.current
    val depthSpec = FaserfSpatialTokens.specFor(depthMode)
    val depthActive = depthMode != SpatialDepthMode.OFF
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val hoverTilt by animateFloatAsState(
        targetValue = if (hovered && enableHoverTilt && depthActive) depthSpec.focusTiltDeg * 0.6f else 0f,
        animationSpec = tween(220),
        label = "heroBannerTilt",
    )
    val shape = RoundedCornerShape(LocalFaserfMetrics.current.cardCornerRadius + 4.dp)
    val gradient = Brush.horizontalGradient(
        colors = listOf(
            palette.accent.copy(alpha = if (palette.isDark) 0.22f else 0.14f),
            palette.surfaceElevated,
        ),
    )

    Box(
        modifier = modifier
            .fillMaxWidth()
            .then(if (enableHoverTilt) Modifier.hoverable(interaction) else Modifier)
            .graphicsLayer {
                if (depthActive) {
                    shadowElevation = (depthSpec.elevationDp * 1.15f).dp.toPx()
                    this.shape = shape
                    ambientShadowColor = Color.Black.copy(alpha = depthSpec.shadowAlphaAmbient)
                    spotShadowColor = Color.Black.copy(alpha = depthSpec.shadowAlphaKey)
                    if (hoverTilt > 0.01f) {
                        rotationX = hoverTilt * 0.6f
                        rotationY = -hoverTilt * 0.6f
                        cameraDistance = 14f * density
                    }
                    clip = false
                }
            }
            .clip(shape)
            .background(gradient)
            .border(1.dp, palette.hairline, shape)
            .padding(24.dp),
    ) {
        CompositionLocalProvider(LocalContentColor provides palette.text) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!badge.isNullOrBlank()) {
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(palette.accent.copy(alpha = 0.2f))
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                    ) {
                        Text(
                            text = badge.uppercase(),
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = palette.accent,
                        )
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (leadingIcon != null) {
                        Icon(
                            imageVector = leadingIcon,
                            contentDescription = null,
                            tint = palette.accent,
                            modifier = Modifier.size(30.dp),
                        )
                    }
                    Text(
                        text = title,
                        style = MaterialTheme.typography.headlineSmall,
                        color = palette.text,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.textMuted,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
                if (actions != null) {
                    Spacer(Modifier.height(4.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        itemVerticalAlignment = Alignment.CenterVertically,
                        content = actions,
                    )
                }
            }
        }
    }
}

/**
 * Compact docked continuity bar (now playing / active transfer / session status) with explicit contrast.
 */
@Composable
fun FaserfContinuityBar(
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    progress: Float? = null,
    onClick: (() -> Unit)? = null,
    trailing: (@Composable RowScope.() -> Unit)? = null,
) {
    val palette = LocalFaserfPalette.current
    val interaction = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(0.dp)
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .then(
                if (onClick != null) {
                    Modifier
                        .faserfDesktopFocusRing(interaction, shape)
                        .faserfPointerHand()
                        .clickable(
                            interactionSource = interaction,
                            indication = null,
                            onClick = onClick,
                        )
                } else {
                    Modifier
                },
            ),
        color = palette.surfaceElevated,
        contentColor = palette.text,
        border = BorderStroke(1.dp, palette.hairline),
    ) {
        CompositionLocalProvider(LocalContentColor provides palette.text) {
            Column {
                if (progress != null) {
                    LinearProgressIndicator(
                        progress = { progress.coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth().height(2.dp),
                        color = palette.accent,
                        trackColor = palette.hairline,
                    )
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (icon != null) {
                        Icon(
                            imageVector = icon,
                            contentDescription = null,
                            tint = palette.accent,
                            modifier = Modifier.size(20.dp),
                        )
                        Spacer(Modifier.width(12.dp))
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = palette.text,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.textMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (trailing != null) {
                        Spacer(Modifier.width(12.dp))
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            content = trailing,
                        )
                    }
                }
            }
        }
    }
}

/**
 * Centered empty state card with guaranteed explicit foreground colors and optional CTA button.
 */
@Composable
fun FaserfEmptyState(
    icon: ImageVector,
    title: String,
    description: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    val palette = LocalFaserfPalette.current
    FaserfGlassCard(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(32.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(52.dp)
                    .clip(CircleShape)
                    .background(palette.accent.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = palette.accent,
                    modifier = Modifier.size(26.dp),
                )
            }
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = palette.text,
                textAlign = TextAlign.Center,
            )
            Text(
                text = description,
                style = MaterialTheme.typography.bodyMedium,
                color = palette.textMuted,
                textAlign = TextAlign.Center,
            )
            if (!actionLabel.isNullOrBlank() && onAction != null) {
                Spacer(Modifier.height(4.dp))
                val actionInteraction = remember { MutableInteractionSource() }
                Button(
                    onClick = onAction,
                    interactionSource = actionInteraction,
                    modifier = Modifier
                        .faserfDesktopFocusRing(actionInteraction, CircleShape)
                        .faserfPointerHand(),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = palette.accent,
                        contentColor = palette.onAccent,
                    ),
                ) {
                    Text(actionLabel)
                }
            }
        }
    }
}
