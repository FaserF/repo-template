// SPDX-License-Identifier: MIT
package de.faserf.remotesettings

import kotlinx.coroutines.flow.Flow

/** Transport abstraction for discovering devices and syncing live remote settings. */
interface RemoteSettingsTransport {
    suspend fun listDevices(): Result<List<RemoteDeviceDescriptor>>
    suspend fun fetchSchema(deviceId: String): Result<RemoteSettingsSchema>
    suspend fun mutate(request: RemoteSettingsMutationRequest): Result<RemoteSettingsMutationResponse>
    fun observeUpdates(): Flow<RemoteSettingsPushEvent>
}

/**
 * Hybrid transport preferring direct Companion v2 LAN/Tailscale fast path when
 * a device exposes a `companionUrl` and paired token, with transparent fallback
 * to the Home Assistant WebSocket relay.
 */
class HybridRemoteSettingsTransport(
    private val haTransport: RemoteSettingsTransport,
    private val companionClient: CompanionRemoteSettingsClient = CompanionRemoteSettingsClient(),
    private val tokenProvider: (deviceId: String) -> String? = { null },
    private val cachedDeviceLookup: (deviceId: String) -> RemoteDeviceDescriptor? = { null },
) : RemoteSettingsTransport {
    @Volatile
    private var deviceCache: Map<String, RemoteDeviceDescriptor> = emptyMap()

    override suspend fun listDevices(): Result<List<RemoteDeviceDescriptor>> =
        haTransport.listDevices().onSuccess { list ->
            deviceCache = list.associateBy { it.deviceId }
        }

    override suspend fun fetchSchema(deviceId: String): Result<RemoteSettingsSchema> {
        val descriptor = deviceCache[deviceId] ?: cachedDeviceLookup(deviceId)
        val url = descriptor?.companionUrl?.takeIf { it.isNotBlank() }
        val token = tokenProvider(deviceId)?.takeIf { it.isNotBlank() }
        if (url != null && token != null) {
            val direct = companionClient.fetchSchema(url, token)
            if (direct.isSuccess) return direct
        }
        return haTransport.fetchSchema(deviceId).map { schema ->
            schema.copy(transport = schema.transport ?: TRANSPORT_HA_WS)
        }
    }

    override suspend fun mutate(request: RemoteSettingsMutationRequest): Result<RemoteSettingsMutationResponse> {
        val descriptor = deviceCache[request.targetDeviceId] ?: cachedDeviceLookup(request.targetDeviceId)
        val url = descriptor?.companionUrl?.takeIf { it.isNotBlank() }
        val token = tokenProvider(request.targetDeviceId)?.takeIf { it.isNotBlank() }
        if (url != null && token != null) {
            val direct = companionClient.mutate(url, token, request)
            if (direct.isSuccess) return direct
        }
        return haTransport.mutate(request)
    }

    override fun observeUpdates(): Flow<RemoteSettingsPushEvent> = haTransport.observeUpdates()

    companion object {
        const val TRANSPORT_HA_WS = "ha_ws"
    }
}
