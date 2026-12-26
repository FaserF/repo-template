// SPDX-License-Identifier: MIT
package de.faserf.mesh

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Reactive session hub for Unified Device Mesh, Spotify-Connect clone,
 * Live Activities ("Continue here"), Universal Clipboard, and Together Mode.
 *
 * Guarantees:
 * - Optimistic Connect playback updates with automatic rollback on failure.
 * - Local playback pause callback invoked ONLY after receiver returns [MeshHandoffAck] with `ok == true`.
 * - Bounded (20) deduplicated clipboard history.
 * - Drift threshold constant (450 ms) for Together Mode sync snap.
 */
class DeviceMeshSessionManager(
    private val localDeviceId: String,
    private val localDeviceName: String,
    private val localPlatform: MeshPlatform,
    private val transport: DeviceMeshTransport,
    private val scope: CoroutineScope,
) {
    private val _devices = MutableStateFlow<List<MeshDevice>>(emptyList())
    val devices: StateFlow<List<MeshDevice>> = _devices.asStateFlow()

    private val _activeConnectTargetId = MutableStateFlow<String?>(null)
    val activeConnectTargetId: StateFlow<String?> = _activeConnectTargetId.asStateFlow()

    private val _overridePlayback = MutableStateFlow<MeshPlaybackState?>(null)

    private val _clipboardHistory = MutableStateFlow<List<MeshClipboardItem>>(emptyList())
    val clipboardHistory: StateFlow<List<MeshClipboardItem>> = _clipboardHistory.asStateFlow()

    private val _togetherRoom = MutableStateFlow<MeshTogetherRoom?>(null)
    val togetherRoom: StateFlow<MeshTogetherRoom?> = _togetherRoom.asStateFlow()

    private val _lastStatusMessage = MutableStateFlow<String?>(null)
    val lastStatusMessage: StateFlow<String?> = _lastStatusMessage.asStateFlow()

    val liveActivities: StateFlow<List<MeshDevice>> = combine(_devices) { (list) ->
        list.filter { !it.isLocal && it.online && it.activeActivity != null }
    }.stateIn(scope, SharingStarted.Eagerly, emptyList())

    val activePlayback: StateFlow<MeshPlaybackState?> = combine(
        _devices,
        _activeConnectTargetId,
        _overridePlayback,
    ) { list, targetId, override ->
        if (override != null) return@combine override
        val dev = list.firstOrNull { it.deviceId == targetId }
            ?: list.firstOrNull { it.online && it.activeActivity?.playback?.isPlaying == true }
            ?: list.firstOrNull { it.online && it.activeActivity?.playback != null }
        dev?.activeActivity?.playback
    }.stateIn(scope, SharingStarted.Eagerly, null)

    init {
        scope.launch {
            transport.observeEvents().collect(::handleEvent)
        }
    }

    fun companionUrlFor(deviceId: String): String? =
        _devices.value.firstOrNull { it.deviceId == deviceId }?.companionUrl

    suspend fun refreshFleet(): Result<MeshFleetSnapshot> =
        transport.fetchFleetState().onSuccess { snap ->
            val tagged = snap.devices.map { d ->
                d.copy(isLocal = d.isLocal || d.deviceId == localDeviceId)
            }
            val hasLocal = tagged.any { it.isLocal }
            val merged = if (hasLocal) {
                tagged
            } else {
                listOf(
                    MeshDevice(
                        deviceId = localDeviceId,
                        name = localDeviceName,
                        platform = localPlatform,
                        online = true,
                        isLocal = true,
                    ),
                ) + tagged
            }
            _devices.value = sortMeshDevices(merged)
            if (snap.clipboard.isNotEmpty()) {
                _clipboardHistory.value = dedupClipboard(snap.clipboard)
            }
            val activeRoom = _togetherRoom.value?.roomId
            if (activeRoom != null) {
                snap.togetherRooms.firstOrNull { it.roomId == activeRoom }?.let { _togetherRoom.value = it }
            }
        }

    suspend fun reportLocalActivity(activity: MeshActivityState): Result<Unit> {
        _devices.update { list ->
            val updated = list.map { d ->
                if (d.deviceId == localDeviceId || d.isLocal) d.copy(activeActivity = activity, online = true) else d
            }
            sortMeshDevices(updated)
        }
        return transport.reportActivity(activity)
    }

    fun selectConnectTarget(deviceId: String?) {
        _activeConnectTargetId.value = deviceId
        _overridePlayback.value = null
    }

    suspend fun sendConnectCommand(command: MeshConnectCommand): Result<MeshHandoffAck> {
        val enriched = command.copy(sourceDeviceId = command.sourceDeviceId ?: localDeviceId)
        val previous = activePlayback.value
        val optimistic = previous?.let { applyOptimistic(it, enriched) }
        if (optimistic != null) _overridePlayback.value = optimistic

        return transport.sendConnectCommand(enriched).fold(
            onSuccess = { ack ->
                if (ack.ok) {
                    _overridePlayback.value = ack.activePlayback
                    ack.activePlayback?.let { pb -> updateDevicePlayback(enriched.targetDeviceId, pb) }
                    Result.success(ack)
                } else {
                    _overridePlayback.value = null
                    _lastStatusMessage.value = ack.message.ifBlank { "Command rejected" }
                    Result.failure(IllegalStateException(ack.message.ifBlank { "Command rejected" }))
                }
            },
            onFailure = { err ->
                _overridePlayback.value = null
                _lastStatusMessage.value = err.message ?: "Remote control failed"
                Result.failure(err)
            },
        )
    }

    suspend fun transferPlayback(
        targetDeviceId: String,
        envelope: MeshHandoffEnvelope,
        onPauseLocalSource: () -> Unit = {},
    ): Result<MeshHandoffAck> = dispatchHandoff(
        envelope = envelope.copy(
            sourceDeviceId = envelope.sourceDeviceId ?: localDeviceId,
            targetDeviceId = targetDeviceId,
            autoExecute = true,
            pauseSourceOnAck = true,
        ),
        onPauseLocalSource = onPauseLocalSource,
    ).onSuccess { ack ->
        if (ack.ok) {
            _activeConnectTargetId.value = targetDeviceId
            ack.activePlayback?.let { updateDevicePlayback(targetDeviceId, it) }
        }
    }

    suspend fun dispatchHandoff(
        envelope: MeshHandoffEnvelope,
        onPauseLocalSource: () -> Unit = {},
    ): Result<MeshHandoffAck> {
        val enriched = envelope.copy(sourceDeviceId = envelope.sourceDeviceId ?: localDeviceId)
        return transport.dispatchHandoff(enriched).onSuccess { ack ->
            if (ack.ok && enriched.pauseSourceOnAck) {
                onPauseLocalSource()
            }
            _lastStatusMessage.value = ack.message.ifBlank {
                if (ack.ok) "Handed off to ${enriched.targetDeviceId}" else "Handoff rejected"
            }
        }.onFailure { err ->
            _lastStatusMessage.value = err.message ?: "Handoff failed"
        }
    }

    suspend fun pullFromDevice(sourceDeviceId: String): Result<MeshHandoffEnvelope?> =
        transport.pullFromDevice(sourceDeviceId)

    suspend fun pushClipboard(text: String, mimeType: String = "text/plain"): Result<Unit> {
        val clean = text.trim()
        if (clean.isEmpty()) return Result.success(Unit)
        val item = MeshClipboardItem(
            text = clean,
            mimeType = mimeType,
            sourceDeviceId = localDeviceId,
            sourceDeviceName = localDeviceName,
        )
        _clipboardHistory.update { cur -> dedupClipboard(listOf(item) + cur) }
        return transport.pushClipboard(item)
    }

    suspend fun togetherAction(action: String, room: MeshTogetherRoom): Result<MeshTogetherRoom?> =
        transport.togetherAction(action, room).onSuccess { updated ->
            _togetherRoom.value = if (action.equals("leave", ignoreCase = true)) null else updated
        }

    fun applyRemoteEvent(event: MeshEvent) = handleEvent(event)

    private fun handleEvent(event: MeshEvent) {
        when (event) {
            is MeshEvent.FleetChanged -> {
                _devices.value = sortMeshDevices(
                    event.devices.map { d -> d.copy(isLocal = d.isLocal || d.deviceId == localDeviceId) },
                )
            }
            is MeshEvent.ActivityUpdated -> {
                _devices.update { list ->
                    val exists = list.any { it.deviceId == event.deviceId }
                    val updated = if (exists) {
                        list.map { d ->
                            if (d.deviceId == event.deviceId) d.copy(online = true, activeActivity = event.activity) else d
                        }
                    } else {
                        list
                    }
                    sortMeshDevices(updated)
                }
                if (event.deviceId == _activeConnectTargetId.value) {
                    _overridePlayback.value = null
                }
            }
            is MeshEvent.ClipboardUpdated -> {
                _clipboardHistory.update { cur -> dedupClipboard(listOf(event.item) + cur) }
            }
            is MeshEvent.TogetherUpdated -> {
                _togetherRoom.value = event.room
            }
        }
    }

    private fun updateDevicePlayback(deviceId: String, playback: MeshPlaybackState) {
        _devices.update { list ->
            list.map { d ->
                if (d.deviceId == deviceId) {
                    val act = d.activeActivity?.copy(playback = playback, title = playback.title)
                        ?: MeshActivityState(
                            appId = "music_hub",
                            kind = MeshHandoffKind.MUSIC_AUDIO,
                            title = playback.title,
                            subtitle = playback.artist,
                            playback = playback,
                        )
                    d.copy(online = true, activeActivity = act)
                } else {
                    d
                }
            }
        }
    }

    private fun applyOptimistic(state: MeshPlaybackState, cmd: MeshConnectCommand): MeshPlaybackState =
        when (cmd.action) {
            MeshConnectAction.PLAY -> state.copy(isPlaying = true)
            MeshConnectAction.PAUSE -> state.copy(isPlaying = false)
            MeshConnectAction.TOGGLE -> state.copy(isPlaying = !state.isPlaying)
            MeshConnectAction.STOP -> state.copy(isPlaying = false, positionMs = 0L)
            MeshConnectAction.SEEK -> state.copy(positionMs = (cmd.numberValue?.toLong() ?: state.positionMs).coerceAtLeast(0L))
            MeshConnectAction.VOLUME -> state.copy(volume = cmd.numberValue?.toFloat()?.coerceIn(0f, 1f) ?: state.volume)
            MeshConnectAction.MUTE -> state.copy(muted = cmd.boolValue ?: !state.muted)
            MeshConnectAction.SHUFFLE -> state.copy(shuffle = cmd.boolValue ?: !state.shuffle)
            MeshConnectAction.REPEAT -> state.copy(repeatMode = cmd.stringValue ?: state.repeatMode)
            MeshConnectAction.AUDIO_ONLY -> state.copy(audioOnly = cmd.boolValue ?: !state.audioOnly)
            MeshConnectAction.QUEUE_ADD -> cmd.queueTrack?.let { state.copy(queue = state.queue + it) } ?: state
            MeshConnectAction.QUEUE_REMOVE -> {
                val idx = cmd.fromIndex ?: return state
                if (idx !in state.queue.indices) state else state.copy(queue = state.queue.toMutableList().apply { removeAt(idx) })
            }
            MeshConnectAction.QUEUE_REORDER -> {
                val from = cmd.fromIndex ?: return state
                val to = cmd.toIndex ?: return state
                if (from !in state.queue.indices || to !in state.queue.indices) return state
                val list = state.queue.toMutableList()
                val item = list.removeAt(from)
                list.add(to, item)
                state.copy(queue = list)
            }
            MeshConnectAction.QUEUE_JUMP -> {
                val idx = cmd.fromIndex ?: return state
                val track = state.queue.getOrNull(idx) ?: return state
                state.copy(queueIndex = idx, trackId = track.id, title = track.title, artist = track.artist, isPlaying = true, positionMs = 0L)
            }
            MeshConnectAction.NEXT,
            MeshConnectAction.PREVIOUS,
            MeshConnectAction.TRANSFER,
            -> state
        }

    private fun dedupClipboard(items: List<MeshClipboardItem>): List<MeshClipboardItem> {
        val seen = LinkedHashSet<String>()
        return items.filter { seen.add(it.text) }.take(MAX_CLIPBOARD_ITEMS)
    }

    companion object {
        const val MAX_CLIPBOARD_ITEMS = 20
        const val TOGETHER_DRIFT_SNAP_MS = 450L

        /** Computes drift between authoritative room position and local player; > 450ms should snap. */
        fun computeTogetherDriftMs(
            room: MeshTogetherRoom,
            localPositionMs: Long,
            nowEpochMs: Long = System.currentTimeMillis(),
        ): Long {
            val expectedMs = if (room.isPlaying) {
                room.positionMs + (nowEpochMs - room.serverTimestampMs).coerceAtLeast(0L)
            } else {
                room.positionMs
            }
            return expectedMs - localPositionMs
        }

        fun shouldSnapTogether(driftMs: Long): Boolean = kotlin.math.abs(driftMs) > TOGETHER_DRIFT_SNAP_MS
    }
}
