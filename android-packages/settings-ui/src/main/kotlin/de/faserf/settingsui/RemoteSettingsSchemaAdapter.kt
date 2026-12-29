// SPDX-License-Identifier: MIT
package de.faserf.settingsui

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import de.faserf.settingsui.R
import de.faserf.remotesettings.PendingRemoteConfirmation
import de.faserf.remotesettings.RemoteSettingsEntry
import de.faserf.remotesettings.RemoteSettingsEntryKind
import de.faserf.remotesettings.RemoteSettingsGroup
import de.faserf.remotesettings.RemoteSettingsMutationRequest
import de.faserf.remotesettings.RemoteSettingsPillar
import de.faserf.remotesettings.RemoteSettingsSchema
import java.util.UUID

/**
 * Adapts a canonical [RemoteSettingsSchema] into a native [SettingsSchema] so any
 * online peer's settings render seamlessly inside Phone, Foldable, Tablet, and TV shells.
 */
object RemoteSettingsSchemaAdapter {
    fun toSettingsSchema(
        remote: RemoteSettingsSchema,
        deviceSwitcher: SettingsDeviceSwitcher? = null,
        onMutate: (RemoteSettingsMutationRequest) -> Unit,
    ): SettingsSchema {
        val sections = remote.sections.map { sec ->
            val pillarOrder = SettingsTopPillars.classifyUnifiedGroup(sec.pillar.wireId)?.order ?: sec.pillar.order
            val resolvedBadge = when {
                sec.pillar == RemoteSettingsPillar.OS_SETTINGS ->
                    SettingsBadge(remote.platform.displayLabel, SettingsTone.INFO)
                sec.isCommunityPlugin -> SettingsBadge("Plugin", SettingsTone.INFO)
                else -> null
            }
            SettingsSection(
                id = "remote_${remote.deviceId}_${sec.id}",
                title = sec.title,
                subtitle = sec.subtitle ?: "${remote.deviceName} · ${remote.platform.displayLabel}",
                iconKey = sec.iconKey,
                iconTint = parseTone(sec.iconTint),
                order = sec.order.takeIf { it != 0 } ?: pillarOrder,
                available = sec.available,
                unavailableReason = sec.unavailableReason,
                badge = resolvedBadge,
                pluginSlug = sec.pluginSlug,
                isCommunityPlugin = sec.isCommunityPlugin,
                groups = sec.groups.map { mapGroup(remote, it, onMutate) },
            )
        }
        return SettingsSchema(
            sections = sections,
            accountHeader = SettingsAccountHeader(
                displayName = remote.deviceName,
                subtitle = "${remote.platform.displayLabel} · Remote live settings (r${remote.revision})",
                deviceLabel = remote.transport ?: "ha_ws",
                initials = remote.deviceName.take(2).uppercase(),
                badge = SettingsBadge("LIVE", SettingsTone.SUCCESS),
            ),
            deviceSwitcher = deviceSwitcher,
        )
    }

    private fun mapGroup(
        remote: RemoteSettingsSchema,
        group: RemoteSettingsGroup,
        onMutate: (RemoteSettingsMutationRequest) -> Unit,
    ): SettingsCardGroup = SettingsCardGroup(
        id = group.id,
        title = group.title,
        entries = group.entries.map { mapEntry(remote, it, onMutate) },
    )

