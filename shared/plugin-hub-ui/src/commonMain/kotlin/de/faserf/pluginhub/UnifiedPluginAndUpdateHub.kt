// SPDX-License-Identifier: MIT
package de.faserf.pluginhub

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import de.faserf.updater.ui.shared.UpdatePillBadge
import de.faserf.updater.ui.shared.updateFocusRing

/**
 * Unified Plugin & Update Hub combining Updates (Self-OTA + Fleet/Plugins),
 * Installed plugins, and Marketplace catalog into a single pure-Compose Material3 composable.
 *
 * Set [showHeader] to `false` when embedding directly inside a Settings pane.
 */
@Composable
fun UnifiedPluginAndUpdateHub(
    state: PluginHubUiState,
    callbacks: PluginHubCallbacks,
    isTv: Boolean = false,
    showHeader: Boolean = true,
    bottomContentPadding: Dp = 36.dp,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val primaryFocus = remember { FocusRequester() }
    val pendingCount = state.pendingUpdateCount
    val hPad = if (isTv) 40.dp else 16.dp

    Column(modifier = modifier.fillMaxSize()) {
        if (showHeader) {
            Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 960.dp)
                        .padding(start = hPad, end = hPad, top = if (isTv) 24.dp else 14.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = "Plugins & Updates",
                        style = if (isTv) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(
                        onClick = callbacks.onSyncNow,
                        enabled = !state.isSyncing,
                        modifier = Modifier.updateFocusRing(isTv, CircleShape),
                    ) {
                        if (state.isSyncing) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(Icons.Rounded.Sync, contentDescription = "Sync plugins")
                        }
                    }
                    IconButton(
                        onClick = callbacks.onCheckUpdates,
                        enabled = !state.isCheckingUpdates,
                        modifier = Modifier.updateFocusRing(isTv, CircleShape),
                    ) {
                        if (state.isCheckingUpdates) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(Icons.Rounded.Refresh, contentDescription = "Check updates")
                        }
                    }
                    IconButton(
                        onClick = callbacks.onOpenSelfOtaSettings,
                        modifier = Modifier.updateFocusRing(isTv, CircleShape),
                    ) {
                        Icon(Icons.Rounded.Settings, contentDescription = "Update settings")
                    }
                }
            }
        }

        BoxWithConstraints(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
            val useScrollableTabs = !isTv && maxWidth < 380.dp
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 960.dp)
                    .padding(horizontal = hPad, vertical = 6.dp),
                shape = RoundedCornerShape(999.dp),
                color = scheme.surfaceContainerHigh.copy(alpha = 0.85f),
            ) {
                val tabScroll = rememberScrollState()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(if (useScrollableTabs) Modifier.horizontalScroll(tabScroll) else Modifier)
                        .padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    PluginHubTab.entries.forEach { tab ->
                        val selected = state.activeTab == tab
                        val badge = if (tab == PluginHubTab.UPDATES && pendingCount > 0) pendingCount else 0
                        Surface(
                            modifier = Modifier
                                .then(if (useScrollableTabs) Modifier else Modifier.weight(1f))
                                .clip(RoundedCornerShape(999.dp))
                                .updateFocusRing(isTv, RoundedCornerShape(999.dp))
                                .clickable { callbacks.onTabSelected(tab) },
                            shape = RoundedCornerShape(999.dp),
                            color = if (selected) scheme.primaryContainer else Color.Transparent,
                            contentColor = if (selected) scheme.onPrimaryContainer else scheme.onSurfaceVariant,
                        ) {
                            Row(
                                modifier = Modifier.padding(
                                    horizontal = if (isTv) 14.dp else if (useScrollableTabs) 14.dp else 8.dp,
                                    vertical = if (isTv) 12.dp else 9.dp,
                                ),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = tab.label,
                                    style = if (isTv) MaterialTheme.typography.titleSmall else MaterialTheme.typography.labelMedium,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                                if (badge > 0) {
                                    UpdatePillBadge(
                                        text = if (badge > 99) "99+" else "$badge",
                                        containerColor = if (selected) scheme.primary else scheme.error,
                                        contentColor = if (selected) scheme.onPrimary else scheme.onError,
                                        modifier = Modifier.padding(start = 4.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        AnimatedContent(
            targetState = state.activeTab,
            transitionSpec = {
                val forward = targetState.ordinal >= initialState.ordinal
                val enter = fadeIn(tween(180)) + slideInHorizontally(tween(220)) { if (forward) it / 12 else -it / 12 }
                val exit = fadeOut(tween(140)) + slideOutHorizontally(tween(180)) { if (forward) -it / 12 else it / 12 }
                enter togetherWith exit
            },
            label = "plugin_hub_tab",
            modifier = Modifier.weight(1f).fillMaxWidth(),
        ) { tab ->
            when (tab) {
                PluginHubTab.UPDATES -> PluginHubUpdatesTab(
                    state = state,
                    callbacks = callbacks,
                    isTv = isTv,
                    primaryFocusRequester = primaryFocus,
                    bottomContentPadding = bottomContentPadding,
                )
                PluginHubTab.INSTALLED -> PluginHubInstalledTab(
                    state = state,
                    callbacks = callbacks,
                    isTv = isTv,
                    bottomContentPadding = bottomContentPadding,
                )
                PluginHubTab.MARKETPLACE -> PluginHubMarketplaceTab(
                    state = state,
                    callbacks = callbacks,
                    isTv = isTv,
                    bottomContentPadding = bottomContentPadding,
                )
            }
        }
    }
}
