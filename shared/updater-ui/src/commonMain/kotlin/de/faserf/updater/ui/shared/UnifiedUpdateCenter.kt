// SPDX-License-Identifier: MIT
package de.faserf.updater.ui.shared

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import de.faserf.updater.ChangelogEntry
import de.faserf.updater.UpdateAutoPolicy
import de.faserf.updater.UpdateCenterPhase
import de.faserf.updater.UpdateCenterState
import de.faserf.updater.UpdateChannel
import de.faserf.updater.UpdateNotifyMode
import de.faserf.updater.UpdateRowItem
import kotlinx.coroutines.delay

/**
 * Single-column Google TV / Apple TV style Update Center shared across
 * Android TV, Android Phone, and Compose Desktop (mirrored by Web).
 *
 * Hierarchy:
 * 1. Hero Card (status, version transition, channel badge, primary CTA, Settings trigger)
 * 2. Actionable Pending Updates (+ Update All)
 * 3. Collapsible "What's New" changelog
 * 4. Collapsible "All Sources & Up to Date" (search/filter chips shown only on non-TV!)
 * 5. Responsive Settings sheet (Side sheet on TV/Desktop, Bottom sheet on Phone)
 */
@Composable
fun UnifiedUpdateCenter(
    state: UpdateCenterState,
    isTv: Boolean,
    onBack: (() -> Unit)?,
    onCheckAll: () -> Unit,
    onDownloadOrInstall: () -> Unit,
    onInstallReady: () -> Unit,
    onCancel: () -> Unit,
    onUpdateItem: (UpdateRowItem) -> Unit,
    onUpdateAllItems: (List<UpdateRowItem>) -> Unit,
    onSelectChannel: (UpdateChannel) -> Unit,
    onSelectCadenceHours: (Int) -> Unit,
    onSelectAutoPolicy: (UpdateAutoPolicy) -> Unit,
    onSelectNotifyMode: (UpdateNotifyMode) -> Unit,
    onToggleDeferPlayback: (Boolean) -> Unit,
    onToggleSilentInstall: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    focusChangelog: Boolean = false,
    onCancelItem: ((UpdateRowItem) -> Unit)? = null,
    onSkipItem: ((UpdateRowItem) -> Unit)? = null,
    onClearSkipItem: ((UpdateRowItem) -> Unit)? = null,
    onOpenItemUrl: ((UpdateRowItem) -> Unit)? = null,
    onRequestPermission: (() -> Unit)? = null,
    onRequestNotificationPermission: (() -> Unit)? = null,
    onSnooze: (() -> Unit)? = null,
    onSkipAvailable: (() -> Unit)? = null,
    onToggleMeteredGuard: ((Boolean) -> Unit)? = null,
    onRequestLocalNetworkPermission: (() -> Unit)? = null,
    onResetIgnoredVersion: (() -> Unit)? = null,
    onAddCustomSource: (() -> Unit)? = null,
    onSaveCustomEndpoints: ((repo: String, feedUrl: String) -> Unit)? = null,
    onCopySha256: ((String) -> Unit)? = null,
    onOpenReleasesPage: (() -> Unit)? = null,
    showTopBar: Boolean = true,
    bottomContentPadding: Dp = 40.dp,
) {
    val de = state.isGerman
    val scheme = MaterialTheme.colorScheme
    val primaryFocus = remember { FocusRequester() }
    val changelogFocus = remember { FocusRequester() }
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    var settingsOpen by remember { mutableStateOf(false) }
    var changelogExpanded by remember(state.phase, focusChangelog) {
        mutableStateOf(
            focusChangelog || state.phase == UpdateCenterPhase.AVAILABLE || state.phase == UpdateCenterPhase.READY,
        )
    }
    var allSourcesExpanded by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var selectedCategory by remember { mutableStateOf("all") }

    val pending = state.pendingItems
    val others = state.otherItems
    val categories = remember(others) {
        others.map { it.categoryId to it.categoryLabel }.distinctBy { it.first }
    }
    val filteredOthers = remember(others, searchQuery, selectedCategory, isTv) {
        others.filter { item ->
            val catOk = isTv || selectedCategory == "all" || item.categoryId == selectedCategory
            val q = if (isTv) "" else searchQuery.trim().lowercase()
            val qOk = q.isEmpty() || item.title.lowercase().contains(q) || item.subtitle.lowercase().contains(q) || item.categoryLabel.lowercase().contains(q)
            catOk && qOk
        }
    }

    LaunchedEffect(isTv, settingsOpen) {
        if (isTv && !settingsOpen && !focusChangelog) {
            delay(80L)
            runCatching { primaryFocus.requestFocus() }
        }
    }
    LaunchedEffect(focusChangelog, state.changelogEntries.size, state.changelogMarkdown) {
        if (focusChangelog && (state.changelogEntries.isNotEmpty() || !state.changelogMarkdown.isNullOrBlank())) {
            changelogExpanded = true
            delay(100L)
            val idx = listState.layoutInfo.totalItemsCount - (if (others.isNotEmpty()) 2 else 1)
            if (idx >= 0) runCatching { listState.animateScrollToItem(idx) }
            if (isTv) runCatching { changelogFocus.requestFocus() }
        }
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .onPreviewKeyEvent { ev ->
                if (!settingsOpen && onBack != null && ev.type == KeyEventType.KeyUp &&
                    (ev.key == Key.Back || ev.key == Key.Escape)
                ) {
                    onBack()
                    true
                } else {
                    false
                }
            },
    ) {
        val useSideSheet = isTv || maxWidth >= 700.dp
        val hPad = if (isTv) 48.dp else 16.dp

        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize().widthIn(max = 960.dp),
                contentPadding = PaddingValues(start = hPad, end = hPad, top = if (isTv) 28.dp else 16.dp, bottom = bottomContentPadding),
                verticalArrangement = Arrangement.spacedBy(if (isTv) 18.dp else 14.dp),
            ) {
                if (showTopBar) {
                    item(key = "top_bar") {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            if (onBack != null) {
                                IconButton(
                                    onClick = onBack,
                                    modifier = Modifier.updateFocusRing(isTv, CircleShape),
                                ) {
                                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = if (de) "Zurück" else "Back")
                                }
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = state.appTitle,
                                    style = if (isTv) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.headlineSmall,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            IconButton(
                                onClick = onCheckAll,
                                modifier = Modifier.updateFocusRing(isTv, CircleShape),
                            ) {
                                Icon(Icons.Rounded.Refresh, contentDescription = if (de) "Alle prüfen" else "Check all")
                            }
                            IconButton(
                                onClick = { settingsOpen = true },
                                modifier = Modifier.updateFocusRing(isTv, CircleShape),
                            ) {
                                Icon(Icons.Rounded.Settings, contentDescription = if (de) "Einstellungen" else "Settings")
                            }
                        }
                    }
                }

                if (!state.warningMessage.isNullOrBlank()) {
                    item(key = "warning") {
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
                                Text(state.warningMessage.orEmpty(), style = MaterialTheme.typography.bodySmall, color = scheme.onErrorContainer)
                            }
                        }
                    }
                }

                item(key = "hero") {
                    UpdateHeroCard(
                        state = state,
                        isTv = isTv,
                        primaryFocusRequester = primaryFocus,
                        onCheck = onCheckAll,
                        onDownloadOrInstall = onDownloadOrInstall,
                        onInstallReady = onInstallReady,
                        onCancel = onCancel,
                        onRequestPermission = onRequestPermission,
                        onSnooze = onSnooze,
                        onSkip = onSkipAvailable,
                        onOpenSettings = { settingsOpen = true },
                        onCopySha256 = onCopySha256,
                    )
                }

                if (pending.isNotEmpty()) {
                    item(key = "pending_header") {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Text(
                                text = if (de) "Ausstehende Updates (${pending.size})" else "Pending Updates (${pending.size})",
                                style = if (isTv) MaterialTheme.typography.titleLarge else MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            if (pending.size > 1) {
                                Button(
                                    onClick = { onUpdateAllItems(pending) },
                                    modifier = Modifier.updateFocusRing(isTv, CircleShape),
                                ) {
                                    Text(if (de) "Alle aktualisieren" else "Update All", maxLines = 1, softWrap = false)
                                }
                            }
                        }
                    }
                    items(pending, key = { "pending_${it.id}" }) { item ->
                        UpdateItemRowCard(
                            item = item,
                            isTv = isTv,
                            isGerman = de,
                            onAction = { onUpdateItem(item) },
                            onCancel = onCancelItem?.let { cb -> { cb(item) } },
                            onSkip = onSkipItem?.let { cb -> { cb(item) } },
                            onOpenUrl = onOpenItemUrl?.let { cb -> { cb(item) } },
                        )
                    }
                }

                if (state.changelogEntries.isNotEmpty() || !state.changelogMarkdown.isNullOrBlank()) {
                    item(key = "changelog") {
                        CollapsibleUpdateSection(
                            title = if (de) "Was ist neu" else "What's New",
                            badgeText = if (state.changelogEntries.isNotEmpty()) "${state.changelogEntries.size}" else null,
                            expanded = changelogExpanded,
                            onToggle = { changelogExpanded = !changelogExpanded },
                            isTv = isTv,
                            modifier = Modifier.focusRequester(changelogFocus),
                        ) {
                            if (state.changelogEntries.isNotEmpty()) {
                                state.changelogEntries.forEach { entry ->
                                    ChangelogEntryBlock(entry)
                                }
                            } else {
                                Text(
                                    text = state.changelogMarkdown.orEmpty(),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = scheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }

                if (others.isNotEmpty()) {
                    item(key = "all_sources") {
                        CollapsibleUpdateSection(
                            title = if (de) "Alle Quellen & aktuell" else "All Sources & Up to Date",
                            subtitle = if (de) "${others.size} überwachte Quellen" else "${others.size} tracked sources",
                            badgeText = "${others.size}",
                            expanded = allSourcesExpanded,
                            onToggle = { allSourcesExpanded = !allSourcesExpanded },
                            isTv = isTv,
                        ) {
                            if (!isTv) {
                                OutlinedTextField(
                                    value = searchQuery,
                                    onValueChange = { searchQuery = it },
                                    placeholder = { Text(if (de) "Quellen filtern…" else "Filter sources…") },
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
                                                selected = selectedCategory == "all",
                                                onClick = { selectedCategory = "all" },
                                                label = { Text(if (de) "Alle" else "All", maxLines = 1, softWrap = false) },
                                            )
                                        }
                                        items(categories, key = { "cat_${it.first}" }) { (id, label) ->
                                            FilterChip(
                                                selected = selectedCategory == id,
                                                onClick = { selectedCategory = id },
                                                label = { Text(label, maxLines = 1, softWrap = false) },
                                            )
                                        }
                                    }
                                }
                            }
                            filteredOthers.forEach { item ->
                                UpdateItemRowCard(
                                    item = item,
                                    isTv = isTv,
                                    isGerman = de,
                                    onAction = { onUpdateItem(item) },
                                    onClearSkip = onClearSkipItem?.let { cb -> { cb(item) } },
                                    onOpenUrl = onOpenItemUrl?.let { cb -> { cb(item) } },
                                )
                            }
                        }
                    }
                }

                if (onOpenReleasesPage != null) {
                    item(key = "releases_link") {
                        Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                            TextButton(
                                onClick = onOpenReleasesPage,
                                modifier = Modifier.updateFocusRing(isTv, CircleShape),
                            ) { Text(if (de) "Releases auf GitHub ansehen" else "View releases on GitHub") }
                        }
                    }
                }
            }
        }

        if (settingsOpen) {
            UpdateSettingsSheet(
                settings = state.settings,
                useSideSheet = useSideSheet,
                isTv = isTv,
                onDismiss = { settingsOpen = false },
                onSelectChannel = onSelectChannel,
                onSelectCadenceHours = onSelectCadenceHours,
                onSelectAutoPolicy = onSelectAutoPolicy,
                onSelectNotifyMode = onSelectNotifyMode,
                onRequestNotificationPermission = onRequestNotificationPermission,
                onToggleDeferPlayback = onToggleDeferPlayback,
                onToggleSilentInstall = onToggleSilentInstall,
                onToggleMeteredGuard = onToggleMeteredGuard,
                onRequestLocalNetworkPermission = onRequestLocalNetworkPermission,
                onResetIgnoredVersion = onResetIgnoredVersion,
                onAddCustomSource = onAddCustomSource,
                onSaveCustomEndpoints = onSaveCustomEndpoints,
            )
        }
    }
}

@Composable
private fun ChangelogEntryBlock(entry: ChangelogEntry) {
    val scheme = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("v${entry.version.removePrefix("v")}", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            entry.date?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant) }
        }
        entry.sections.forEach { sec ->
            sec.title?.takeIf { it.isNotBlank() }?.let {
                Text(it, style = MaterialTheme.typography.labelMedium, color = scheme.primary, fontWeight = FontWeight.SemiBold)
            }
            sec.items.take(8).forEach { line ->
                Text("• ${line.text}", style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
            }
        }
        if (entry.sections.isEmpty() && entry.rawContent.isNotBlank()) {
            Text(entry.rawContent.take(600), style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
        }
    }
}
