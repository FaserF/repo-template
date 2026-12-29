// SPDX-License-Identifier: MIT
package de.faserf.widgetui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.common.widgets.WidgetActionSpec
import de.faserf.common.widgets.WidgetDensity
import de.faserf.common.widgets.WidgetFreshnessFormatter
import de.faserf.common.widgets.WidgetFreshnessState
import de.faserf.common.widgets.WidgetMetric
import de.faserf.common.widgets.WidgetPresentationPolicy
import de.faserf.common.widgets.WidgetSizeClass

data class WidgetLayoutInfo(
    val widthDp: Int,
    val heightDp: Int,
    val sizeClass: WidgetSizeClass,
    val density: WidgetDensity,
) {
    val isCompactWidth: Boolean get() = widthDp < 185
    val isSingleRow: Boolean get() = heightDp < 112
}

/** Responsive `BoxWithConstraints` scope feeding width/height breakpoints to widget content. */
@Composable
fun FaserfResponsiveWidgetScope(
    modifier: Modifier = Modifier,
    density: WidgetDensity = WidgetDensity.BALANCED,
    content: @Composable (WidgetLayoutInfo) -> Unit,
) {
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val wDp = maxWidth.value.toInt().coerceAtLeast(80)
        val hDp = maxHeight.value.toInt().coerceAtLeast(48)
        val info = WidgetLayoutInfo(
            widthDp = wDp,
            heightDp = hDp,
            sizeClass = WidgetPresentationPolicy.resolveSizeClass(wDp, hDp),
            density = density,
        )
        content(info)
    }
}

/**
 * Single-icon width-aware widget header: strips redundant station/city suffixes on narrow spans,
 * collapses text badges to dots below 185dp, and renders crisp freshness age pills (`14m`).
 */
