// SPDX-License-Identifier: MIT
package de.faserf.remotesettings

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID

data class PendingRemoteConfirmation(
    val request: RemoteSettingsMutationRequest,
    val title: String,
    val prompt: String,
    val deviceName: String,
)

data class RemoteSettingsUiState(
    val localDeviceId: String = "",
    val devices: List<RemoteDeviceDescriptor> = emptyList(),
    val selectedDeviceId: String = "",
    val activeRemoteSchema: RemoteSettingsSchema? = null,
    val loading: Boolean = false,
    val syncStatusLabel: String = "",
    val pendingConfirmation: PendingRemoteConfirmation? = null,
    val lastError: String? = null,
) {
    val isViewingRemote: Boolean
        get() = selectedDeviceId.isNotBlank() && selectedDeviceId != localDeviceId

    val selectedDevice: RemoteDeviceDescriptor?
        get() = devices.firstOrNull { it.deviceId == selectedDeviceId }
}

/**
 * Manages cross-device selection, optimistic live mutations with rollback,
 * destructive confirmation gating, and live push reconciliation.
 */
class RemoteSettingsSessionManager(
    private val localDeviceId: String,
    private val localDeviceName: String,
    private val localPlatform: RemoteDevicePlatform,
    private val transport: RemoteSettingsTransport,
    private val scope: CoroutineScope,
    private val onToast: (String) -> Unit = {},
) {
    private val _state = MutableStateFlow(
        RemoteSettingsUiState(
            localDeviceId = localDeviceId,
            selectedDeviceId = localDeviceId,
            devices = listOf(localDescriptor()),
        ),
    )
    val state: StateFlow<RemoteSettingsUiState> = _state.asStateFlow()

    private var updatesJob: Job? = null

    fun start() {
        if (updatesJob == null) {
            updatesJob = scope.launch {
                transport.observeUpdates().collect(::applyPushEvent)
            }
        }
        refreshDevices()
    }

    fun stop() {
        updatesJob?.cancel()
        updatesJob = null
    }

    fun refreshDevices() {
        scope.launch {
            val local = localDescriptor()
            transport.listDevices()
                .onSuccess { remoteList ->
                    val merged = mutableMapOf<String, RemoteDeviceDescriptor>()
                    merged[local.deviceId] = local
                    for (dev in remoteList) {
                        if (dev.deviceId.isBlank()) continue
                        if (dev.deviceId == local.deviceId) {
                            merged[dev.deviceId] = dev.copy(
                                isLocal = true,
                                online = true,
                                name = local.name.ifBlank { dev.name },
                                platform = local.platform,
                            )
                        } else {
                            merged[dev.deviceId] = dev.copy(isLocal = false)
                        }
                    }
                    _state.update { it.copy(devices = sortDevicesForSwitcher(merged.values.toList())) }
                }
                .onFailure {
                    _state.update { cur ->
                        if (cur.devices.isEmpty()) cur.copy(devices = listOf(local)) else cur
                    }
                }
        }
    }

    fun selectDevice(deviceId: String) {
        if (deviceId == _state.value.selectedDeviceId) return
        if (deviceId == localDeviceId) {
            _state.update {
                it.copy(
                    selectedDeviceId = localDeviceId,
                    activeRemoteSchema = null,
                    loading = false,
                    syncStatusLabel = "Local",
                    lastError = null,
                    pendingConfirmation = null,
                )
            }
            return
        }
        val target = _state.value.devices.firstOrNull { it.deviceId == deviceId }
        if (target != null && !target.online) {
            val msg = "${target.name} is offline"
            _state.update { it.copy(lastError = msg) }
            onToast(msg)
            return
        }
        _state.update {
            it.copy(
                selectedDeviceId = deviceId,
                activeRemoteSchema = null,
                loading = true,
                syncStatusLabel = "Connecting...",
                lastError = null,
                pendingConfirmation = null,
            )
        }
        scope.launch {
            transport.fetchSchema(deviceId)
                .onSuccess { schema ->
                    if (_state.value.selectedDeviceId == deviceId) {
                        _state.update {
                            it.copy(
                                activeRemoteSchema = schema,
                                loading = false,
                                syncStatusLabel = "Live · ${schema.transport ?: "ha_ws"}",
                                lastError = null,
                            )
                        }
                    }
                }
                .onFailure { err ->
                    val msg = "Failed to load settings: ${err.message ?: "unreachable"}"
                    if (_state.value.selectedDeviceId == deviceId) {
                        _state.update {
                            it.copy(
                                loading = false,
                                syncStatusLabel = "Unavailable",
                                lastError = msg,
                            )
                        }
                    }
                    onToast(msg)
                }
        }
    }

    fun requestMutation(request: RemoteSettingsMutationRequest) {
        val currentSchema = _state.value.activeRemoteSchema ?: return
        val entry = currentSchema.findEntry(request.entryId)
        if (entry != null && entry.requiresGate() && !request.confirmed) {
            _state.update {
                it.copy(
                    pendingConfirmation = PendingRemoteConfirmation(
                        request = request,
                        title = "Confirm ${entry.title}",
                        prompt = "Run '${entry.title}' on ${currentSchema.deviceName}?",
                        deviceName = currentSchema.deviceName,
                    ),
                )
            }
            return
        }
        executeMutation(request, currentSchema)
    }

    fun confirmPendingMutation() {
        val pending = _state.value.pendingConfirmation ?: return
        val currentSchema = _state.value.activeRemoteSchema ?: run {
            _state.update { it.copy(pendingConfirmation = null) }
            return
        }
        _state.update { it.copy(pendingConfirmation = null) }
        executeMutation(pending.request.copy(confirmed = true), currentSchema)
    }

    fun dismissPendingConfirmation() {
        _state.update { it.copy(pendingConfirmation = null) }
    }

    fun clearError() {
        _state.update { it.copy(lastError = null) }
    }

    private fun executeMutation(
        request: RemoteSettingsMutationRequest,
        previousSchema: RemoteSettingsSchema,
    ) {
        val reqWithId = if (request.requestId.isBlank()) {
            request.copy(requestId = UUID.randomUUID().toString(), callerDeviceId = localDeviceId)
        } else {
            request.copy(callerDeviceId = request.callerDeviceId ?: localDeviceId)
        }
        val optimisticSchema = applyOptimistic(previousSchema, reqWithId)
        _state.update {
            it.copy(
                activeRemoteSchema = optimisticSchema,
                syncStatusLabel = "Syncing...",
                lastError = null,
            )
        }
        scope.launch {
            transport.mutate(reqWithId)
                .onSuccess { resp ->
                    if (resp.requiresConfirmation && !reqWithId.confirmed) {
                        _state.update {
                            it.copy(
                                activeRemoteSchema = previousSchema,
                                syncStatusLabel = "Confirmation required",
                                pendingConfirmation = PendingRemoteConfirmation(
                                    request = reqWithId,
                                    title = "Confirm action",
                                    prompt = resp.confirmationPrompt
                                        ?: "Confirm action on ${previousSchema.deviceName}?",
                                    deviceName = previousSchema.deviceName,
                                ),
                            )
                        }
                        return@onSuccess
                    }
                    if (!resp.ok) {
                        val err = resp.error ?: "Mutation rejected"
                        rollback(previousSchema, err)
                        return@onSuccess
                    }
                    _state.update { cur ->
                        val nextSchema = when {
                            resp.updatedSchema != null -> resp.updatedSchema
                            resp.updatedEntry != null && cur.activeRemoteSchema != null ->
                                cur.activeRemoteSchema.mapEntry(resp.entryId) { resp.updatedEntry }
                                    .copy(revision = maxOf(cur.activeRemoteSchema.revision, resp.revision))
                            else -> cur.activeRemoteSchema?.copy(
                                revision = maxOf(cur.activeRemoteSchema.revision, resp.revision),
                            )
                        }
                        cur.copy(
                            activeRemoteSchema = nextSchema,
                            syncStatusLabel = "Live · r${nextSchema?.revision ?: resp.revision}",
                            lastError = null,
                        )
                    }
                }
                .onFailure { err ->
                    rollback(previousSchema, err.message ?: "Network error")
                }
        }
    }

    private fun rollback(previousSchema: RemoteSettingsSchema, reason: String) {
        val msg = "Reverted change: $reason"
        _state.update {
            it.copy(
                activeRemoteSchema = previousSchema,
                syncStatusLabel = "Rollback",
                lastError = msg,
            )
        }
        onToast(msg)
    }

    private fun applyOptimistic(
        schema: RemoteSettingsSchema,
        req: RemoteSettingsMutationRequest,
    ): RemoteSettingsSchema = schema.mapEntry(req.entryId) { entry ->
        when (req.kind) {
            RemoteSettingsEntryKind.TOGGLE -> req.boolValue?.let { entry.copy(checked = it) } ?: entry
            RemoteSettingsEntryKind.SINGLE_CHOICE -> req.stringValue?.let { entry.copy(selectedId = it) } ?: entry
            RemoteSettingsEntryKind.SLIDER -> req.floatValue?.let { entry.copy(value = it) } ?: entry
            RemoteSettingsEntryKind.TEXT_INPUT -> req.stringValue?.let { entry.copy(textValue = it) } ?: entry
            else -> entry
        }
    }

    private fun applyPushEvent(event: RemoteSettingsPushEvent) {
        val cur = _state.value
        if (event.deviceId != cur.selectedDeviceId) return
        val active = cur.activeRemoteSchema
        if (active != null && event.revision < active.revision) return
        val nextSchema = when {
            event.schema != null -> event.schema.copy(transport = event.schema.transport ?: active?.transport)
            active != null && event.changedEntries.isNotEmpty() -> {
                var updated = active.copy(revision = event.revision, updatedAtEpochMs = event.updatedAtEpochMs)
                for (entry in event.changedEntries) {
                    updated = updated.mapEntry(entry.id) { entry }
                }
                updated
            }
            else -> return
        }
        _state.update {
            it.copy(
                activeRemoteSchema = nextSchema,
                syncStatusLabel = "Live · r${nextSchema.revision}",
            )
        }
    }

    private fun localDescriptor(): RemoteDeviceDescriptor = RemoteDeviceDescriptor(
        deviceId = localDeviceId,
        name = localDeviceName,
        platform = localPlatform,
        online = true,
        isLocal = true,
    )
}
