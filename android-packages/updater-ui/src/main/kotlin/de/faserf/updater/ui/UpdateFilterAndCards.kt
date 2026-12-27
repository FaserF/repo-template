// SPDX-License-Identifier: MIT
package de.faserf.updater.ui

import de.faserf.updater.ui.R
import androidx.compose.ui.res.stringResource
import android.text.format.Formatter
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material3.Checkbox
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import com.mikepenz.markdown.m3.Markdown
import de.faserf.designsystem.dpad.faserfFocus
import de.faserf.updater.DetectionState
import de.faserf.updater.InstallPhase
import de.faserf.updater.ManagedUpdateItem
import de.faserf.updater.MorpheBuildRunStatus
import de.faserf.updater.UpdateCategoryIds
import kotlinx.coroutines.launch

@Composable
internal fun UpdateHeroCard(
    availableCount: Int,
    deviceCount: Int,
    isChecking: Boolean,
    onCheckAll: () -> Unit,
    onUpdateAll: () -> Unit,
    isTv: Boolean = false,
) {
    val hasUpdates = availableCount > 0
    Card(
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (hasUpdates) {
                MaterialTheme.colorScheme.primaryContainer
            } else {
                MaterialTheme.colorScheme.surfaceContainerHigh
            },
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(
                    imageVector = if (hasUpdates) Icons.Rounded.SystemUpdate else Icons.Rounded.CheckCircle,
                    contentDescription = null,
                    tint = if (hasUpdates) MaterialTheme.colorScheme.primary else Color(0xFF4CAF50),
                    modifier = Modifier.size(34.dp),
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (hasUpdates) {
                            "$availableCount update${if (availableCount == 1) "" else "s"} available"
                        } else {
                            "Everything is up to date"
                        },
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = "Synced across $deviceCount system${if (deviceCount == 1) "" else "s"}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (isChecking) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (hasUpdates) {
                    Button(
                        onClick = onUpdateAll,
                        modifier = if (isTv) Modifier.faserfFocus(CircleShape) else Modifier,
                    ) {
                        Icon(Icons.Rounded.CloudDownload, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.update_action_update_all))
                    }
                }
                OutlinedButton(
                    onClick = onCheckAll,
                    enabled = !isChecking,
                    modifier = if (isTv) Modifier.faserfFocus(CircleShape) else Modifier,
                ) {
                    Icon(Icons.Rounded.Refresh, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.update_action_check_all))
                }
            }
        }
    }
}

