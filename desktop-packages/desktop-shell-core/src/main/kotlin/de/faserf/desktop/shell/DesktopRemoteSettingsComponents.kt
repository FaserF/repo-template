// SPDX-License-Identifier: MIT
package de.faserf.desktop.shell

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.remotesettings.PendingRemoteConfirmation
import de.faserf.remotesettings.RemoteDeviceDescriptor
import de.faserf.remotesettings.RemoteDevicePlatform
import de.faserf.remotesettings.RemoteSettingsEntry
import de.faserf.remotesettings.RemoteSettingsEntryKind
import de.faserf.remotesettings.RemoteSettingsMutationRequest
import de.faserf.remotesettings.RemoteSettingsPillar
import de.faserf.remotesettings.RemoteSettingsSchema
import de.faserf.remotesettings.RemoteSettingsSection
import de.faserf.remotesettings.sortDevicesForSwitcher
import java.util.UUID

private val OnlineGreen = Color(0xFF34D399)
private val OfflineGrey = Color(0xFF9CA3AF)

fun groupRemoteSectionsByPillar(
    schema: RemoteSettingsSchema,
): Map<RemoteSettingsPillar, List<RemoteSettingsSection>> =
    schema.sections.groupBy { it.pillar }

private fun desktopPlatformIcon(platform: RemoteDevicePlatform): ImageVector = when (platform) {
    RemoteDevicePlatform.ANDROID_TV -> Icons.Default.Tv
    RemoteDevicePlatform.WINDOWS_DESKTOP -> Icons.Default.Computer
    RemoteDevicePlatform.WEB_PWA -> Icons.Default.Language
    RemoteDevicePlatform.ANDROID_PHONE -> Icons.Default.PhoneAndroid
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DesktopDeviceSwitcherBar(
    devices: List<RemoteDeviceDescriptor>,
    selectedDeviceId: String,
    syncStatusLabel: String = "",
    onSelectDevice: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val ordered = remember(devices) { sortDevicesForSwitcher(devices) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = modifier.fillMaxWidth()) {
        Row(
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("Fleet Devices", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            if (syncStatusLabel.isNotBlank()) {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer,
                ) {
                    Text(
                        text = syncStatusLabel,
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
                    )
                }
            }
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ordered.forEach { dev ->
                val selected = dev.deviceId == selectedDeviceId
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = if (selected) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceVariant
                    },
                    border = if (selected) BorderStroke(1.dp, MaterialTheme.colorScheme.primary) else null,
                    modifier = Modifier
                        .alpha(if (dev.online || dev.isLocal) 1f else 0.45f)
                        .clickable { onSelectDevice(dev.deviceId) },
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(if (dev.online || dev.isLocal) OnlineGreen else OfflineGrey),
                        )
                        Icon(
                            imageVector = desktopPlatformIcon(dev.platform),
                            contentDescription = dev.platform.displayLabel,
                            modifier = Modifier.size(15.dp),
                        )
                        Text(
                            text = if (dev.isLocal) "${dev.name} (This PC)" else dev.name,
                            fontSize = 12.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (!dev.online && !dev.isLocal) {
                            Text("Offline", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DesktopRemoteSettingsRenderer(
    schema: RemoteSettingsSchema,
    onMutate: (RemoteSettingsMutationRequest) -> Unit,
    modifier: Modifier = Modifier,
) {
    val byPillar = remember(schema) { groupRemoteSectionsByPillar(schema) }
    val availablePillars = remember(byPillar) {
        RemoteSettingsPillar.entries.filter { !byPillar[it].isNullOrEmpty() }
    }
    var activePillar by remember(schema.deviceId, availablePillars) {
        mutableStateOf(availablePillars.firstOrNull() ?: RemoteSettingsPillar.OS_SETTINGS)
    }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = modifier.fillMaxWidth()) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            availablePillars.forEach { pillar ->
                val label = if (pillar == RemoteSettingsPillar.OS_SETTINGS) {
                    "${schema.platform.displayLabel} Settings"
                } else pillar.defaultLabel
                if (activePillar == pillar) {
                    Button(onClick = { activePillar = pillar }) { Text(label) }
                } else {
                    OutlinedButton(onClick = { activePillar = pillar }) { Text(label) }
                }
            }
        }
        val sections = byPillar[activePillar].orEmpty()
        sections.forEach { section ->
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(16.dp)) {
                    Text(section.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    section.subtitle?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    section.groups.forEach { group ->
                        group.title?.let {
                            Text(
                                it,
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(top = 4.dp),
                            )
                        }
                        group.entries.forEach { entry ->
                            DesktopRemoteEntryRow(schema.deviceId, schema.deviceName, entry, onMutate)
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DesktopRemoteEntryRow(
    deviceId: String,
    deviceName: String,
    entry: RemoteSettingsEntry,
    onMutate: (RemoteSettingsMutationRequest) -> Unit,
) {
    val send: (RemoteSettingsMutationRequest) -> Unit = { onMutate(it) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxWidth().alpha(if (entry.available) 1f else 0.5f)) {
        val hint = if (entry.opensOnTargetDevice) "Opens on $deviceName" else null
        val sub = listOfNotNull(entry.summary, hint, entry.unavailableReason).joinToString(" · ")
        when (entry.kind) {
            RemoteSettingsEntryKind.TOGGLE -> Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(entry.title, fontWeight = FontWeight.Medium)
                    if (sub.isNotBlank()) Text(sub, style = MaterialTheme.typography.bodySmall)
                }
                Switch(
                    checked = entry.checked ?: false,
                    enabled = entry.available,
                    onCheckedChange = { checked ->
                        send(RemoteSettingsMutationRequest(UUID.randomUUID().toString(), deviceId, entry.id, entry.kind, boolValue = checked))
                    },
                )
            }
            RemoteSettingsEntryKind.SLIDER -> {
                val min = entry.min ?: 0f
                val max = entry.max ?: 100f
                var sliderVal by remember(entry.id, entry.value) { mutableStateOf((entry.value ?: min).coerceIn(min, max)) }
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                        Text(entry.title, fontWeight = FontWeight.Medium)
                        Text("${sliderVal.toInt()}${entry.unit.orEmpty()}", style = MaterialTheme.typography.bodySmall)
                    }
                    Slider(
                        value = sliderVal,
                        enabled = entry.available,
                        onValueChange = { sliderVal = it },
                        onValueChangeFinished = {
                            send(RemoteSettingsMutationRequest(UUID.randomUUID().toString(), deviceId, entry.id, entry.kind, floatValue = sliderVal))
                        },
                        valueRange = min..max,
                        steps = entry.steps ?: 0,
                    )
                }
            }
            RemoteSettingsEntryKind.SINGLE_CHOICE -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(entry.title, fontWeight = FontWeight.Medium)
                if (sub.isNotBlank()) Text(sub, style = MaterialTheme.typography.bodySmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    entry.options.forEach { opt ->
                        FilterChip(
                            selected = opt.id == entry.selectedId,
                            enabled = entry.available,
                            onClick = {
                                send(RemoteSettingsMutationRequest(UUID.randomUUID().toString(), deviceId, entry.id, entry.kind, stringValue = opt.id))
                            },
                            label = { Text(opt.label) },
                        )
                    }
                }
            }
            RemoteSettingsEntryKind.TEXT_INPUT,
            RemoteSettingsEntryKind.SECRET_INPUT,
            RemoteSettingsEntryKind.LIST_INPUT -> {
                var text by remember(entry.id, entry.textValue) { mutableStateOf(entry.textValue.orEmpty()) }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = text,
                        onValueChange = { text = it },
                        label = { Text(entry.title) },
                        enabled = entry.available,
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    Button(
                        enabled = entry.available,
                        onClick = {
                            send(RemoteSettingsMutationRequest(UUID.randomUUID().toString(), deviceId, entry.id, entry.kind, stringValue = text))
                        },
                    ) { Text("Apply") }
                }
            }
            RemoteSettingsEntryKind.ACTION, RemoteSettingsEntryKind.OS_ACTION -> Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(entry.title, fontWeight = FontWeight.Medium)
                    if (sub.isNotBlank()) Text(sub, style = MaterialTheme.typography.bodySmall)
                }
                Button(
                    enabled = entry.available,
                    colors = if (entry.destructive) {
                        ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                    } else ButtonDefaults.buttonColors(),
                    onClick = {
                        send(RemoteSettingsMutationRequest(UUID.randomUUID().toString(), deviceId, entry.id, entry.kind))
                    },
                ) { Text(if (entry.opensOnTargetDevice) "Open on $deviceName" else "Run") }
            }
            RemoteSettingsEntryKind.STATUS_PILL -> Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(entry.title, fontWeight = FontWeight.Medium)
                    if (sub.isNotBlank()) Text(sub, style = MaterialTheme.typography.bodySmall)
                }
                Surface(shape = RoundedCornerShape(999.dp), color = MaterialTheme.colorScheme.secondaryContainer) {
                    Text(
                        text = entry.statusLabel ?: "OK",
                        fontSize = 11.sp,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    )
                }
            }
            RemoteSettingsEntryKind.SUB_PAGE -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(entry.title, fontWeight = FontWeight.SemiBold)
                entry.groups.forEach { g ->
                    g.entries.forEach { child -> DesktopRemoteEntryRow(deviceId, deviceName, child, onMutate) }
                }
            }
        }
    }
}

@Composable
fun DesktopRemoteConfirmationDialog(
    pending: PendingRemoteConfirmation,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(pending.title) },
        text = { Text(pending.prompt) },
        confirmButton = {
            Button(
                onClick = onConfirm,
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
            ) { Text("Confirm") }
        },
        dismissButton = { OutlinedButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
