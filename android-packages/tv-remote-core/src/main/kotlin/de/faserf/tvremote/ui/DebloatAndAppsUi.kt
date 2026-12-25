// SPDX-License-Identifier: MIT
package de.faserf.tvremote.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.StopCircle
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.designsystem.dpad.faserfFocus
import de.faserf.designsystem.glass.FaserfGlassTier
import de.faserf.designsystem.glass.GlassSurface
import de.faserf.designsystem.glass.SkeletonListRows
import de.faserf.designsystem.tokens.FaserfDarkColors
import de.faserf.designsystem.tokens.FaserfEcoAccents
import de.faserf.tvremote.R
import de.faserf.tvremote.apps.TvAppInfo
import de.faserf.tvremote.debloat.DebloatAppEntry

@Composable
internal fun AppsUnifiedTabUi(
    state: TvRemoteUiState,
    callbacks: TvRemoteCallbacks,
    tier: FaserfGlassTier,
    selectedSegment: Int,
    onSegmentChange: (Int) -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(FaserfDarkColors.Surface, RoundedCornerShape(TvRemoteDesignTokens.PillRadius))
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            listOf(
                0 to Pair(stringResource(R.string.tvr_apps_segment_installed), Icons.Rounded.Apps),
                1 to Pair(stringResource(R.string.tvr_apps_segment_debloat), Icons.Rounded.CleaningServices),
            ).forEach { (idx, pair) ->
                val active = selectedSegment == idx
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(TvRemoteDesignTokens.PillRadius))
                        .background(if (active) FaserfEcoAccents.App.accent else Color.Transparent)
                        .faserfFocus(RoundedCornerShape(TvRemoteDesignTokens.PillRadius))
                        .clickable { onSegmentChange(idx) }
                        .padding(vertical = 10.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = pair.second,
                        contentDescription = null,
                        tint = if (active) FaserfDarkColors.Text else FaserfDarkColors.TextMuted,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = pair.first,
                        color = if (active) FaserfDarkColors.Text else FaserfDarkColors.TextMuted,
                        fontSize = 13.sp,
                        fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }

        Box(modifier = Modifier.weight(1f)) {
            if (selectedSegment == 0) {
                AppsInstalledListUi(state, callbacks, tier)
            } else {
                DebloatTabUi(state, callbacks, tier)
            }
        }
    }
}

@Composable
private fun AppsInstalledListUi(
    state: TvRemoteUiState,
    callbacks: TvRemoteCallbacks,
    tier: FaserfGlassTier,
) {
    var query by remember { mutableStateOf("") }
    var pendingUninstall by remember { mutableStateOf<TvAppInfo?>(null) }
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
                placeholder = { Text(stringResource(R.string.tvr_search_apps), fontSize = 13.sp) },
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null, tint = FaserfDarkColors.TextMuted) },
                singleLine = true,
                shape = RoundedCornerShape(TvRemoteDesignTokens.PillRadius),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        item {
            Text(
                text = stringResource(R.string.tvr_apps_installed_count, filtered.size),
                color = FaserfDarkColors.TextMuted,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
        }
        if (filtered.isEmpty() && state.isScanning) {
            item { SkeletonListRows(count = 6, rowHeight = 62.dp) }
        }
        items(filtered, key = { it.packageName }) { app ->
            GlassSurface(
                tier = tier,
                shape = RoundedCornerShape(TvRemoteDesignTokens.GroupRadius),
                fill = FaserfDarkColors.Surface2,
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .background(
                                if (app.isUserApp) FaserfEcoAccents.App.accent.copy(alpha = 0.2f) else FaserfDarkColors.Surface3,
                                CircleShape,
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = app.label.take(1).uppercase(),
                            color = if (app.isUserApp) FaserfEcoAccents.App.accentTextDark else FaserfDarkColors.TextMuted,
                            fontWeight = FontWeight.Bold,
                            fontSize = 15.sp,
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = app.label,
                            color = FaserfDarkColors.Text,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = app.packageName,
                            color = FaserfDarkColors.TextMuted,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    IconButton(onClick = { callbacks.onLaunchApp(app) }, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.Rounded.PlayArrow, contentDescription = stringResource(R.string.tvr_action_open), tint = FaserfEcoAccents.App.accentTextDark)
                    }
                    IconButton(onClick = { callbacks.onForceStopApp(app) }, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.Rounded.StopCircle, contentDescription = stringResource(R.string.tvr_action_stop), tint = FaserfDarkColors.Warn)
                    }
                    if (app.isUserApp) {
                        IconButton(onClick = { pendingUninstall = app }, modifier = Modifier.size(36.dp)) {
                            Icon(Icons.Rounded.DeleteOutline, contentDescription = stringResource(R.string.tvr_action_remove), tint = FaserfDarkColors.Err)
                        }
                    }
                }
            }
        }
        item { Spacer(Modifier.height(8.dp)) }
    }

    pendingUninstall?.let { app ->
        TvRemoteConfirmDialog(
            title = stringResource(R.string.tvr_confirm_uninstall_title),
            body = stringResource(R.string.tvr_confirm_uninstall_body, app.label, app.packageName),
            confirmLabel = stringResource(R.string.tvr_action_remove),
            isDestructive = true,
            tier = tier,
            onDismiss = { pendingUninstall = null },
            onConfirm = {
                pendingUninstall = null
                callbacks.onUninstallUserApp(app)
            },
        )
    }
}

