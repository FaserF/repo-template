// SPDX-License-Identifier: MIT
package de.faserf.pluginhub

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import de.faserf.updater.ui.shared.UpdatePillBadge
import de.faserf.updater.ui.shared.UpdateSectionSurface
import de.faserf.updater.ui.shared.updateFocusRing

/**
 * Installed tab showing active, disabled, and soft-uninstalled plugins with health dot,
 * quick enable switch, community `"Plugin"` badge, direct Settings jump, and sync bar.
 */
@Composable
internal fun PluginHubInstalledTab(
    state: PluginHubUiState,
    callbacks: PluginHubCallbacks,
    isTv: Boolean,
    bottomContentPadding: Dp = 36.dp,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val categories = remember(state.installedPlugins) { PluginHubFilters.categoriesOf(state.installedPlugins) }
    val filtered = remember(state.installedPlugins, state.searchQuery, state.selectedCategory) {
        PluginHubFilters.filterPlugins(state.installedPlugins, state.searchQuery, state.selectedCategory)
    }
    val hPad = if (isTv) 40.dp else 16.dp

    Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            modifier = Modifier.fillMaxSize().widthIn(max = 960.dp),
            contentPadding = PaddingValues(start = hPad, end = hPad, top = 12.dp, bottom = bottomContentPadding),
            verticalArrangement = Arrangement.spacedBy(if (isTv) 14.dp else 10.dp),
        ) {
            item(key = "sync_bar") {
                UpdateSectionSurface(shape = RoundedCornerShape(18.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        if (state.isSyncing) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(Icons.Rounded.Sync, contentDescription = null, tint = scheme.primary)
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (state.isSyncing) "Syncing plugins…" else "Fleet Sync",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = state.lastSyncedLabel?.takeIf { it.isNotBlank() }
                                    ?: "${state.installedPlugins.count { it.enabled }} active · ${state.installedPlugins.size} total",
                                style = MaterialTheme.typography.bodySmall,
                                color = scheme.onSurfaceVariant,
                            )
                        }
                        OutlinedButton(
                            onClick = callbacks.onSyncNow,
                            enabled = !state.isSyncing,
                            modifier = Modifier.updateFocusRing(isTv, CircleShape),
                        ) { Text("Sync Now", maxLines = 1, softWrap = false) }
                    }
                }
            }

            if (!isTv) {
                item(key = "installed_filter") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = state.searchQuery,
                            onValueChange = callbacks.onSearchChanged,
                            placeholder = { Text("Search installed plugins…") },
                            leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        if (categories.size > 1) {
                            LazyRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                item(key = "cat_all") {
                                    FilterChip(
                                        selected = state.selectedCategory == PluginHubFilters.CATEGORY_ALL,
                                        onClick = { callbacks.onCategoryChanged(PluginHubFilters.CATEGORY_ALL) },
                                        label = { Text("All", maxLines = 1, softWrap = false) },
                                    )
                                }
                                items(categories, key = { "cat_$it" }) { cat ->
                                    FilterChip(
                                        selected = state.selectedCategory == cat,
                                        onClick = { callbacks.onCategoryChanged(cat) },
                                        label = { Text(PluginHubFilters.categoryLabel(cat), maxLines = 1, softWrap = false) },
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (filtered.isEmpty()) {
                item(key = "installed_empty") {
                    UpdateSectionSurface(shape = RoundedCornerShape(18.dp)) {
                        Text(
                            text = if (state.installedPlugins.isEmpty()) {
                                "No plugins registered yet."
                            } else {
                                "No installed plugins match your filter."
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = scheme.onSurfaceVariant,
                            modifier = Modifier.padding(20.dp),
                        )
                    }
                }
            } else {
                items(filtered, key = { "installed_${it.slug}" }) { plugin ->
                    InstalledPluginRowCard(
                        plugin = plugin,
                        isTv = isTv,
                        onToggle = { enabled -> callbacks.onTogglePlugin(plugin, enabled) },
                        onOpenSettings = { callbacks.onOpenPluginSettings(plugin) },
                        onUninstall = { callbacks.onUninstallPlugin(plugin) },
                        onReinstall = { callbacks.onReinstallPlugin(plugin) },
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun InstalledPluginRowCard(
    plugin: PluginHubPluginEntry,
    isTv: Boolean,
    onToggle: (Boolean) -> Unit,
    onOpenSettings: () -> Unit,
    onUninstall: () -> Unit,
    onReinstall: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val healthColor = when (plugin.healthStatus.lowercase()) {
        "healthy" -> Color(0xFF34A853)
        "degraded" -> Color(0xFFFBBC04)
        "unavailable", "error" -> scheme.error
        else -> scheme.outline
    }
    UpdateSectionSurface(shape = RoundedCornerShape(18.dp)) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    modifier = Modifier.size(10.dp).clip(CircleShape).background(healthColor),
                )
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = plugin.name,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (plugin.isCommunity) {
                            UpdatePillBadge("Plugin", scheme.tertiaryContainer, scheme.onTertiaryContainer)
                        }
                        if (plugin.coreProtected) {
                            UpdatePillBadge("Core", scheme.secondaryContainer, scheme.onSecondaryContainer)
                        }
                        if (!plugin.installed) {
                            UpdatePillBadge("Removed", scheme.surfaceContainerHighest, scheme.onSurfaceVariant)
                        }
                        if (plugin.hasUpdate && !plugin.latestVersion.isNullOrBlank()) {
                            UpdatePillBadge(
                                "v${plugin.latestVersion.removePrefix("v")}",
                                scheme.primaryContainer,
                                scheme.onPrimaryContainer,
                            )
                        }
                    }
                    Text(
                        text = buildString {
                            append("v${plugin.version.removePrefix("v")}")
                            if (plugin.description.isNotBlank()) append(" · ${plugin.description}")
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (plugin.installed) {
                    Switch(
                        checked = plugin.enabled,
                        onCheckedChange = onToggle,
                        enabled = !plugin.coreProtected,
                        modifier = Modifier.updateFocusRing(isTv, CircleShape),
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (!plugin.settingsSectionId.isNullOrBlank() && plugin.installed) {
                    OutlinedButton(
                        onClick = onOpenSettings,
                        modifier = Modifier.updateFocusRing(isTv, CircleShape),
                    ) {
                        Icon(Icons.Rounded.Settings, contentDescription = null, modifier = Modifier.size(16.dp))
                        Text("Settings", maxLines = 1, softWrap = false, modifier = Modifier.padding(start = 6.dp))
                    }
                }
                if (!plugin.coreProtected) {
                    if (plugin.installed && !plugin.builtin) {
                        TextButton(
                            onClick = onUninstall,
                            modifier = Modifier.padding(start = 6.dp).updateFocusRing(isTv, CircleShape),
                        ) { Text("Uninstall", maxLines = 1, softWrap = false) }
                    } else if (!plugin.installed) {
                        OutlinedButton(
                            onClick = onReinstall,
                            modifier = Modifier.updateFocusRing(isTv, CircleShape),
                        ) { Text("Reinstall", maxLines = 1, softWrap = false) }
                    }
                }
            }
        }
    }
}
