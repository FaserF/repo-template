// SPDX-License-Identifier: MIT
package de.faserf.designsystem.shell

import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.focusGroup
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import de.faserf.designsystem.dpad.faserfFocus
import de.faserf.designsystem.glass.SkeletonSyncBadge
import de.faserf.designsystem.tokens.FaserfTvTokens

@Composable
internal fun DockedAboveBottomBar(isTv: Boolean, slot: @Composable () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .focusGroup()
            .padding(horizontal = if (isTv) 20.dp else 0.dp, vertical = if (isTv) 8.dp else 0.dp),
    ) {
        slot()
    }
}

@Composable
fun FaserfVirtualTopBar(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String = "",
    isSyncing: Boolean = false,
    isTv: Boolean = false,
    headerPill: (@Composable () -> Unit)? = null,
    headerBadgeSlot: (@Composable () -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
    overflowMenuContent: (@Composable ColumnScope.(dismiss: () -> Unit) -> Unit)? = null,
    statusChip: (@Composable () -> Unit)? = null,
    primaryAction: (@Composable () -> Unit)? = null,
    onOpenSubAppInfo: (() -> Unit)? = null,
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val config = LocalConfiguration.current
    val compactWidth = !isTv && config.screenWidthDp < 420
    val resolvedStatusChip = statusChip ?: headerBadgeSlot
    val hPad = if (isTv) FaserfTvTokens.ShelfStartDp.dp else 8.dp

    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = hPad, vertical = if (isTv) 12.dp else 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            IconButton(
                onClick = onBack,
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .let { if (isTv) it.faserfFocus(CircleShape) else it },
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = "Back",
                    tint = MaterialTheme.colorScheme.onSurface,
                )
            }
            Column(modifier = Modifier.weight(1f).padding(end = 6.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = title,
                        style = if (isTv) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (!compactWidth) {
                        headerBadgeSlot?.invoke()
                        if (statusChip != null) statusChip()
                        headerPill?.invoke()
                    }
                }
                if (subtitle.isNotBlank()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            SkeletonSyncBadge(syncing = isSyncing)
            primaryAction?.invoke()
            actions()
            if (onOpenSubAppInfo != null) {
                IconButton(
                    onClick = onOpenSubAppInfo,
                    modifier = Modifier.size(48.dp).clip(CircleShape).let { if (isTv) it.faserfFocus(CircleShape) else it },
                ) {
                    Icon(Icons.Rounded.Info, contentDescription = "Sub-App info", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (overflowMenuContent != null) {
                Box {
                    IconButton(
                        onClick = { menuExpanded = true },
                        modifier = Modifier.size(48.dp).clip(CircleShape).let { if (isTv) it.faserfFocus(CircleShape) else it },
                    ) {
                        Icon(Icons.Rounded.MoreVert, contentDescription = "More options", tint = MaterialTheme.colorScheme.onSurface)
                    }
                    DropdownMenu(
                        expanded = menuExpanded,
                        onDismissRequest = { menuExpanded = false },
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    ) { overflowMenuContent { menuExpanded = false } }
                }
            }
        }
        if (compactWidth && (resolvedStatusChip != null || headerPill != null)) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 56.dp, end = 12.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                headerBadgeSlot?.invoke()
                if (statusChip != null) statusChip()
                headerPill?.invoke()
            }
        }
    }
}