@Composable
internal fun DebloatTabUi(
    state: TvRemoteUiState,
    callbacks: TvRemoteCallbacks,
    tier: FaserfGlassTier,
) {
    val visibleApps = state.debloatApps.filterNot { state.hiddenGroups.contains(it.group) }
    var previewDisable by remember { mutableStateOf<DebloatAppEntry?>(null) }
    val modelHeader = state.matchedCatalog?.name ?: stringResource(R.string.tvr_debloat_manual)

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            GlassSurface(
                tier = tier,
                shape = RoundedCornerShape(TvRemoteDesignTokens.CardRadius),
                fill = FaserfDarkColors.Surface,
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Rounded.Shield, contentDescription = null, tint = FaserfDarkColors.Ok, modifier = Modifier.size(20.dp))
                        Text(
                            text = stringResource(R.string.tvr_debloat_matched, modelHeader),
                            color = FaserfDarkColors.Text,
                            fontWeight = FontWeight.Bold,
                            fontSize = 15.sp,
                        )
                    }
                    Text(
                        text = stringResource(R.string.tvr_debloat_rule),
                        color = FaserfDarkColors.TextMuted,
                        fontSize = 12.sp,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        OutlinedButton(
                            onClick = callbacks.onRestoreEverything,
                            shape = RoundedCornerShape(TvRemoteDesignTokens.PillRadius),
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Rounded.Restore, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.tvr_restore_all), fontSize = 12.sp, maxLines = 1, softWrap = false)
                        }
                        Button(
                            onClick = callbacks.onReturnToShipped,
                            shape = RoundedCornerShape(TvRemoteDesignTokens.PillRadius),
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(stringResource(R.string.tvr_shipped_state), fontSize = 12.sp, maxLines = 1, softWrap = false)
                        }
                    }
                }
            }
        }

        if (state.matchedCatalog == null && state.catalogSuggestions.isNotEmpty()) {
            items(state.catalogSuggestions.take(5), key = { it.id }) { suggestion ->
                GlassSurface(
                    tier = tier,
                    shape = RoundedCornerShape(TvRemoteDesignTokens.GroupRadius),
                    fill = FaserfDarkColors.Surface2,
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(suggestion.name, color = FaserfDarkColors.Text, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                        TextButton(onClick = { callbacks.onSelectCatalog(suggestion) }) {
                            Text(stringResource(R.string.tvr_use_list), fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }

        if (visibleApps.isEmpty() && state.isScanning) {
            item { SkeletonListRows(count = 5, rowHeight = 64.dp) }
        }

        items(visibleApps, key = { it.packageName }) { app ->
            val isProtected = state.protectedPackages.contains(app.packageName)
            GlassSurface(
                tier = tier,
                shape = RoundedCornerShape(TvRemoteDesignTokens.GroupRadius),
                fill = FaserfDarkColors.Surface2,
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(app.label, color = FaserfDarkColors.Text, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                        Text("${app.group} • ${app.packageName}", color = FaserfDarkColors.TextMuted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (app.description.isNotBlank()) {
                            Text(app.description, color = FaserfDarkColors.TextSubtle, fontSize = 11.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                        if (app.warning.isNotBlank()) {
                            Text(app.warning, color = FaserfDarkColors.Warn, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                        }
                    }
                    if (isProtected) {
                        Row(
                            modifier = Modifier
                                .background(FaserfDarkColors.OkSoft, RoundedCornerShape(TvRemoteDesignTokens.PillRadius))
                                .padding(horizontal = 10.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(Icons.Rounded.VerifiedUser, contentDescription = null, tint = FaserfDarkColors.Ok, modifier = Modifier.size(14.dp))
                            Text(stringResource(R.string.tvr_protected), color = FaserfDarkColors.Ok, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                    } else {
                        OutlinedButton(
                            onClick = { previewDisable = app },
                            shape = RoundedCornerShape(TvRemoteDesignTokens.PillRadius),
                            modifier = Modifier.faserfFocus(RoundedCornerShape(TvRemoteDesignTokens.PillRadius)),
                        ) {
                            Text(stringResource(R.string.tvr_action_disable), fontSize = 12.sp, maxLines = 1, softWrap = false)
                        }
                    }
                }
            }
        }

        if (state.history.isNotEmpty()) {
            item {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.padding(top = 6.dp, start = 4.dp),
                ) {
                    Icon(Icons.Rounded.History, contentDescription = null, tint = FaserfDarkColors.TextMuted, modifier = Modifier.size(16.dp))
                    Text(stringResource(R.string.tvr_history_undo), color = FaserfDarkColors.TextMuted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
            }
            items(state.history.takeLast(8).reversed(), key = { it.id }) { entry ->
                GlassSurface(
                    tier = tier,
                    shape = RoundedCornerShape(TvRemoteDesignTokens.GroupRadius),
                    fill = FaserfDarkColors.Surface,
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "${entry.action.name}: ${entry.label}",
                            color = FaserfDarkColors.Text,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        if (!entry.undone) {
                            TextButton(onClick = { callbacks.onUndoHistory(entry) }) {
                                Icon(Icons.AutoMirrored.Rounded.Undo, contentDescription = null, modifier = Modifier.size(15.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(stringResource(R.string.tvr_action_undo), fontSize = 12.sp)
                            }
                        }
                    }
                }
            }
        }
        item { Spacer(Modifier.height(8.dp)) }
    }

    previewDisable?.let { app ->
        TvRemoteConfirmDialog(
            title = stringResource(R.string.tvr_confirm_disable_title),
            body = stringResource(R.string.tvr_confirm_disable_body, app.label, app.packageName),
            confirmLabel = stringResource(R.string.tvr_action_disable),
            isDestructive = false,
            tier = tier,
            onDismiss = { previewDisable = null },
            onConfirm = {
                previewDisable = null
                callbacks.onDisableDebloatApp(app)
            },
        )
    }
}
