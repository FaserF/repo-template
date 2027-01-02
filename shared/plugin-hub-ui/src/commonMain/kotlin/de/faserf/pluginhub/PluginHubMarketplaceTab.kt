// SPDX-License-Identifier: MIT
package de.faserf.pluginhub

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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import de.faserf.updater.ui.shared.UpdatePillBadge
import de.faserf.updater.ui.shared.UpdateSectionSurface
import de.faserf.updater.ui.shared.updateFocusRing

/**
 * Marketplace tab rendering the official plugin catalog, category filters, search bar,
 * Install/Open actions, Custom GitHub/Forgejo repository dialog, and optional AI/Audio chips.
 */
@Composable
internal fun PluginHubMarketplaceTab(
    state: PluginHubUiState,
    callbacks: PluginHubCallbacks,
    isTv: Boolean,
    bottomContentPadding: Dp = 36.dp,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    var repoDialogOpen by remember { mutableStateOf(false) }
    var repoUrlInput by remember { mutableStateOf("") }
    val categories = remember(state.marketplacePlugins) { PluginHubFilters.categoriesOf(state.marketplacePlugins) }
    val filtered = remember(state.marketplacePlugins, state.searchQuery, state.selectedCategory) {
        PluginHubFilters.filterPlugins(state.marketplacePlugins, state.searchQuery, state.selectedCategory)
    }
    val hPad = if (isTv) 40.dp else 16.dp

    Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            modifier = Modifier.fillMaxSize().widthIn(max = 960.dp),
            contentPadding = PaddingValues(start = hPad, end = hPad, top = 12.dp, bottom = bottomContentPadding),
            verticalArrangement = Arrangement.spacedBy(if (isTv) 14.dp else 10.dp),
        ) {
            item(key = "marketplace_actions") {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    AssistChip(
                        onClick = { repoDialogOpen = true },
                        label = { Text("Add Custom Repo") },
                        leadingIcon = { Icon(Icons.Rounded.Add, contentDescription = null) },
                        modifier = Modifier.updateFocusRing(isTv, RoundedCornerShape(10.dp)),
                    )
                    callbacks.onOpenAudioExtensions?.let { openAudio ->
                        AssistChip(
                            onClick = openAudio,
                            label = { Text("Audio Extensions") },
                            leadingIcon = { Icon(Icons.Rounded.MusicNote, contentDescription = null) },
                            modifier = Modifier.updateFocusRing(isTv, RoundedCornerShape(10.dp)),
                        )
                    }
                    callbacks.onOpenAiStudio?.let { openStudio ->
                        AssistChip(
                            onClick = openStudio,
                            label = { Text("AI Plugin Studio") },
                            leadingIcon = { Icon(Icons.Rounded.AutoAwesome, contentDescription = null) },
                            modifier = Modifier.updateFocusRing(isTv, RoundedCornerShape(10.dp)),
                        )
                    }
                }
            }

            if (!isTv) {
                item(key = "marketplace_search") {
                    OutlinedTextField(
                        value = state.searchQuery,
                        onValueChange = callbacks.onSearchChanged,
                        placeholder = { Text("Search catalog plugins…") },
                        leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }

            if (categories.size > 1) {
                item(key = "marketplace_categories") {
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        item(key = "cat_all") {
                            FilterChip(
                                selected = state.selectedCategory == PluginHubFilters.CATEGORY_ALL,
                                onClick = { callbacks.onCategoryChanged(PluginHubFilters.CATEGORY_ALL) },
                                label = { Text("All", maxLines = 1, softWrap = false) },
                                modifier = Modifier.updateFocusRing(isTv, RoundedCornerShape(10.dp)),
                            )
                        }
                        items(categories, key = { "cat_$it" }) { cat ->
                            FilterChip(
                                selected = state.selectedCategory == cat,
                                onClick = { callbacks.onCategoryChanged(cat) },
                                label = { Text(PluginHubFilters.categoryLabel(cat), maxLines = 1, softWrap = false) },
                                modifier = Modifier.updateFocusRing(isTv, RoundedCornerShape(10.dp)),
                            )
                        }
                    }
                }
            }

            if (filtered.isEmpty()) {
                item(key = "marketplace_empty") {
                    UpdateSectionSurface(shape = RoundedCornerShape(18.dp)) {
                        Text(
                            text = if (state.marketplacePlugins.isEmpty()) {
                                "Catalog is empty. Add a custom GitHub or Forgejo repository to get started."
                            } else {
                                "No marketplace plugins match your filter."
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = scheme.onSurfaceVariant,
                            modifier = Modifier.padding(20.dp),
                        )
                    }
                }
            } else {
                items(filtered, key = { "market_${it.slug}" }) { plugin ->
                    MarketplacePluginCard(
                        plugin = plugin,
                        isTv = isTv,
                        onInstall = { callbacks.onInstallPlugin(plugin) },
                        onOpen = {
                            if (!plugin.settingsSectionId.isNullOrBlank()) {
                                callbacks.onOpenPluginSettings(plugin)
                            } else {
                                callbacks.onTabSelected(PluginHubTab.INSTALLED)
                            }
                        },
                    )
                }
            }
        }
    }

    if (repoDialogOpen) {
        AlertDialog(
            onDismissRequest = { repoDialogOpen = false },
            title = { Text("Add Custom Repository") },
            text = {
                OutlinedTextField(
                    value = repoUrlInput,
                    onValueChange = { repoUrlInput = it },
                    label = { Text("GitHub or Forgejo repository URL") },
                    placeholder = { Text("https://github.com/org/repo") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val trimmed = repoUrlInput.trim()
                        if (trimmed.isNotEmpty()) {
                            callbacks.onAddCustomRepo(trimmed)
                            repoUrlInput = ""
                            repoDialogOpen = false
                        }
                    },
                ) { Text("Add") }
            },
            dismissButton = {
                TextButton(onClick = { repoDialogOpen = false }) { Text("Cancel") }
            },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MarketplacePluginCard(
    plugin: PluginHubPluginEntry,
    isTv: Boolean,
    onInstall: () -> Unit,
    onOpen: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    UpdateSectionSurface(shape = RoundedCornerShape(18.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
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
                    UpdatePillBadge(
                        PluginHubFilters.categoryLabel(plugin.category),
                        scheme.surfaceContainerHighest,
                        scheme.onSurfaceVariant,
                    )
                    if (plugin.isCommunity) {
                        UpdatePillBadge("Plugin", scheme.tertiaryContainer, scheme.onTertiaryContainer)
                    }
                }
                if (plugin.description.isNotBlank()) {
                    Text(
                        text = plugin.description,
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    text = buildString {
                        append("v${plugin.version.removePrefix("v")}")
                        if (plugin.author.isNotBlank()) append(" · ${plugin.author}")
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = scheme.onSurfaceVariant,
                )
            }
            if (plugin.installed && !plugin.hasUpdate) {
                OutlinedButton(
                    onClick = onOpen,
                    modifier = Modifier.updateFocusRing(isTv, CircleShape),
                ) { Text("Open", maxLines = 1, softWrap = false) }
            } else {
                Button(
                    onClick = onInstall,
                    modifier = Modifier.updateFocusRing(isTv, CircleShape),
                ) { Text(if (plugin.hasUpdate) "Update" else "Install", maxLines = 1, softWrap = false) }
            }
        }
    }
}
