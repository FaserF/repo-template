// SPDX-License-Identifier: MIT
package de.faserf.virtualapps

import de.faserf.virtualapps.R
import androidx.compose.ui.res.stringResource
import android.app.UiModeManager
import android.content.Context
import android.content.res.Configuration
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/**
 * Universal adaptive hub grid for FaserF virtual apps.
 * - Phone: M3 Expressive searchable grid + ModalBottomSheet actions
 * - Android TV: 10-ft D-Pad grid with filter chips & long-press dialog (zero live blur)
 */
@Composable
fun VirtualAppsHubGrid(
    apps: List<VirtualAppManifest> = VirtualAppRegistry.allApps,
    availableCapabilities: Set<String> = emptySet(),
    isOnline: Boolean = true,
    isAliasEnabled: (VirtualAppManifest) -> Boolean = { false },
    onOpenApp: (VirtualAppManifest) -> Unit,
    onPinShortcut: (VirtualAppManifest) -> Unit,
    onToggleAlias: (VirtualAppManifest, Boolean) -> Unit,
    modifier: Modifier = Modifier,
    isTv: Boolean = detectTvFormFactor(LocalContext.current),
    title: String = "Apps",
    isSyncing: Boolean = false,
) {
    var selectedCategory by remember { mutableStateOf<VirtualAppCategory?>(null) }
    var searchQuery by remember { mutableStateOf("") }
    var actionTarget by remember { mutableStateOf<VirtualAppManifest?>(null) }

    val filteredApps = remember(apps, selectedCategory, searchQuery, isTv) {
        val q = searchQuery.trim().lowercase()
        apps.filter { app ->
            app.supportsFormFactor(isTv) &&
                (selectedCategory == null || app.category == selectedCategory) &&
                (q.isEmpty() || app.title.lowercase().contains(q) || app.subtitle.lowercase().contains(q) || app.id.contains(q))
        }
    }

    Box(modifier = modifier) {
        if (isTv) {
            VirtualAppsTvGrid(
                title = title,
                apps = filteredApps,
                selectedCategory = selectedCategory,
                availableCapabilities = availableCapabilities,
                isOnline = isOnline,
                actionTarget = actionTarget,
                isAliasEnabled = isAliasEnabled,
                onSelectCategory = { selectedCategory = it },
                onOpenApp = onOpenApp,
                onRequestActions = { actionTarget = it },
                onDismissActions = { actionTarget = null },
                onPinShortcut = onPinShortcut,
                onToggleAlias = onToggleAlias,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            PhoneVirtualAppsGrid(
                title = title,
                apps = filteredApps,
                searchQuery = searchQuery,
                selectedCategory = selectedCategory,
                availableCapabilities = availableCapabilities,
                isOnline = isOnline,
                actionTarget = actionTarget,
                isAliasEnabled = isAliasEnabled,
                onQueryChange = { searchQuery = it },
                onSelectCategory = { selectedCategory = it },
                onOpenApp = onOpenApp,
                onRequestActions = { actionTarget = it },
                onDismissActions = { actionTarget = null },
                onPinShortcut = onPinShortcut,
                onToggleAlias = onToggleAlias,
                modifier = Modifier.fillMaxSize(),
            )
        }
        de.faserf.designsystem.glass.SkeletonSyncBadge(
            syncing = isSyncing,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .statusBarsPadding()
                .padding(top = 16.dp, end = if (isTv) 44.dp else 16.dp),
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
private fun PhoneVirtualAppsGrid(
    title: String,
    apps: List<VirtualAppManifest>,
    searchQuery: String,
    selectedCategory: VirtualAppCategory?,
    availableCapabilities: Set<String>,
    isOnline: Boolean,
    actionTarget: VirtualAppManifest?,
    isAliasEnabled: (VirtualAppManifest) -> Boolean,
    onQueryChange: (String) -> Unit,
    onSelectCategory: (VirtualAppCategory?) -> Unit,
    onOpenApp: (VirtualAppManifest) -> Unit,
    onRequestActions: (VirtualAppManifest) -> Unit,
    onDismissActions: () -> Unit,
    onPinShortcut: (VirtualAppManifest) -> Unit,
    onToggleAlias: (VirtualAppManifest, Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surfaceContainerLowest)
            .statusBarsPadding()
            .displayCutoutPadding()
            .navigationBarsPadding(),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
        )
        OutlinedTextField(
            value = searchQuery,
            onValueChange = onQueryChange,
            singleLine = true,
            placeholder = { Text(stringResource(R.string.vapp_search_apps)) },
            leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
            trailingIcon = {
                if (searchQuery.isNotEmpty()) {
                    IconButton(onClick = { onQueryChange("") }) {
                        Icon(Icons.Rounded.Close, contentDescription = "Clear search")
                    }
                }
            },
            shape = RoundedCornerShape(28.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            ),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        )
        Spacer(Modifier.height(10.dp))
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FilterChip(selected = selectedCategory == null, onClick = { onSelectCategory(null) }, label = { Text(stringResource(R.string.vapp_filter_all)) })
            VirtualAppCategory.entries.forEach { cat ->
                FilterChip(selected = selectedCategory == cat, onClick = { onSelectCategory(cat) }, label = { Text(cat.displayName) })
            }
        }
        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = 156.dp),
            contentPadding = PaddingValues(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.weight(1f),
        ) {
            items(apps, key = { it.id }) { app ->
                val availability = VirtualAppRegistry.resolveAvailability(app, availableCapabilities, isOnline)
                PhoneVirtualAppCard(app = app, availability = availability, onOpen = { onOpenApp(app) }, onMore = { onRequestActions(app) })
            }
        }
    }

    if (actionTarget != null) {
        val aliasOn = isAliasEnabled(actionTarget)
        ModalBottomSheet(onDismissRequest = onDismissActions) {
            Column(modifier = Modifier.fillMaxWidth().padding(bottom = 24.dp)) {
                Text(
                    text = actionTarget.title,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                )
                ListItem(
                    headlineContent = { Text(stringResource(R.string.vapp_action_open)) },
                    supportingContent = { Text(actionTarget.subtitle) },
                    leadingContent = { Icon(Icons.Rounded.OpenInNew, contentDescription = null) },
                    modifier = Modifier.combinedClickable(onClick = { onOpenApp(actionTarget); onDismissActions() }),
                )
                ListItem(
                    headlineContent = { Text(stringResource(R.string.vapp_pin_to_home)) },
                    supportingContent = { Text(stringResource(R.string.vapp_works_any_launcher)) },
                    leadingContent = { Icon(Icons.Rounded.PushPin, contentDescription = null) },
                    modifier = Modifier.combinedClickable(onClick = { onPinShortcut(actionTarget); onDismissActions() }),
                )
                ListItem(
                    headlineContent = { Text(stringResource(R.string.vapp_standalone_icon)) },
                    supportingContent = { Text("Show ${actionTarget.title} in your app drawer") },
                    trailingContent = {
                        Switch(checked = aliasOn, onCheckedChange = { enabled -> onToggleAlias(actionTarget, enabled) })
                    },
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PhoneVirtualAppCard(
    app: VirtualAppManifest,
    availability: VirtualAppAvailability,
    onOpen: () -> Unit,
    onMore: () -> Unit,
) {
    val accent = VirtualAppIcons.accentFor(app)
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth().combinedClickable(onClick = onOpen, onLongClick = onMore),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.size(44.dp).clip(CircleShape).background(accent.copy(alpha = 0.16f)),
                ) {
                    Icon(VirtualAppIcons.iconFor(app.iconKey), contentDescription = null, tint = accent)
                }
                Spacer(Modifier.weight(1f))
                IconButton(onClick = onMore, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Rounded.MoreVert, contentDescription = "Options for ${app.title}")
                }
            }
            Spacer(Modifier.height(12.dp))
            Text(app.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                text = when (availability) {
                    VirtualAppAvailability.Available -> app.subtitle
                    is VirtualAppAvailability.OfflineLimited -> "Offline · ${availability.reason}"
                    is VirtualAppAvailability.MissingCapability -> "Needs ${availability.capability}"
                },
                style = MaterialTheme.typography.bodySmall,
                color = when (availability) {
                    VirtualAppAvailability.Available -> MaterialTheme.colorScheme.onSurfaceVariant
                    is VirtualAppAvailability.OfflineLimited -> MaterialTheme.colorScheme.tertiary
                    is VirtualAppAvailability.MissingCapability -> MaterialTheme.colorScheme.error
                },
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private fun detectTvFormFactor(context: Context): Boolean {
    val uiMode = context.getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager
    return uiMode?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION
}