    private fun mapEntry(
        remote: RemoteSettingsSchema,
        entry: RemoteSettingsEntry,
        onMutate: (RemoteSettingsMutationRequest) -> Unit,
    ): SettingsEntry {
        val summaryWithHint = buildSummary(remote.deviceName, entry)
        return when (entry.kind) {
            RemoteSettingsEntryKind.TOGGLE -> SettingsEntry.Toggle(
                id = entry.id,
                title = entry.title,
                summary = summaryWithHint,
                iconKey = entry.iconKey,
                iconTint = parseTone(entry.iconTint),
                checked = entry.checked ?: false,
                enabled = entry.available,
                available = entry.available,
                unavailableReason = entry.unavailableReason,
                onCheckedChange = { checked ->
                    onMutate(
                        RemoteSettingsMutationRequest(
                            requestId = UUID.randomUUID().toString(),
                            targetDeviceId = remote.deviceId,
                            entryId = entry.id,
                            kind = entry.kind,
                            boolValue = checked,
                        ),
                    )
                },
            )
            RemoteSettingsEntryKind.SINGLE_CHOICE -> SettingsEntry.SingleChoice(
                id = entry.id,
                title = entry.title,
                summary = summaryWithHint,
                iconKey = entry.iconKey,
                iconTint = parseTone(entry.iconTint),
                selectedId = entry.selectedId.orEmpty(),
                options = entry.options.map { SettingsChoiceOption(it.id, it.label, it.subtitle) },
                available = entry.available,
                unavailableReason = entry.unavailableReason,
                onSelect = { selected ->
                    onMutate(
                        RemoteSettingsMutationRequest(
                            requestId = UUID.randomUUID().toString(),
                            targetDeviceId = remote.deviceId,
                            entryId = entry.id,
                            kind = entry.kind,
                            stringValue = selected,
                        ),
                    )
                },
            )
            RemoteSettingsEntryKind.SLIDER -> {
                val min = entry.min ?: 0f
                val max = entry.max ?: 100f
                val unit = entry.unit.orEmpty()
                SettingsEntry.SliderStep(
                    id = entry.id,
                    title = entry.title,
                    summary = summaryWithHint,
                    iconKey = entry.iconKey,
                    iconTint = parseTone(entry.iconTint),
                    value = (entry.value ?: min).coerceIn(min, max),
                    valueRange = min..max,
                    steps = entry.steps ?: 0,
                    valueFormatter = { v -> if (unit == "%") "${v.toInt()}%" else "${"%.1f".format(v)}$unit" },
                    available = entry.available,
                    unavailableReason = entry.unavailableReason,
                    onValueChange = { nextVal ->
                        onMutate(
                            RemoteSettingsMutationRequest(
                                requestId = UUID.randomUUID().toString(),
                                targetDeviceId = remote.deviceId,
                                entryId = entry.id,
                                kind = entry.kind,
                                floatValue = nextVal,
                            ),
                        )
                    },
                )
            }
            RemoteSettingsEntryKind.OS_ACTION -> SettingsEntry.OsSystemEntry(
                id = entry.id,
                title = entry.title,
                summary = summaryWithHint,
                iconKey = entry.iconKey,
                iconTint = if (entry.destructive) SettingsTone.ERROR else parseTone(entry.iconTint),
                osAction = SettingsOsAction.CUSTOM,
                available = entry.available,
                unavailableReason = entry.unavailableReason,
                onOpen = {
                    onMutate(
                        RemoteSettingsMutationRequest(
                            requestId = UUID.randomUUID().toString(),
                            targetDeviceId = remote.deviceId,
                            entryId = entry.id,
                            kind = entry.kind,
                        ),
                    )
                },
            )
            RemoteSettingsEntryKind.ACTION -> SettingsEntry.Action(
                id = entry.id,
                title = entry.title,
                summary = summaryWithHint,
                iconKey = entry.iconKey,
                iconTint = if (entry.destructive) SettingsTone.ERROR else parseTone(entry.iconTint),
                badge = if (entry.opensOnTargetDevice) SettingsBadge("On ${remote.deviceName}", SettingsTone.INFO) else null,
                destructive = entry.destructive,
                available = entry.available,
                unavailableReason = entry.unavailableReason,
                onClick = {
                    onMutate(
                        RemoteSettingsMutationRequest(
                            requestId = UUID.randomUUID().toString(),
                            targetDeviceId = remote.deviceId,
                            entryId = entry.id,
                            kind = entry.kind,
                        ),
                    )
                },
            )
            RemoteSettingsEntryKind.STATUS_PILL -> SettingsEntry.StatusPill(
                id = entry.id,
                title = entry.title,
                summary = summaryWithHint,
                statusLabel = entry.statusLabel ?: "OK",
                tone = parseTone(entry.tone ?: entry.iconTint),
                iconKey = entry.iconKey,
                available = entry.available,
                unavailableReason = entry.unavailableReason,
            )
            RemoteSettingsEntryKind.TEXT_INPUT -> SettingsEntry.TextInput(
                id = entry.id,
                title = entry.title,
                summary = summaryWithHint,
                iconKey = entry.iconKey,
                iconTint = parseTone(entry.iconTint),
                value = entry.textValue.orEmpty(),
                available = entry.available,
                unavailableReason = entry.unavailableReason,
                onValueChange = { nextVal ->
                    onMutate(
                        RemoteSettingsMutationRequest(
                            requestId = UUID.randomUUID().toString(),
                            targetDeviceId = remote.deviceId,
                            entryId = entry.id,
                            kind = entry.kind,
                            stringValue = nextVal,
                        ),
                    )
                },
            )
            RemoteSettingsEntryKind.SECRET_INPUT -> SettingsEntry.SecretInput(
                id = entry.id,
                title = entry.title,
                summary = summaryWithHint,
                iconKey = entry.iconKey,
                iconTint = parseTone(entry.iconTint),
                isConfigured = !entry.textValue.isNullOrBlank(),
                maskedHint = entry.textValue?.takeIf { it.isNotBlank() }?.let { "Configured" },
                available = entry.available,
                unavailableReason = entry.unavailableReason,
                onSecretChange = { secret ->
                    onMutate(
                        RemoteSettingsMutationRequest(
                            requestId = UUID.randomUUID().toString(),
                            targetDeviceId = remote.deviceId,
                            entryId = entry.id,
                            kind = entry.kind,
                            stringValue = secret,
                        ),
                    )
                },
                onClear = {
                    onMutate(
                        RemoteSettingsMutationRequest(
                            requestId = UUID.randomUUID().toString(),
                            targetDeviceId = remote.deviceId,
                            entryId = entry.id,
                            kind = entry.kind,
                            stringValue = "",
                        ),
                    )
                },
            )
            RemoteSettingsEntryKind.LIST_INPUT -> SettingsEntry.ListInput(
                id = entry.id,
                title = entry.title,
                summary = summaryWithHint,
                iconKey = entry.iconKey,
                iconTint = parseTone(entry.iconTint),
                values = entry.textValue.orEmpty()
                    .split(',')
                    .map { it.trim() }
                    .filter { it.isNotEmpty() },
                available = entry.available,
                unavailableReason = entry.unavailableReason,
                onValuesChange = { nextList ->
                    onMutate(
                        RemoteSettingsMutationRequest(
                            requestId = UUID.randomUUID().toString(),
                            targetDeviceId = remote.deviceId,
                            entryId = entry.id,
                            kind = entry.kind,
                            stringValue = nextList.joinToString(","),
                        ),
                    )
                },
            )
            RemoteSettingsEntryKind.SUB_PAGE -> SettingsEntry.SubPage(
                id = entry.id,
                title = entry.title,
                summary = summaryWithHint,
                iconKey = entry.iconKey,
                iconTint = parseTone(entry.iconTint),
                groups = entry.groups.map { mapGroup(remote, it, onMutate) },
                available = entry.available,
                unavailableReason = entry.unavailableReason,
            )
        }
    }

    internal fun buildSummary(deviceName: String, entry: RemoteSettingsEntry): String? {
        val base = entry.summary?.takeIf { it.isNotBlank() }
        if (!entry.opensOnTargetDevice) return base
        val hint = "Opens on $deviceName"
        return if (base != null) "$base · $hint" else hint
    }

    fun parseTone(raw: String?): SettingsTone =
        SettingsTone.entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) } ?: SettingsTone.DEFAULT
}

@Composable
fun RemoteConfirmationDialog(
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
            ) {
                Text(stringResource(R.string.settings_remote_confirm))
            }
        },
        dismissButton = {
            OutlinedButton(onClick = onDismiss) {
                Text(stringResource(R.string.settings_remote_cancel))
            }
        },
    )
}