@Composable
fun FaserfUnifiedWidgetHeader(
    title: String,
    icon: ImageVector,
    accent: Color,
    layout: WidgetLayoutInfo,
    modifier: Modifier = Modifier,
    badge: String? = null,
    badgeColor: Color = accent,
    freshness: WidgetFreshnessState = WidgetFreshnessState.LIVE,
    updatedAtEpochMs: Long = 0L,
    showFreshness: Boolean = true,
    isRefreshing: Boolean = false,
    showChevron: Boolean = false,
    onRefresh: (() -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val compact = layout.isCompactWidth
    val cleanTitle = WidgetPresentationPolicy.compactTitleForWidth(title, layout.widthDp)
    val ageLabel = if (showFreshness && updatedAtEpochMs > 0L && freshness != WidgetFreshnessState.LIVE) {
        WidgetFreshnessFormatter.formatRelativeAge(updatedAtEpochMs, german = false)
    } else ""
    val effectiveBadge = when {
        !compact && !badge.isNullOrBlank() -> badge
        !compact && ageLabel.isNotBlank() -> ageLabel
        else -> ""
    }
    val hasSemanticDot = showFreshness && (freshness == WidgetFreshnessState.CACHED_STALE || freshness == WidgetFreshnessState.CACHED_FRESH)
    val dotColor = when (freshness) {
        WidgetFreshnessState.CACHED_STALE -> Color(0xFFF59E0B)
        WidgetFreshnessState.CACHED_FRESH -> Color(0xFF38BDF8)
        else -> badgeColor
    }
    val iconContainerBg = cs.primaryContainer.copy(alpha = 0.72f)
    val iconTint = cs.onPrimaryContainer

    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(if (compact) 5.dp else 8.dp),
    ) {
        Box(
            modifier = Modifier
                .size(if (compact) 20.dp else 26.dp)
                .clip(CircleShape)
                .background(iconContainerBg),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(if (compact) 12.dp else 15.dp),
            )
        }
        Text(
            text = cleanTitle,
            style = MaterialTheme.typography.titleSmall.copy(
                fontSize = if (compact) 12.sp else 13.5.sp,
                fontWeight = FontWeight.SemiBold,
            ),
            color = cs.onSurface,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (effectiveBadge.isNotBlank()) {
            val isStaleBadge = freshness == WidgetFreshnessState.CACHED_STALE && badge.isNullOrBlank()
            val pillBg = if (isStaleBadge) Color(0xFFF59E0B).copy(alpha = 0.18f) else cs.secondaryContainer.copy(alpha = 0.78f)
            val pillFg = if (isStaleBadge) Color(0xFFF59E0B) else cs.onSecondaryContainer
            Text(
                text = effectiveBadge,
                color = pillFg,
                fontSize = 9.5.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.3.sp,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(pillBg)
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            )
        } else if (hasSemanticDot) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(dotColor),
            )
        }
        when {
            isRefreshing -> CircularProgressIndicator(
                modifier = Modifier.size(14.dp),
                strokeWidth = 2.dp,
                color = cs.primary,
            )
            onRefresh != null -> IconButton(
                onClick = onRefresh,
                modifier = Modifier.size(if (compact) 22.dp else 28.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Refresh,
                    contentDescription = "Refresh",
                    tint = cs.onSurfaceVariant,
                    modifier = Modifier.size(if (compact) 13.dp else 15.dp),
                )
            }
            showChevron -> Icon(
                imageVector = Icons.Rounded.ChevronRight,
                contentDescription = null,
                tint = cs.onSurfaceVariant.copy(alpha = 0.7f),
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

/**
 * Clean ZERO-duplicate-icon status body for offline / empty / setup states below [FaserfUnifiedWidgetHeader].
 */
@Composable
fun FaserfWidgetStatusBody(
    title: String,
    subtitle: String,
    accent: Color,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    compact: Boolean = false,
) {
    val cs = MaterialTheme.colorScheme
    Row(
        modifier = modifier.fillMaxWidth().heightIn(min = if (compact) 30.dp else 36.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = if (subtitle.isNotBlank() && !compact) "$title · $subtitle" else title,
            color = cs.onSurfaceVariant,
            fontSize = if (compact) 11.5.sp else 12.sp,
            fontWeight = FontWeight.Medium,
            maxLines = if (compact) 1 else 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (!actionLabel.isNullOrBlank() && onAction != null) {
            Text(
                text = actionLabel,
                color = cs.onSecondaryContainer,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(cs.secondaryContainer.copy(alpha = 0.85f))
                    .clickable(onClick = onAction)
                    .padding(horizontal = 10.dp, vertical = 5.dp),
            )
        }
    }
}

/** Sleek single-line ambient summary bar for quiet `LIVE_UPDATES` or clear `CALENDAR`. */
@Composable
fun FaserfQuietAmbientStrip(
    icon: ImageVector,
    label: String,
    detail: String,
    accent: Color,
    modifier: Modifier = Modifier,
    trailingPill: String = "",
) {
    val cs = MaterialTheme.colorScheme
    Row(
        modifier = modifier.fillMaxWidth().heightIn(min = 34.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            modifier = Modifier.size(26.dp).clip(CircleShape).background(cs.primaryContainer.copy(alpha = 0.72f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, null, tint = cs.onPrimaryContainer, modifier = Modifier.size(14.dp))
        }
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(label, color = cs.onSurface, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
            if (detail.isNotBlank()) {
                Text("· $detail", color = cs.onSurfaceVariant, fontSize = 11.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (trailingPill.isNotBlank()) {
            Text(
                text = trailingPill,
                color = cs.onSurfaceVariant,
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(cs.surfaceContainerHighest.copy(alpha = 0.65f))
                    .padding(horizontal = 8.dp, vertical = 3.dp),
            )
        }
    }
}

@Composable
fun FaserfWidgetMetricRow(
    metrics: List<WidgetMetric>,
    accent: Color,
    maxItems: Int = 3,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val visible = metrics.take(maxItems.coerceAtLeast(1))
    if (visible.isEmpty()) return
    Row(modifier = modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        visible.forEach { m ->
            val fg = if (m.isAlert) Color(0xFFF59E0B) else accent
            Text(
                text = m.displayText(),
                color = if (m.isAlert) fg else cs.onSurface,
                fontSize = 10.5.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(fg.copy(alpha = 0.14f))
                    .padding(horizontal = 8.dp, vertical = 3.dp),
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FaserfWidgetActionBar(
    actions: List<WidgetActionSpec>,
    accent: Color,
    onAction: (WidgetActionSpec) -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
) {
    val cs = MaterialTheme.colorScheme
    if (actions.isEmpty()) return
    FlowRow(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        actions.take(if (compact) 2 else 3).forEach { act ->
            val bg = if (act.isPrimary) cs.primaryContainer.copy(alpha = 0.88f) else cs.surfaceContainerHighest.copy(alpha = 0.68f)
            val fg = if (act.isPrimary) cs.onPrimaryContainer else cs.onSurface
            Text(
                text = act.label,
                color = fg,
                fontSize = if (compact) 10.sp else 10.5.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(bg)
                    .clickable { onAction(act) }
                    .padding(horizontal = if (compact) 8.dp else 10.dp, vertical = if (compact) 4.dp else 5.dp),
            )
        }
    }
}
