// SPDX-License-Identifier: MIT
package de.faserf.updater.ui.shared

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.faserf.updater.UpdateAutoPolicy
import de.faserf.updater.UpdateChannel
import de.faserf.updater.UpdateNotifyMode
import de.faserf.updater.UpdatePolicyRules
import de.faserf.updater.UpdateSettingsState

/**
 * Responsive Update Settings Sheet:
 * - **Side sheet** (`440.dp` right-aligned) on TV & wide Desktop (`useSideSheet = true`)
 * - **Bottom sheet** on Phone portrait (`useSideSheet = false`)
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun UpdateSettingsSheet(
    settings: UpdateSettingsState,
    useSideSheet: Boolean,
    isTv: Boolean,
    onDismiss: () -> Unit,
    onSelectChannel: (UpdateChannel) -> Unit,
    onSelectCadenceHours: (Int) -> Unit,
    onSelectAutoPolicy: (UpdateAutoPolicy) -> Unit,
    onSelectNotifyMode: (UpdateNotifyMode) -> Unit,
    onRequestNotificationPermission: (() -> Unit)? = null,
    onToggleDeferPlayback: (Boolean) -> Unit,
    onToggleSilentInstall: (Boolean) -> Unit,
    onToggleMeteredGuard: ((Boolean) -> Unit)? = null,
    onRequestLocalNetworkPermission: (() -> Unit)? = null,
    onResetIgnoredVersion: (() -> Unit)? = null,
    onAddCustomSource: (() -> Unit)? = null,
    onSaveCustomEndpoints: ((repo: String, feedUrl: String) -> Unit)? = null,
) {
    val de = settings.isGerman
    val scheme = MaterialTheme.colorScheme
    val firstFocus = remember { FocusRequester() }
    var advancedExpanded by remember { mutableStateOf(false) }
    var repoInput by remember(settings.customRepo) { mutableStateOf(settings.customRepo) }
    var feedInput by remember(settings.customFeedUrl) { mutableStateOf(settings.customFeedUrl) }

    LaunchedEffect(Unit) {
        if (isTv) runCatching { firstFocus.requestFocus() }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.56f))
            .onPreviewKeyEvent { ev ->
                if (ev.type == KeyEventType.KeyUp && (ev.key == Key.Back || ev.key == Key.Escape)) {
                    onDismiss()
                    true
                } else {
                    false
                }
            }
            .clickable(onClick = onDismiss),
        contentAlignment = if (useSideSheet) Alignment.CenterEnd else Alignment.BottomCenter,
    ) {
        val sheetShape = if (useSideSheet) {
            RoundedCornerShape(topStart = 28.dp, bottomStart = 28.dp)
        } else {
            RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
        }
        Surface(
            modifier = Modifier
                .then(
                    if (useSideSheet) Modifier.width(if (isTv) 460.dp else 420.dp).fillMaxHeight()
                    else Modifier.fillMaxWidth().heightIn(max = 640.dp),
                )
                .clickable(enabled = false) {},
            shape = sheetShape,
            color = scheme.surfaceContainer,
            tonalElevation = 8.dp,
        ) {
            Column(modifier = Modifier.fillMaxWidth().padding(24.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = if (de) "Update-Einstellungen" else "Update Settings",
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                    )
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.focusRequester(firstFocus).updateFocusRing(isTv, CircleShape),
                    ) {
                        Icon(Icons.Rounded.Close, contentDescription = if (de) "Schließen" else "Close")
                    }
                }
                Spacer(Modifier.height(12.dp))
                Column(
                    modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    // 1. 3-Way Channel Selector
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = if (de) "Release-Kanal" else "Release Channel",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                        if (!settings.channelLockedReason.isNullOrBlank()) {
                            Text(
                                text = settings.channelLockedReason.orEmpty(),
                                style = MaterialTheme.typography.bodySmall,
                                color = scheme.onSurfaceVariant,
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            UpdateChannel.entries.forEach { ch ->
                                val selected = settings.channel == ch
                                val locked = !settings.channelLockedReason.isNullOrBlank()
                                val shape = RoundedCornerShape(16.dp)
                                Surface(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(shape)
                                        .border(
                                            width = if (selected) 2.dp else 1.dp,
                                            color = if (selected) scheme.primary else scheme.outlineVariant.copy(alpha = 0.5f),
                                            shape = shape,
                                        )
                                        .updateFocusRing(isTv && !locked, shape)
                                        .clickable(enabled = !locked) { onSelectChannel(ch) },
                                    color = if (selected) scheme.primaryContainer else scheme.surfaceContainerHigh,
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 14.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.Center,
                                    ) {
                                        if (selected) {
                                            Icon(Icons.Rounded.CheckCircle, contentDescription = null, modifier = Modifier.size(16.dp), tint = scheme.primary)
                                            Spacer(Modifier.width(6.dp))
                                        }
                                        Text(
                                            text = UpdatePolicyRules.channelLabel(ch, de),
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                            maxLines = 1,
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // 2. Check Cadence
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = if (de) "Prüfintervall" else "Check Cadence",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            UpdatePolicyRules.ALLOWED_INTERVAL_HOURS.forEach { hrs ->
                                FilterChip(
                                    selected = settings.checkIntervalHours == hrs,
                                    onClick = { onSelectCadenceHours(hrs) },
                                    label = { Text(UpdatePolicyRules.cadenceLabel(hrs, de)) },
                                    modifier = Modifier.updateFocusRing(isTv, RoundedCornerShape(10.dp)),
                                )
                            }
                        }
                    }

                    // 3. Auto-Update Policy
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = if (de) "Automatisches Update" else "Auto-Update Policy",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            UpdateAutoPolicy.entries.forEach { policy ->
                                FilterChip(
                                    selected = settings.autoPolicy == policy,
                                    onClick = { onSelectAutoPolicy(policy) },
                                    label = { Text(if (de) policy.labelDe else policy.labelEn) },
                                    modifier = Modifier.updateFocusRing(isTv, RoundedCornerShape(10.dp)),
                                )
                            }
                        }
                    }

                    // 4. Notifications & Playback Deferral & Silent Install
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = if (de) "Benachrichtigungen & Installation" else "Notifications & Install",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            UpdateNotifyMode.entries.forEach { mode ->
                                FilterChip(
                                    selected = settings.notifyMode == mode,
                                    onClick = { onSelectNotifyMode(mode) },
                                    label = { Text(if (de) mode.labelDe else mode.labelEn) },
                                    modifier = Modifier.updateFocusRing(isTv, RoundedCornerShape(10.dp)),
                                )
                            }
                        }
                        if (!settings.notificationPermissionGranted && onRequestNotificationPermission != null) {
                            OutlinedButton(
                                onClick = onRequestNotificationPermission,
                                modifier = Modifier.fillMaxWidth().updateFocusRing(isTv, CircleShape),
                            ) { Text(if (de) "Benachrichtigungen erlauben" else "Allow notifications") }
                        }
                        SheetToggleRow(
                            title = if (de) "Während Wiedergabe verschieben" else "Defer during playback",
                            checked = settings.deferDuringPlayback,
                            onCheckedChange = onToggleDeferPlayback,
                            isTv = isTv,
                        )
                        SheetToggleRow(
                            title = buildString {
                                append(if (de) "Stille Installation" else "Silent install")
                                settings.silentInstallEngineLabel?.takeIf { it.isNotBlank() }?.let { append(" ($it)") }
                            },
                            checked = settings.silentInstallEnabled,
                            enabled = settings.silentInstallAvailable,
                            onCheckedChange = onToggleSilentInstall,
                            isTv = isTv,
                        )
                    }

                    // 5. Collapsible Advanced Section
                    CollapsibleUpdateSection(
                        title = if (de) "Erweitert" else "Advanced",
                        expanded = advancedExpanded,
                        onToggle = { advancedExpanded = !advancedExpanded },
                        isTv = isTv,
                    ) {
                        if (settings.showMeteredGuard && onToggleMeteredGuard != null) {
                            SheetToggleRow(
                                title = if (de) "Nur über WLAN herunterladen" else "Wi-Fi only downloads",
                                checked = settings.wifiOnlyMeteredGuard,
                                onCheckedChange = onToggleMeteredGuard,
                                isTv = isTv,
                            )
                        }
                        if (settings.localNetworkPermissionNeeded && onRequestLocalNetworkPermission != null) {
                            OutlinedButton(
                                onClick = onRequestLocalNetworkPermission,
                                modifier = Modifier.fillMaxWidth().updateFocusRing(isTv, CircleShape),
                            ) { Text(if (de) "Lokales Netzwerk erlauben" else "Allow local network access") }
                        }
                        if (!settings.ignoredVersion.isNullOrBlank() && onResetIgnoredVersion != null) {
                            OutlinedButton(
                                onClick = onResetIgnoredVersion,
                                modifier = Modifier.fillMaxWidth().updateFocusRing(isTv, CircleShape),
                            ) {
                                Text(
                                    if (de) "Übersprungene v${settings.ignoredVersion!!.removePrefix("v")} zurücksetzen"
                                    else "Reset skipped v${settings.ignoredVersion!!.removePrefix("v")}",
                                )
                            }
                        }
                        if (settings.showAddSourceAction && onAddCustomSource != null) {
                            OutlinedButton(
                                onClick = onAddCustomSource,
                                modifier = Modifier.fillMaxWidth().updateFocusRing(isTv, CircleShape),
                            ) {
                                Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(if (de) "Eigene Quelle hinzufügen" else "Add custom source")
                            }
                        }
                        if (settings.showCustomRepoFields && onSaveCustomEndpoints != null) {
                            OutlinedTextField(
                                value = repoInput,
                                onValueChange = { repoInput = it },
                                label = { Text(if (de) "Eigenes GitHub-Repo (optional)" else "Custom GitHub repo (optional)") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            OutlinedTextField(
                                value = feedInput,
                                onValueChange = { feedInput = it },
                                label = { Text(if (de) "Appcast-Feed-URL (optional)" else "Appcast feed URL (optional)") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Button(
                                onClick = { onSaveCustomEndpoints(repoInput.trim(), feedInput.trim()) },
                                modifier = Modifier.fillMaxWidth().updateFocusRing(isTv, CircleShape),
                            ) { Text(if (de) "Speichern" else "Save endpoints") }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SheetToggleRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    isTv: Boolean,
    enabled: Boolean = true,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.bodyMedium,
            color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f).padding(end = 12.dp),
        )
        Switch(
            checked = checked,
            enabled = enabled,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.updateFocusRing(isTv && enabled, CircleShape),
        )
    }
}
