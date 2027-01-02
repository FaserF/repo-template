// SPDX-License-Identifier: MIT
package de.faserf.pluginhub

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import de.faserf.updater.UpdateCenterPhase
import de.faserf.updater.UpdateRowItem
import de.faserf.updater.ui.shared.CollapsibleUpdateSection
import de.faserf.updater.ui.shared.UpdateHeroCard
import de.faserf.updater.ui.shared.UpdateItemRowCard
import de.faserf.updater.ui.shared.UpdatePillBadge
import de.faserf.updater.ui.shared.UpdateSectionSurface
import de.faserf.updater.ui.shared.updateFocusRing
import kotlinx.coroutines.launch

/**
 * Updates tab rendering the pinned Launcher Self-OTA hero card, What's New notes,
 * pending plugin/app/OS/HA/Jellyfin/Morphe updates, and collapsible all-sources list.
 */
@Composable
internal fun PluginHubUpdatesTab(
    state: PluginHubUiState,
    callbacks: PluginHubCallbacks,
    isTv: Boolean,
    primaryFocusRequester: FocusRequester,
    bottomContentPadding: Dp = 36.dp,
    modifier: Modifier = Modifier,
) {
    val uc = state.updateCenterState
    val de = uc.isGerman
    val scheme = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    var changelogExpanded by remember(uc.phase) {
        mutableStateOf(
            uc.phase == UpdateCenterPhase.AVAILABLE ||
                uc.phase == UpdateCenterPhase.READY ||
                uc.phase == UpdateCenterPhase.COUNTDOWN_INSTALL,
        )
    }
    var allSourcesExpanded by remember { mutableStateOf(false) }
    val loadedNotes = remember { mutableStateMapOf<String, String>() }

    val pendingRows = uc.pendingItems
    val otherRows = uc.otherItems
    val filteredPending = remember(pendingRows, state.searchQuery, state.selectedCategory, isTv) {
        if (isTv) pendingRows else PluginHubFilters.filterUpdateRows(pendingRows, state.searchQuery, state.selectedCategory)
    }
    val filteredOthers = remember(otherRows, state.searchQuery, state.selectedCategory, isTv) {
        if (isTv) otherRows else PluginHubFilters.filterUpdateRows(otherRows, state.searchQuery, state.selectedCategory)
    }
    val categories = remember(uc.items) {
        uc.items.map { it.categoryId to it.categoryLabel }.distinctBy { it.first }
    }
    val extraPluginUpdates = remember(state.installedPlugins, pendingRows) {
        val existingIds = pendingRows.flatMap { listOf(it.id.lowercase(), it.id.lowercase().removePrefix("plugin:")) }.toSet()
        state.installedPlugins.filter {
            it.hasUpdate &&
                it.slug.lowercase() !in existingIds &&
                "plugin:${it.slug.lowercase()}" !in existingIds
        }
    }
    val hPad = if (isTv) 40.dp else 16.dp

    Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            modifier = Modifier.fillMaxSize().widthIn(max = 960.dp),
            contentPadding = PaddingValues(start = hPad, end = hPad, top = 12.dp, bottom = bottomContentPadding),
            verticalArrangement = Arrangement.spacedBy(if (isTv) 16.dp else 12.dp),
        ) {
            state.errorMessage?.takeIf { it.isNotBlank() }?.let { err ->
                item(key = "hub_error") {
                    UpdateSectionSurface(
                        containerColor = scheme.errorContainer.copy(alpha = 0.85f),
                        borderColor = scheme.error.copy(alpha = 0.5f),
                        shape = RoundedCornerShape(18.dp),
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Rounded.Warning, contentDescription = null, tint = scheme.error)
                            Text(err, style = MaterialTheme.typography.bodySmall, color = scheme.onErrorContainer)
                        }
                    }
                }
            }

            item(key = "self_ota_hero") {
                UpdateHeroCard(
                    state = uc,
                    isTv = isTv,
                    primaryFocusRequester = primaryFocusRequester,
                    onCheck = callbacks.onCheckUpdates,
                    onDownloadOrInstall = callbacks.onInstallSelfOta,
                    onInstallReady = callbacks.onInstallSelfOta,
                    onCancel = callbacks.onCancelSelfOta,
                    onRequestPermission = callbacks.onRequestSelfOtaPermission,
                    onSnooze = callbacks.onSnoozeSelfOta,
                    onSkip = callbacks.onSkipSelfOta,
                    onOpenSettings = callbacks.onOpenSelfOtaSettings,
                    onCopySha256 = callbacks.onCopySha256,
                )
            }

            if (uc.changelogEntries.isNotEmpty() || !uc.changelogMarkdown.isNullOrBlank()) {
                item(key = "whats_new") {
                    CollapsibleUpdateSection(
                        title = if (de) "Was ist neu" else "What's New",
                        badgeText = if (uc.changelogEntries.isNotEmpty()) "${uc.changelogEntries.size}" else null,
                        expanded = changelogExpanded,
                        onToggle = { changelogExpanded = !changelogExpanded },
                        isTv = isTv,
                    ) {
                        if (uc.changelogEntries.isNotEmpty()) {
                            uc.changelogEntries.forEach { entry ->
                                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Text(
                                            text = "v${entry.version.removePrefix("v")}",
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.Bold,
                                        )
                                        entry.date?.let {
                                            Text(it, style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant)
                                        }
                                    }
                                    entry.sections.forEach { section ->
                                        section.items.take(6).forEach { line ->
                                            Text("• ${line.text}", style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
                                        }
                                    }
                                    if (entry.sections.isEmpty() && entry.rawContent.isNotBlank()) {
                                        Text(
                                            formatCompactChangelogText(entry.rawContent).take(500),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = scheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                        } else {
                            Text(
                                text = formatCompactChangelogText(uc.changelogMarkdown.orEmpty()),
                                style = MaterialTheme.typography.bodyMedium,
                                color = scheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }

            if (!isTv && (uc.items.isNotEmpty())) {
                item(key = "updates_filter") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = state.searchQuery,
                            onValueChange = callbacks.onSearchChanged,
                            placeholder = { Text(if (de) "Updates filtern…" else "Filter updates…") },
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
                                        label = { Text(if (de) "Alle" else "All", maxLines = 1, softWrap = false) },
                                    )
                                }
                                items(categories, key = { "cat_${it.first}" }) { (id, label) ->
                                    FilterChip(
                                        selected = state.selectedCategory == id,
                                        onClick = { callbacks.onCategoryChanged(id) },
                                        label = { Text(label, maxLines = 1, softWrap = false) },
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (filteredPending.isNotEmpty() || extraPluginUpdates.isNotEmpty()) {
                item(key = "pending_header") {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            text = if (de) {
                                "Ausstehende Updates (${filteredPending.size + extraPluginUpdates.size})"
                            } else {
                                "Pending Updates (${filteredPending.size + extraPluginUpdates.size})"
                            },
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        if (filteredPending.size > 1) {
                            Button(
                                onClick = { callbacks.onUpdateAll(filteredPending) },
                                modifier = Modifier.updateFocusRing(isTv, CircleShape),
                            ) { Text(if (de) "Alle aktualisieren" else "Update All", maxLines = 1, softWrap = false) }
                        }
                    }
                }
                items(extraPluginUpdates, key = { "plugin_upd_${it.slug}" }) { plugin ->
                    PluginUpdateRowCard(
                        plugin = plugin,
                        isTv = isTv,
                        onUpdate = { callbacks.onInstallPlugin(plugin) },
                        onOpenSettings = if (!plugin.settingsSectionId.isNullOrBlank()) {
                            { callbacks.onOpenPluginSettings(plugin) }
                        } else {
                            null
                        },
                    )
                }
                items(filteredPending, key = { "pending_${it.id}" }) { row ->
                    UpdateRowWithNotes(
                        row = row,
                        isTv = isTv,
                        isGerman = de,
                        loadedNotes = loadedNotes[row.id],
                        callbacks = callbacks,
                        onLoadNotes = {
                            val loader = callbacks.onLoadReleaseNotes ?: return@UpdateRowWithNotes
                            scope.launch {
                                val text = runCatching { loader(row) }.getOrNull()
                                if (!text.isNullOrBlank()) loadedNotes[row.id] = text
                            }
                        },
                    )
                }
            }

            if (filteredOthers.isNotEmpty()) {
                item(key = "all_sources") {
                    CollapsibleUpdateSection(
                        title = if (de) "Alle Quellen & aktuell" else "All Sources & Up to Date",
                        subtitle = if (de) "${filteredOthers.size} überwachte Quellen" else "${filteredOthers.size} tracked sources",
                        badgeText = "${filteredOthers.size}",
                        expanded = allSourcesExpanded,
                        onToggle = { allSourcesExpanded = !allSourcesExpanded },
                        isTv = isTv,
                    ) {
                        filteredOthers.forEach { row ->
                            UpdateItemRowCard(
                                item = row,
                                isTv = isTv,
                                isGerman = de,
                                onAction = { callbacks.onUpdateItem(row) },
                                onClearSkip = { callbacks.onClearSkipItem(row) },
                                onOpenUrl = if (row.releaseUrl.isNotBlank()) {
                                    { callbacks.onOpenUrl(row.releaseUrl) }
                                } else {
                                    null
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun UpdateRowWithNotes(
    row: UpdateRowItem,
    isTv: Boolean,
    isGerman: Boolean,
    loadedNotes: String?,
    callbacks: PluginHubCallbacks,
    onLoadNotes: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        UpdateItemRowCard(
            item = row,
            isTv = isTv,
            isGerman = isGerman,
            onAction = { callbacks.onUpdateItem(row) },
            onCancel = { callbacks.onCancelItem(row) },
            onSkip = { callbacks.onSkipItem(row) },
            onClearSkip = { callbacks.onClearSkipItem(row) },
            onOpenUrl = if (row.releaseUrl.isNotBlank()) { { callbacks.onOpenUrl(row.releaseUrl) } } else null,
        )
        if (!isTv && (callbacks.onLoadReleaseNotes != null || row.changelogMarkdown.isNotBlank())) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = { callbacks.onRefreshItem(row) }) {
                    Icon(Icons.Rounded.Refresh, contentDescription = "Refresh")
                }
                if (loadedNotes == null && row.changelogMarkdown.isBlank()) {
                    TextButton(onClick = onLoadNotes) {
                        Text(if (isGerman) "Hinweise laden" else "Release notes")
                    }
                }
            }
        }
        val notes = loadedNotes ?: row.changelogMarkdown.takeIf { it.isNotBlank() }
        if (!notes.isNullOrBlank()) {
            Text(
                text = formatCompactChangelogText(notes).take(400),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
            )
        }
    }
}

@Composable
private fun PluginUpdateRowCard(
    plugin: PluginHubPluginEntry,
    isTv: Boolean,
    onUpdate: () -> Unit,
    onOpenSettings: (() -> Unit)?,
) {
    val scheme = MaterialTheme.colorScheme
    UpdateSectionSurface(shape = RoundedCornerShape(18.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(plugin.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                    if (plugin.isCommunity) {
                        UpdatePillBadge("Plugin", scheme.tertiaryContainer, scheme.onTertiaryContainer)
                    }
                }
                val ver = buildString {
                    append("v${plugin.version.removePrefix("v")}")
                    plugin.latestVersion?.takeIf { it.isNotBlank() }?.let { append(" → v${it.removePrefix("v")}") }
                }
                Text(ver, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
            }
            if (onOpenSettings != null) {
                OutlinedButton(
                    onClick = onOpenSettings,
                    modifier = Modifier.updateFocusRing(isTv, CircleShape),
                ) { Text("Settings", maxLines = 1, softWrap = false) }
            }
            Button(
                onClick = onUpdate,
                modifier = Modifier.updateFocusRing(isTv, CircleShape),
            ) { Text("Update", maxLines = 1, softWrap = false) }
        }
    }
}

private val MD_HEADING_RE = Regex("""^\s*#{1,6}\s+""")
private val MD_BULLET_RE = Regex("""^\s*[-*+]\s+""")
private val MD_LINK_RE = Regex("""\[([^\]]+)]\([^)\s]+\)""")
private val MD_NOISE_RE = Regex("""^\s*(?:```.*|[-*_]{3,}|</?(?:details|summary)(?:\s[^>]*)?>)\s*$""", RegexOption.IGNORE_CASE)
private val MD_MULTI_NL_RE = Regex("""\n{3,}""")

private fun formatCompactChangelogText(raw: String): String =
    raw.replace("\r\n", "\n")
        .lineSequence()
        .filterNot { MD_NOISE_RE.matches(it) }
        .map { line ->
            val cleaned = line
                .let { MD_HEADING_RE.replace(it, "") }
                .let { MD_BULLET_RE.replace(it, "• ") }
                .let { MD_LINK_RE.replace(it) { m -> m.groupValues[1] } }
                .replace("`", "")
                .replace("**", "")
                .replace("__", "")
            cleaned.trimEnd()
        }
        .joinToString("\n")
        .replace(MD_MULTI_NL_RE, "\n\n")
        .trim()
