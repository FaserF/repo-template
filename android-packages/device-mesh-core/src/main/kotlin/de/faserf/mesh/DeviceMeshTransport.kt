// SPDX-License-Identifier: MIT
package de.faserf.mesh

import kotlinx.coroutines.flow.Flow

/**
 * Abstract transport backing [DeviceMeshSessionManager].
 * Implemented directly by the HA WebSocket client (universal backbone) or wrapped by [HybridDeviceMeshTransport].
 */
interface DeviceMeshTransport {
    suspend fun fetchFleetState(): Result<MeshFleetSnapshot>
    suspend fun reportActivity(activity: MeshActivityState): Result<Unit>
    suspend fun sendConnectCommand(command: MeshConnectCommand): Result<MeshHandoffAck>
    suspend fun dispatchHandoff(envelope: MeshHandoffEnvelope): Result<MeshHandoffAck>
    suspend fun pullFromDevice(sourceDeviceId: String): Result<MeshHandoffEnvelope?>
    suspend fun pushClipboard(item: MeshClipboardItem): Result<Unit>
    suspend fun togetherAction(action: String, room: MeshTogetherRoom): Result<MeshTogetherRoom?>
    fun observeEvents(): Flow<MeshEvent>
}

/**
 * Hybrid Mesh transport: tries direct LAN/Tailscale Companion v2 HTTP when a target exposes
 * [MeshDevice.companionUrl], and falls back seamlessly to the HA WebSocket Hub relay.
 */
class HybridDeviceMeshTransport(
    private val primaryWs: DeviceMeshTransport,
    private val companionClient: CompanionDeviceMeshClient = CompanionDeviceMeshClient(),
    private val companionUrlLookup: (deviceId: String) -> String? = { null },
    private val companionTokenLookup: (deviceId: String) -> String = { "" },
) : DeviceMeshTransport {

    override suspend fun fetchFleetState(): Result<MeshFleetSnapshot> = primaryWs.fetchFleetState()

    override suspend fun reportActivity(activity: MeshActivityState): Result<Unit> =
        primaryWs.reportActivity(activity)

    override suspend fun sendConnectCommand(command: MeshConnectCommand): Result<MeshHandoffAck> {
        val url = companionUrlLookup(command.targetDeviceId)
        if (!url.isNullOrBlank()) {
            val direct = companionClient.sendConnectCommand(url, companionTokenLookup(command.targetDeviceId), command)
            if (direct.isSuccess && direct.getOrNull()?.ok == true) return direct
        }
        return primaryWs.sendConnectCommand(command)
    }

    override suspend fun dispatchHandoff(envelope: MeshHandoffEnvelope): Result<MeshHandoffAck> {
        val url = companionUrlLookup(envelope.targetDeviceId)
        if (!url.isNullOrBlank()) {
            val direct = companionClient.dispatchHandoff(url, companionTokenLookup(envelope.targetDeviceId), envelope)
            if (direct.isSuccess && direct.getOrNull()?.ok == true) return direct
        }
        return primaryWs.dispatchHandoff(envelope)
    }

    override suspend fun pullFromDevice(sourceDeviceId: String): Result<MeshHandoffEnvelope?> =
        primaryWs.pullFromDevice(sourceDeviceId)

    override suspend fun pushClipboard(item: MeshClipboardItem): Result<Unit> =
        primaryWs.pushClipboard(item)

    override suspend fun togetherAction(action: String, room: MeshTogetherRoom): Result<MeshTogetherRoom?> =
        primaryWs.togetherAction(action, room)

    override fun observeEvents(): Flow<MeshEvent> = primaryWs.observeEvents()
}
