// SPDX-License-Identifier: MIT
package de.faserf.designsystem.channels

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * UI descriptor consumed by [SmartChannelRail] and [SmartChannelEditorialCard].
 * Keeps `compose-designsystem` decoupled from `notify-core` and app-specific feed models.
 */
data class SmartChannelDisplayItem(
    val id: String,
    val eyebrow: String,
    val title: String,
    val subtitle: String,
    val metricBadge: String = "",
    val accentColor: Color = Color(0xFF38BDF8),
    val actionLabel: String = "",
    val secondaryActionLabel: String = "",
)

/**
 * Calm fixed-width editorial telemetry rail for Android TV & Phone launchers.
 * Supports optional per-item thumbnails (no empty reserved box when absent) and
 * virtual plugin app logos inside the eyebrow row.
 */
@Composable
fun SmartChannelRail(
    items: List<SmartChannelDisplayItem>,
    enabled: Boolean = true,
    cardWidth: Dp = 286.dp,
    cardHeight: Dp = 132.dp,
    startPad: Dp = 44.dp,
    endPad: Dp = 36.dp,
    listState: LazyListState = rememberLazyListState(),
    itemModifier: (Int, SmartChannelDisplayItem) -> Modifier = { _, _ -> Modifier },
    thumbnailVisible: (SmartChannelDisplayItem) -> Boolean = { true },
    leadingThumbnail: (@Composable (SmartChannelDisplayItem, Dp) -> Unit)? = null,
    sourceBadge: (@Composable (SmartChannelDisplayItem, Dp) -> Unit)? = null,
    onItemClick: (SmartChannelDisplayItem) -> Unit,
    onSecondaryAction: ((SmartChannelDisplayItem) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    if (items.isEmpty()) return
    LazyRow(
        state = listState,
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(start = startPad, end = endPad, top = 6.dp, bottom = 8.dp),
    ) {
        itemsIndexed(
            items = items,
            key = { _, item -> item.id },
            contentType = { _, _ -> "smart_channel_editorial" },
        ) { index, item ->
            val showThumb = leadingThumbnail != null && thumbnailVisible(item)
            SmartChannelEditorialCard(
                item = item,
                enabled = enabled,
                cardWidth = cardWidth,
                cardHeight = cardHeight,
                modifier = itemModifier(index, item),
                thumbnail = if (showThumb) ({ size -> leadingThumbnail(item, size) }) else null,
                sourceBadge = sourceBadge?.let { slot -> { size -> slot(item, size) } },
                onClick = { onItemClick(item) },
                onSecondaryAction = onSecondaryAction?.let { cb -> { cb(item) } },
            )
        }
    }
}

/**
 * Editorial surface with overflow-safe typography: subtle glass base, thin left accent rule,
 * optional source app/plugin logo + uppercase eyebrow + live metric badge, crisp headline,
 * muted contextual subline, and clean footer actions.
 */
@Composable
fun SmartChannelEditorialCard(
    item: SmartChannelDisplayItem,
    enabled: Boolean = true,
    cardWidth: Dp = 286.dp,
    cardHeight: Dp = 132.dp,
    thumbnail: (@Composable (Dp) -> Unit)? = null,
    sourceBadge: (@Composable (Dp) -> Unit)? = null,
    onClick: () -> Unit,
    onSecondaryAction: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    var focused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(
        targetValue = if (focused) 1.03f else 1.0f,
        animationSpec = tween(140),
        label = "smartChannelScale",
    )
    val shape = RoundedCornerShape(14.dp)
    val bgColor = if (focused) Color(0xF0152136) else Color(0xDB0D1526)
    val borderStroke = if (focused) {
        BorderStroke(1.8.dp, Color.White.copy(alpha = 0.92f))
    } else {
        BorderStroke(1.dp, Color.White.copy(alpha = 0.10f))
    }
    val hasFooter = item.actionLabel.isNotBlank() || (item.secondaryActionLabel.isNotBlank() && onSecondaryAction != null)

    Row(
        modifier = modifier
            .width(cardWidth)
            .height(IntrinsicSize.Min)
            .heightIn(min = cardHeight)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(shape)
            .background(bgColor)
            .border(borderStroke, shape)
            .onFocusChanged { focused = it.isFocused || it.hasFocus }
            .clickable(enabled = enabled, onClick = onClick),
    ) {
        Box(
            modifier = Modifier
                .width(3.dp)
                .fillMaxHeight()
                .background(item.accentColor.copy(alpha = if (focused) 1f else 0.72f)),
        )
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (sourceBadge != null) {
                    Box(
                        modifier = Modifier
                            .size(18.dp)
                            .clip(RoundedCornerShape(5.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        sourceBadge(18.dp)
                    }
                }
                Text(
                    text = item.eyebrow.uppercase(),
                    color = item.accentColor,
                    fontSize = 9.5.sp,
                    lineHeight = 12.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.55.sp,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (item.metricBadge.isNotBlank()) {
                    Text(
                        text = item.metricBadge,
                        color = Color(0xFF06101E),
                        fontSize = 9.sp,
                        lineHeight = 11.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(item.accentColor)
                            .padding(horizontal = 6.dp, vertical = 1.5.dp),
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth().weight(1f, fill = true),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        text = item.title,
                        color = Color.White,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        lineHeight = 16.5.sp,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (item.subtitle.isNotBlank()) {
                        Text(
                            text = item.subtitle,
                            color = Color(0xFFB6C2D4),
                            fontSize = 10.5.sp,
                            lineHeight = 13.5.sp,
                            maxLines = if (hasFooter) 1 else 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (thumbnail != null) {
                    Box(
                        modifier = Modifier
                            .size(50.dp)
                            .clip(RoundedCornerShape(10.dp)),
                    ) {
                        thumbnail(50.dp)
                    }
                }
            }
            if (hasFooter) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 1.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (item.actionLabel.isNotBlank()) {
                        Text(
                            text = item.actionLabel,
                            color = if (focused) Color.White else Color(0xFFCBD5E1),
                            fontSize = 9.5.sp,
                            lineHeight = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (item.secondaryActionLabel.isNotBlank() && onSecondaryAction != null) {
                        Spacer(Modifier.weight(1f))
                        Text(
                            text = item.secondaryActionLabel,
                            color = item.accentColor.copy(alpha = 0.92f),
                            fontSize = 9.5.sp,
                            lineHeight = 12.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}
