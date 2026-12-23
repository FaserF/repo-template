// SPDX-License-Identifier: MIT
package de.faserf.tvremote.ui

import de.faserf.tvremote.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.designsystem.dpad.faserfFocus
import de.faserf.designsystem.glass.FaserfGlassTier
import de.faserf.designsystem.glass.GlassSurface
import de.faserf.designsystem.tokens.FaserfDarkColors

@Composable
internal fun DebloatTabUi(
    state: TvRemoteUiState,
    callbacks: TvRemoteCallbacks,
    tier: FaserfGlassTier,
) {
    val visibleApps = state.debloatApps.filterNot { state.hiddenGroups.contains(it.group) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            GlassSurface(tier = tier, shape = RoundedCornerShape(16.dp), fill = FaserfDarkColors.Surface) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Matched List: ${state.matchedCatalog?.name ?: "Manual selection"}",
                        color = FaserfDarkColors.Text,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        "Safety Rule: Built-in apps are ONLY disabled (pm disable-user --user 0), never uninstalled.",
                        color = FaserfDarkColors.TextMuted,
                        fontSize = 12.sp,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = callbacks.onRestoreEverything, modifier = Modifier.weight(1f)) {
                            Text(stringResource(R.string.tvr_restore_all), fontSize = 12.sp)
                        }
                        Button(onClick = callbacks.onReturnToShipped, modifier = Modifier.weight(1f)) {
                            Text(stringResource(R.string.tvr_shipped_state), fontSize = 12.sp)
                        }
                    }
                }
            }
        }

        if (state.matchedCatalog == null && state.catalogSuggestions.isNotEmpty()) {
            items(state.catalogSuggestions.take(5), key = { it.id }) { suggestion ->
                GlassSurface(tier = tier, shape = RoundedCornerShape(14.dp), fill = FaserfDarkColors.Surface2) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(suggestion.name, color = FaserfDarkColors.Text, modifier = Modifier.weight(1f))
                        TextButton(onClick = { callbacks.onSelectCatalog(suggestion) }) { Text(stringResource(R.string.tvr_use_list)) }
                    }
                }
            }
        }

        if (visibleApps.isEmpty() && state.isScanning) {
            item { de.faserf.designsystem.glass.SkeletonListRows(count = 5, rowHeight = 58.dp) }
        }
        items(visibleApps, key = { it.packageName }) { app ->
            val isProtected = state.protectedPackages.contains(app.packageName)
            GlassSurface(tier = tier, shape = RoundedCornerShape(14.dp), fill = FaserfDarkColors.Surface2) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(app.label, color = FaserfDarkColors.Text, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        Text("${app.group} • ${app.packageName}", color = FaserfDarkColors.TextMuted, fontSize = 11.sp)
                        if (app.warning.isNotBlank()) {
                            Text(app.warning, color = FaserfDarkColors.Warn, fontSize = 11.sp)
                        }
                    }
                    if (isProtected) {
                        Text(stringResource(R.string.tvr_protected), color = FaserfDarkColors.Ok, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    } else {
                        OutlinedButton(
                            onClick = { callbacks.onDisableDebloatApp(app) },
                            modifier = Modifier.faserfFocus(shape = RoundedCornerShape(10.dp)),
                        ) {
                            Text(stringResource(R.string.tvr_action_disable), fontSize = 12.sp)
                        }
                    }
                }
            }
        }

        if (state.history.isNotEmpty()) {
            item {
                Text(stringResource(R.string.tvr_history_undo), color = FaserfDarkColors.TextMuted, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
            items(state.history.takeLast(8).reversed(), key = { it.id }) { entry ->
                GlassSurface(tier = tier, shape = RoundedCornerShape(12.dp), fill = FaserfDarkColors.Surface) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("${entry.action.name}: ${entry.label}", color = FaserfDarkColors.Text, fontSize = 12.sp, modifier = Modifier.weight(1f))
                        if (!entry.undone) {
                            TextButton(onClick = { callbacks.onUndoHistory(entry) }) { Text(stringResource(R.string.tvr_action_undo)) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun AppsAndLaunchersTabUi(
    state: TvRemoteUiState,
    callbacks: TvRemoteCallbacks,
    tier: FaserfGlassTier,
) {
    var query by remember { mutableStateOf("") }
    val filtered = state.installedApps.filter {
        query.isBlank() || it.label.contains(query, true) || it.packageName.contains(query, true)
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text(stringResource(R.string.tvr_search_apps)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (state.launcherPresets.isNotEmpty()) {
            item {
                Text(stringResource(R.string.tvr_home_launcher_switcher), color = FaserfDarkColors.TextMuted, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
            items(state.launcherPresets, key = { it.id }) { preset ->
                GlassSurface(tier = tier, shape = RoundedCornerShape(14.dp), fill = FaserfDarkColors.Surface) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(preset.name, color = FaserfDarkColors.Text, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                            Text(preset.description, color = FaserfDarkColors.TextMuted, fontSize = 11.sp)
                        }
                        OutlinedButton(onClick = { callbacks.onSwitchLauncher(preset) }) {
                            Text(if (preset.isBuiltInRestore) "Restore" else "Set", fontSize = 12.sp)
                        }
                    }
                }
            }
        }
        item {
            Text("Installed Apps (${filtered.size})", color = FaserfDarkColors.TextMuted, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        }
        items(filtered, key = { it.packageName }) { app ->
            GlassSurface(tier = tier, shape = RoundedCornerShape(14.dp), fill = FaserfDarkColors.Surface2) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(app.label, color = FaserfDarkColors.Text, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                        Text(app.packageName, color = FaserfDarkColors.TextMuted, fontSize = 11.sp)
                    }
                    TextButton(onClick = { callbacks.onLaunchApp(app) }) { Text(stringResource(R.string.tvr_action_open)) }
                    TextButton(onClick = { callbacks.onForceStopApp(app) }) { Text(stringResource(R.string.tvr_action_stop)) }
                    if (app.isUserApp) {
                        TextButton(onClick = { callbacks.onUninstallUserApp(app) }) {
                            Text(stringResource(R.string.tvr_action_remove), color = FaserfDarkColors.Err)
                        }
                    }
                }
            }
        }
    }
}
