// SPDX-License-Identifier: MIT
package de.faserf.designsystem.widgets

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

data class FaserfPosterItem(
    val id: String,
    val title: String,
    val subtitle: String = "",
    val imageUrl: String = "",
    val badge: String = "",
    val onClick: () -> Unit = {},
)

/**
 * Shared M3 Expressive frosted glass container used by Phone home widgets and TV Bento cards.
 */
@Composable
fun FaserfSmartWidgetCard(
    modifier: Modifier = Modifier,
    accent: Color = MaterialTheme.colorScheme.primary,
    cornerRadius: Dp = 24.dp,
    contentPadding: PaddingValues = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
    containerAlpha: Float = 0.72f,
    isEditing: Boolean = false,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val isDark = cs.surface.luminance() < 0.45f
    val shape = RoundedCornerShape(cornerRadius)
    val baseColor = if (isDark) cs.surfaceContainerHigh else cs.surfaceContainerLowest
    val bgBrush = Brush.verticalGradient(
        listOf(
            baseColor.copy(alpha = (containerAlpha + 0.06f).coerceAtMost(0.92f)),
            baseColor.copy(alpha = containerAlpha.coerceIn(0.45f, 0.88f)),
        ),
    )
    val borderColor = when {
        isEditing -> cs.primary.copy(alpha = 0.85f)
        isDark -> Color.White.copy(alpha = 0.14f)
        else -> cs.outlineVariant.copy(alpha = 0.45f)
    }
    val clickMod = if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier

    Surface(
        modifier = modifier
            .clip(shape)
            .then(clickMod)
            .border(BorderStroke(if (isEditing) 1.5.dp else 1.dp, borderColor), shape),
        shape = shape,
        color = Color.Transparent,
        tonalElevation = if (isDark) 4.dp else 2.dp,
    ) {
        Column(
            modifier = Modifier
                .background(bgBrush)
                .background(
                    Brush.radialGradient(
                        listOf(accent.copy(alpha = if (isDark) 0.10f else 0.06f), Color.Transparent),
                    ),
                )
                .padding(contentPadding),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            content = content,
        )
    }
}

/**
 * Width-aware widget header that never clips short titles on narrow phone grid spans:
 * collapses text badges to a compact dot when available width is below `185.dp`.
 */
@Composable
fun FaserfWidgetHeader(
    title: String,
    icon: ImageVector,
    accent: Color,
    modifier: Modifier = Modifier,
    badge: String? = null,
    badgeColor: Color = accent,
    isStale: Boolean = false,
    showChevron: Boolean = false,
    onRefresh: (() -> Unit)? = null,
    refreshContentDescription: String = "Refresh",
) {
    val cs = MaterialTheme.colorScheme
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val compact = maxWidth < 185.dp
        val showBadgeText = !compact && !badge.isNullOrBlank()
        val showBadgeDot = compact && (!badge.isNullOrBlank() || isStale)
        val dotColor = if (isStale) Color(0xFFF59E0B) else badgeColor

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(26.dp)
                    .clip(CircleShape)
                    .background(accent.copy(alpha = 0.18f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(15.dp),
                )
            }
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall.copy(
                    fontSize = if (compact) 13.sp else 14.sp,
                    fontWeight = FontWeight.SemiBold,
                ),
                color = cs.onSurface,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (isStale && !compact) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(Color(0xFFF59E0B)),
                )
            }
            if (showBadgeText) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(badgeColor.copy(alpha = 0.18f))
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = badge.orEmpty(),
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.4.sp,
                        ),
                        color = badgeColor,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            } else if (showBadgeDot) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(dotColor),
                )
            }
            if (onRefresh != null) {
                IconButton(
                    onClick = onRefresh,
                    modifier = Modifier.size(28.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = refreshContentDescription,
                        tint = cs.onSurfaceVariant,
                        modifier = Modifier.size(16.dp),
                    )
                }
            } else if (showChevron) {
                Icon(
                    imageVector = Icons.Rounded.ChevronRight,
                    contentDescription = null,
                    tint = cs.onSurfaceVariant.copy(alpha = 0.72f),
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}

/**
 * Slim 1-row empty/offline/quiet status card replacing giant empty dark rectangles.
 * Set [showIcon] = false when rendered below [FaserfWidgetHeader] to avoid duplicate icons.
 * Prefer `de.faserf.widgetui.FaserfWidgetStatusBody` for new screens.
 */
@Composable
fun FaserfSlimWidgetStatusRow(
    title: String,
    subtitle: String,
    icon: ImageVector,
    accent: Color,
    modifier: Modifier = Modifier,
    isStale: Boolean = false,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    showIcon: Boolean = true,
) {
    val cs = MaterialTheme.colorScheme
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 44.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (showIcon) Box(
            modifier = Modifier
                .size(34.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(accent.copy(alpha = 0.16f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(18.dp))
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = cs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (isStale) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(Color(0xFFF59E0B)),
                    )
                }
            }
            if (subtitle.isNotBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (!actionLabel.isNullOrBlank() && onAction != null) {
            Surface(
                onClick = onAction,
                shape = RoundedCornerShape(999.dp),
                color = accent.copy(alpha = 0.22f),
                border = BorderStroke(1.dp, accent.copy(alpha = 0.36f)),
            ) {
                Text(
                    text = actionLabel,
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = cs.onSurface,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                )
            }
        }
    }
}

/**
 * Aspect-ratio-safe media poster strip limiting card count by available width
 * so titles stay readable (2 lines over gradient scrim) instead of crushing to 6 chars.
 */
@Composable
fun FaserfMediaPosterStrip(
    items: List<FaserfPosterItem>,
    modifier: Modifier = Modifier,
    itemAspectRatio: Float = 16f / 10f,
    spacing: Dp = 8.dp,
    thumbnailContent: @Composable (FaserfPosterItem, Modifier) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val maxCards = when {
            maxWidth < 200.dp -> 1
            maxWidth < 320.dp -> 2
            else -> 3
        }
        val visible = items.take(maxCards)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(spacing),
        ) {
            visible.forEach { item ->
                val shape = RoundedCornerShape(12.dp)
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .aspectRatio(itemAspectRatio)
                        .clip(shape)
                        .background(cs.surfaceContainerHighest)
                        .border(1.dp, Color.White.copy(alpha = 0.12f), shape)
                        .clickable(onClick = item.onClick),
                ) {
                    thumbnailContent(item, Modifier.fillMaxSize())
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.verticalGradient(
                                    0f to Color.Transparent,
                                    0.42f to Color.Transparent,
                                    1f to Color.Black.copy(alpha = 0.84f),
                                ),
                            ),
                    )
                    Column(
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .fillMaxWidth()
                            .padding(horizontal = 7.dp, vertical = 6.dp),
                    ) {
                        Text(
                            text = item.title,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                lineHeight = 13.sp,
                            ),
                            color = Color.White,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (item.subtitle.isNotBlank()) {
                            Spacer(Modifier.size(1.dp))
                            Text(
                                text = item.subtitle,
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp),
                                color = Color.White.copy(alpha = 0.78f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
            if (visible.size < maxCards && maxCards > 1) {
                repeat(maxCards - visible.size) {
                    Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}
