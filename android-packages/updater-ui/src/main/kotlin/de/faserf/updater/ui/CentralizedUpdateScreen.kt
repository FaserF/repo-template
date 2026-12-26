// SPDX-License-Identifier: MIT
package de.faserf.updater.ui

import de.faserf.updater.ui.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import de.faserf.designsystem.dpad.faserfFocus
import de.faserf.designsystem.shell.FaserfVirtualTheme
import de.faserf.updater.CustomUpdateSource
import de.faserf.updater.InstalledAppSummary
import de.faserf.updater.ManagedUpdateItem
import de.faserf.updater.MorpheBuildRunStatus
import de.faserf.updater.UpdateCategoryMeta

/**
 * Unified Google Play Store / Android System Update UX screen.
 * Displays fleet-wide updates with device/category/status filters, search,
 * Morphe rebuild controls, custom GitHub/Forgejo/Store source management,
 * and a bottom greyed-out section for undetected/unconfigured targets.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CentralizedUpdateScreen(
    items: List<ManagedUpdateItem>,
    localDeviceId: String,
    isChecking: Boolean,
    morpheConfigured: Boolean,
    morpheLastRun: MorpheBuildRunStatus?,
    installedApps: List<InstalledAppSummary>,
    onBack: () -> Unit,
    onCheckAll: () -> Unit,
    onUpdateItem: (ManagedUpdateItem, Boolean?) -> Unit,
    onCancelItem: (ManagedUpdateItem) -> Unit,
    onSkipItem: (ManagedUpdateItem) -> Unit,
    onUpdateAll: (List<ManagedUpdateItem>) -> Unit,
    onTriggerMorpheRebuild: () -> Unit,
    onAddCustomSource: (CustomUpdateSource) -> Unit,
    onOpenUrl: (String) -> Unit,
    modifier: Modifier = Modifier,
    isTv: Boolean = false,
    showTopBar: Boolean = true,
    defaultHaBackup: Boolean = true,
    registeredCategories: List<UpdateCategoryMeta> = emptyList(),
    onClearSkipItem: ((ManagedUpdateItem) -> Unit)? = null,
    onRefreshItem: ((ManagedUpdateItem) -> Unit)? = null,
    onLoadReleaseNotes: (suspend (ManagedUpdateItem) -> String?)? = null,
    otaHeaderContent: (@Composable () -> Unit)? = null,
) {
    var filter by remember { mutableStateOf(UpdateFilterState(selectedDeviceId = UpdateFilterState.DEVICE_ALL)) }
    var showAddDialog by remember { mutableStateOf(false) }

    val partitioned = remember(items, localDeviceId, filter, registeredCategories) {
        UpdateFilterEngine.filterAndPartition(items, localDeviceId, filter, registeredCategories)
    }
    val showDeviceBadges = filter.selectedDeviceId == UpdateFilterState.DEVICE_ALL
    val focusAccent = MaterialTheme.colorScheme.primary
    val chipShape = RoundedCornerShape(10.dp)
    val horizontalPadding = if (isTv) 48.dp else 16.dp
    val itemSpacing = if (isTv) 14.dp else 10.dp

    fun Modifier.tvFocus(shape: RoundedCornerShape = chipShape): Modifier =
        if (isTv) this.faserfFocus(shape = shape, accent = focusAccent) else this

    FaserfVirtualTheme(accentColor = MaterialTheme.colorScheme.primary) {
    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            if (showTopBar) {
                TopAppBar(
                    title = { Text(stringResource(R.string.update_fleet_title)) },
                    navigationIcon = {
                        IconButton(
                            onClick = onBack,
                            modifier = Modifier.tvFocus(RoundedCornerShape(999.dp)),
                        ) {
                            Icon(
                                Icons.AutoMirrored.Rounded.ArrowBack,
                                contentDescription = stringResource(R.string.update_cd_back),
                            )
                        }
                    },
                    actions = {
                        IconButton(
                            onClick = { showAddDialog = true },
                            modifier = Modifier.tvFocus(RoundedCornerShape(999.dp)),
                        ) {
                            Icon(
                                Icons.Rounded.Add,
                                contentDescription = stringResource(R.string.update_cd_add_source),
                            )
                        }
                    },
                )
            }
        },
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(innerPadding),
            contentPadding = PaddingValues(horizontal = horizontalPadding, vertical = itemSpacing),
            verticalArrangement = Arrangement.spacedBy(itemSpacing),
        ) {
            if (otaHeaderContent != null) {
                item(key = "ota_header") { otaHeaderContent() }
            }
            item(key = "hero") {
                UpdateHeroCard(
                    availableCount = partitioned.availableCount,
                    deviceCount = maxOf(1, partitioned.devices.size),
                    isChecking = isChecking,
                    onCheckAll = onCheckAll,
                    onUpdateAll = { onUpdateAll(partitioned.active.filter { it.hasUpdate }) },
                    isTv = isTv,
                )
            }

            if (morpheConfigured) {
                item(key = "morphe_server") {
                    MorpheServerCard(
                        lastRun = morpheLastRun,
                        onRebuildAll = onTriggerMorpheRebuild,
                        onOpenRunUrl = onOpenUrl,
                        isTv = isTv,
                    )
                }
            }

            item(key = "search") {
                OutlinedTextField(
                    value = filter.searchQuery,
                    onValueChange = { filter = filter.copy(searchQuery = it) },
                    leadingIcon = {
                        Icon(
                            Icons.Rounded.Search,
                            contentDescription = stringResource(R.string.update_cd_search),
                        )
                    },
                    placeholder = { Text(stringResource(R.string.update_search_placeholder)) },
                    singleLine = true,
                    shape = RoundedCornerShape(999.dp),
                    modifier = Modifier.fillMaxWidth().tvFocus(RoundedCornerShape(999.dp)),
                )
            }

            item(key = "device_chips") {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    item {
                        FilterChip(
                            selected = filter.selectedDeviceId == UpdateFilterState.DEVICE_ALL,
                            onClick = { filter = filter.copy(selectedDeviceId = UpdateFilterState.DEVICE_ALL) },
                            label = { Text(stringResource(R.string.update_scope_all)) },
                            modifier = Modifier.tvFocus(),
                        )
                    }
                    item {
                        FilterChip(
                            selected = filter.selectedDeviceId == UpdateFilterState.DEVICE_THIS,
                            onClick = { filter = filter.copy(selectedDeviceId = UpdateFilterState.DEVICE_THIS) },
                            label = { Text(stringResource(R.string.update_scope_device)) },
                            modifier = Modifier.tvFocus(),
                        )
                    }
                    items(partitioned.devices.filter { it.first != localDeviceId }, key = { it.first }) { (id, label) ->
                        FilterChip(
                            selected = filter.selectedDeviceId == id,
                            onClick = { filter = filter.copy(selectedDeviceId = id) },
                            label = { Text(label) },
                            modifier = Modifier.tvFocus(),
                        )
                    }
                }
            }

            item(key = "cat_chips") {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(UpdateStatusFilter.entries, key = { it.name }) { st ->
                        FilterChip(
                            selected = filter.statusFilter == st && filter.selectedCategoryId == null && filter.selectedProviderId == null,
                            onClick = { filter = filter.copy(statusFilter = st, selectedCategoryId = null, selectedProviderId = null) },
                            label = { Text(st.label) },
                            modifier = Modifier.tvFocus(),
                        )
                    }
                    items(partitioned.categories, key = { "cat:${it.id}" }) { cat ->
                        FilterChip(
                            selected = filter.selectedCategoryId == cat.id,
                            onClick = {
                                filter = filter.copy(
                                    selectedCategoryId = if (filter.selectedCategoryId == cat.id) null else cat.id,
                                )
                            },
                            label = { Text(cat.label) },
                            modifier = Modifier.tvFocus(),
                        )
                    }
                    if (partitioned.hiddenHaUpToDateCount > 0 || filter.showAllHaUpToDate) {
                        item {
                            FilterChip(
                                selected = filter.showAllHaUpToDate,
                                onClick = { filter = filter.copy(showAllHaUpToDate = !filter.showAllHaUpToDate) },
                                label = {
                                    Text(stringResource(R.string.update_show_all_ha, partitioned.hiddenHaUpToDateCount))
                                },
                                modifier = Modifier.tvFocus(),
                            )
                        }
                    }
                }
            }

            if (partitioned.providers.size > 1) {
                item(key = "provider_chips") {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(partitioned.providers, key = { "prov:${it.first}" }) { (id, label) ->
                            FilterChip(
                                selected = filter.selectedProviderId == id,
                                onClick = {
                                    filter = filter.copy(selectedProviderId = if (filter.selectedProviderId == id) null else id)
                                },
                                label = { Text(label) },
                                modifier = Modifier.tvFocus(),
                            )
                        }
                    }
                }
            }

            if (partitioned.active.isEmpty()) {
                item(key = "empty") {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 20.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(stringResource(R.string.update_empty_matches), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            } else {
                items(partitioned.active, key = { "${it.deviceId}:${it.id}" }) { item ->
                    UpdateItemCard(
                        item = item,
                        showDeviceBadge = showDeviceBadges,
                        defaultBackup = defaultHaBackup,
                        onAction = { backup -> onUpdateItem(item, backup) },
                        onCancel = { onCancelItem(item) },
                        onSkip = if (item.supportsSkip) ({ onSkipItem(item) }) else null,
                        onClearSkip = if (onClearSkipItem != null && item.supportsSkip) ({ onClearSkipItem(item) }) else null,
                        onRefresh = if (onRefreshItem != null) ({ onRefreshItem(item) }) else null,
                        onLoadReleaseNotes = if (onLoadReleaseNotes != null) ({ onLoadReleaseNotes(item) }) else null,
                        onOpenManual = onOpenUrl,
                        isTv = isTv,
                    )
                }
            }

            if (partitioned.undetected.isNotEmpty()) {
                item(key = "undetected_header") {
                    Column(modifier = Modifier.padding(top = 12.dp, bottom = 2.dp)) {
                        Text(
                            text = stringResource(R.string.update_not_detected_header, partitioned.undetected.size),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.width(2.dp))
                    }
                }
                items(partitioned.undetected, key = { "u:${it.deviceId}:${it.id}" }) { item ->
                    UpdateItemCard(
                        item = item,
                        showDeviceBadge = showDeviceBadges,
                        defaultBackup = defaultHaBackup,
                        onAction = { backup -> onUpdateItem(item, backup) },
                        onCancel = { onCancelItem(item) },
                        onSkip = null,
                        onOpenManual = onOpenUrl,
                    )
                }
            }
        }
    }

    if (showAddDialog) {
        AddCustomSourceDialog(
            installedApps = installedApps,
            onAdd = onAddCustomSource,
            onDismiss = { showAddDialog = false },
        )
    }
    }
}