@Composable
internal fun MorpheServerCard(
    lastRun: MorpheBuildRunStatus?,
    onRebuildAll: () -> Unit,
    onOpenRunUrl: (String) -> Unit,
    isTv: Boolean = false,
) {
    val running = lastRun?.isRunning == true
    val conclusion = lastRun?.conclusion
    val badgeText = when {
        running -> "Building..."
        conclusion == "success" -> "Last build OK"
        !conclusion.isNullOrBlank() -> conclusion
        else -> "Portal connected"
    }
    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(Icons.Rounded.Build, null, tint = MaterialTheme.colorScheme.tertiary)
            Column(modifier = Modifier.weight(1f)) {
                Text(stringResource(R.string.update_morphe_server), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
                Text(badgeText, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (lastRun != null && lastRun.htmlUrl.isNotBlank()) {
                IconButton(
                    onClick = { onOpenRunUrl(lastRun.htmlUrl) },
                    modifier = if (isTv) Modifier.faserfFocus(CircleShape) else Modifier,
                ) {
                    Icon(Icons.Rounded.OpenInNew, contentDescription = "Open run")
                }
            }
            OutlinedButton(
                onClick = onRebuildAll,
                enabled = !running,
                modifier = if (isTv) Modifier.faserfFocus(CircleShape) else Modifier,
            ) {
                Text(if (running) "Running" else "Rebuild")
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun UpdateItemCard(
    item: ManagedUpdateItem,
    showDeviceBadge: Boolean,
    defaultBackup: Boolean = true,
    onAction: (Boolean?) -> Unit,
    onCancel: () -> Unit,
    onSkip: (() -> Unit)?,
    onClearSkip: (() -> Unit)? = null,
    onRefresh: (() -> Unit)? = null,
    onLoadReleaseNotes: (suspend () -> String?)? = null,
    onOpenManual: (String) -> Unit,
    isTv: Boolean = false,
) {
    var expanded by remember { mutableStateOf(false) }
    var focused by remember { mutableStateOf(false) }
    var backupChecked by remember(item.id, defaultBackup) { mutableStateOf(defaultBackup) }
    var loadedNotes by remember(item.id, item.latestVersion) { mutableStateOf<String?>(null) }
    var loadingNotes by remember(item.id) { mutableStateOf(false) }
    val coroutineScope = rememberCoroutineScope()
    val ctx = LocalContext.current
    val isUnavailable = !item.isDetected()
    val sizeText = if (item.assetSizeBytes > 0L) Formatter.formatShortFileSize(ctx, item.assetSizeBytes) else ""
    val effectiveChangelog = loadedNotes?.takeIf { it.isNotBlank() } ?: item.changelogMarkdown
    val canExpand = effectiveChangelog.isNotBlank() || item.supportsReleaseNotes || item.releaseUrl.isNotBlank()

    LaunchedEffect(expanded) {
        if (expanded && item.supportsReleaseNotes && loadedNotes == null && onLoadReleaseNotes != null) {
            loadingNotes = true
            loadedNotes = runCatching { onLoadReleaseNotes() }.getOrNull()
            loadingNotes = false
        }
    }

    Card(
        shape = RoundedCornerShape(18.dp),
        border = if (focused) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        modifier = Modifier
            .fillMaxWidth()
            .alpha(if (isUnavailable) 0.55f else 1f)
            .onFocusChanged { focused = it.isFocused || it.hasFocus }
            .clickable(enabled = canExpand) { expanded = !expanded },
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(
                    imageVector = when (item.categoryId) {
                        UpdateCategoryIds.SYSTEM_PLAY -> Icons.Rounded.SystemUpdate
                        UpdateCategoryIds.MORPHE -> Icons.Rounded.AutoAwesome
                        else -> Icons.Rounded.Apps
                    },
                    contentDescription = null,
                    tint = if (isUnavailable) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(26.dp),
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(item.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val versionLine = when {
                        isUnavailable -> if (item.detectionState == DetectionState.UNCONFIGURED) "Not configured" else "Not detected on this system"
                        item.hasUpdate && item.latestVersion.isNotBlank() ->
                            "${item.installedVersion.ifBlank { "—" }} → ${item.latestVersion}" + if (sizeText.isNotBlank()) " · $sizeText" else ""
                        item.installedVersion.isNotBlank() -> "Installed ${item.installedVersion}"
                        else -> item.subtitle
                    }
                    Text(versionLine, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
                }
                if (item.isInProgress()) {
                    IconButton(onClick = onCancel, modifier = if (isTv) Modifier.faserfFocus(CircleShape) else Modifier) { Icon(Icons.Rounded.Close, contentDescription = "Cancel") }
                } else if (isUnavailable && item.canInstallWhenMissing && item.downloadUrl.isBlank() && item.manualFallbackUrl.isNotBlank()) {
                    OutlinedButton(onClick = { onOpenManual(item.manualFallbackUrl) }, modifier = if (isTv) Modifier.faserfFocus(CircleShape) else Modifier) { Text(stringResource(R.string.update_action_store)) }
                } else if (isUnavailable && item.canInstallWhenMissing && item.supportsRemoteTrigger) {
                    OutlinedButton(onClick = { onAction(null) }, modifier = if (isTv) Modifier.faserfFocus(CircleShape) else Modifier) { Text(stringResource(R.string.update_action_install_new)) }
                } else if ((item.challengeRequired || item.hasUpdate) && item.manualFallbackUrl.isNotBlank() && item.downloadUrl.isBlank()) {
                    OutlinedButton(onClick = { onOpenManual(item.manualFallbackUrl) }, modifier = if (isTv) Modifier.faserfFocus(CircleShape) else Modifier) { Text(stringResource(R.string.update_action_store)) }
                } else if (item.hasUpdate && item.supportsRemoteTrigger) {
                    Button(
                        onClick = { onAction(if (item.supportsBackup) backupChecked else null) },
                        modifier = if (isTv) Modifier.faserfFocus(CircleShape) else Modifier,
                    ) { Text(stringResource(R.string.update_action_install)) }
                } else if (canExpand) {
                    IconButton(onClick = { expanded = !expanded }, modifier = if (isTv) Modifier.faserfFocus(CircleShape) else Modifier) {
                        Icon(if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, null)
                    }
                }
            }

            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (showDeviceBadge && item.deviceName.isNotBlank()) {
                    MiniPill(item.deviceName, MaterialTheme.colorScheme.secondaryContainer)
                }
                if (item.sourceLabel.isNotBlank()) {
                    MiniPill(item.sourceLabel, MaterialTheme.colorScheme.surfaceContainerHighest)
                }
                if (item.isSplitBundle) {
                    MiniPill("Split APK", MaterialTheme.colorScheme.tertiaryContainer)
                }
                if (item.skippedVersion.isNotBlank()) {
                    MiniPill("Skipped ${item.skippedVersion}", MaterialTheme.colorScheme.tertiaryContainer)
                }
                if (item.fleetGroup.isNotBlank()) {
                    MiniPill(item.fleetGroup, MaterialTheme.colorScheme.surfaceContainerHighest)
                }
                if (isUnavailable) {
                    MiniPill(
                        if (item.detectionState == DetectionState.UNCONFIGURED) "Not configured" else "Not detected",
                        MaterialTheme.colorScheme.surfaceContainerHighest,
                    )
                }
            }

            if (item.hasUpdate && item.supportsBackup && item.supportsRemoteTrigger && !item.isInProgress()) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { backupChecked = !backupChecked }) {
                    Checkbox(checked = backupChecked, onCheckedChange = { backupChecked = it })
                    Text(stringResource(R.string.update_action_backup_before_update), style = MaterialTheme.typography.bodySmall)
                }
            }

            if (item.isInProgress()) {
                val pct = item.progressPct
                if (pct != null && pct in 0..100) {
                    LinearProgressIndicator(progress = { pct / 100f }, modifier = Modifier.fillMaxWidth())
                } else {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
                Text(
                    "${item.phase.name.lowercase().replace('_', ' ')}${if (pct != null) " · $pct%" else ""}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }

            if (item.error.isNotBlank()) {
                Text(item.error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }

            AnimatedVisibility(visible = expanded && canExpand) {
                Column(modifier = Modifier.padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (loadingNotes) {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                    if (effectiveChangelog.isNotBlank()) {
                        Markdown(content = effectiveChangelog)
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (item.releaseUrl.isNotBlank()) {
                            TextButton(onClick = { onOpenManual(item.releaseUrl) }, modifier = if (isTv) Modifier.faserfFocus(CircleShape) else Modifier) {
                                Icon(Icons.Rounded.OpenInNew, null, Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(stringResource(R.string.update_action_release_url))
                            }
                        }
                        if (onSkip != null && item.hasUpdate) {
                            TextButton(onClick = onSkip, modifier = if (isTv) Modifier.faserfFocus(CircleShape) else Modifier) {
                                Text(stringResource(R.string.update_action_skip_version))
                            }
                        }
                        if (onClearSkip != null && item.skippedVersion.isNotBlank()) {
                            TextButton(onClick = onClearSkip, modifier = if (isTv) Modifier.faserfFocus(CircleShape) else Modifier) {
                                Text(stringResource(R.string.update_action_clear_skip))
                            }
                        }
                        if (onRefresh != null) {
                            TextButton(
                                onClick = {
                                    coroutineScope.launch { onRefresh() }
                                },
                                modifier = if (isTv) Modifier.faserfFocus(CircleShape) else Modifier,
                            ) {
                                Icon(Icons.Rounded.Refresh, null, Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(stringResource(R.string.update_action_refresh))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun MiniPill(text: String, bg: Color) {
    Surface(shape = RoundedCornerShape(999.dp), color = bg) {
        Text(
            text = text,
            fontSize = 11.sp,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
        )
    }
}
