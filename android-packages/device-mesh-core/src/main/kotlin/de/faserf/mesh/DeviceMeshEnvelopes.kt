// SPDX-License-Identifier: MIT
package de.faserf.mesh

import de.faserf.network.optBoolOrNull
import de.faserf.network.optDoubleOrNull
import de.faserf.network.optIntOrNull
import de.faserf.network.optLongOrNull
import de.faserf.network.optStringOrNull
import de.faserf.network.toObjectList
import de.faserf.network.toStringList
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

data class MeshConnectCommand(
    val requestId: String = UUID.randomUUID().toString(),
    val sourceDeviceId: String? = null,
    val targetDeviceId: String,
    val action: MeshConnectAction,
    val boolValue: Boolean? = null,
    val numberValue: Double? = null,
    val stringValue: String? = null,
    val queueTrack: MeshQueueTrack? = null,
    val fromIndex: Int? = null,
    val toIndex: Int? = null,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("requestId", requestId)
        sourceDeviceId?.let { put("sourceDeviceId", it) }
        put("targetDeviceId", targetDeviceId)
        put("action", action.wireId)
        boolValue?.let { put("boolValue", it) }
        numberValue?.let { put("numberValue", it) }
        stringValue?.let { put("stringValue", it) }
        queueTrack?.let { put("queueTrack", it.toJson()) }
        fromIndex?.let { put("fromIndex", it) }
        toIndex?.let { put("toIndex", it) }
    }

    companion object {
        fun fromJson(json: JSONObject): MeshConnectCommand = MeshConnectCommand(
            requestId = json.optString("requestId", UUID.randomUUID().toString()),
            sourceDeviceId = json.optStringOrNull("sourceDeviceId"),
            targetDeviceId = json.optString("targetDeviceId", json.optString("target_id")),
            action = MeshConnectAction.fromWire(json.optStringOrNull("action") ?: json.optStringOrNull("command")),
            boolValue = json.optBoolOrNull("boolValue"),
            numberValue = json.optDoubleOrNull("numberValue") ?: json.optDoubleOrNull("value"),
            stringValue = json.optStringOrNull("stringValue"),
            queueTrack = json.optJSONObject("queueTrack")?.let(MeshQueueTrack::fromJson),
            fromIndex = json.optIntOrNull("fromIndex"),
            toIndex = json.optIntOrNull("toIndex"),
        )
    }
}

data class MeshHandoffEnvelope(
    val handoffId: String = UUID.randomUUID().toString(),
    val sourceDeviceId: String? = null,
    val targetDeviceId: String,
    val kind: MeshHandoffKind,
    val title: String,
    val subtitle: String? = null,
    val artworkUrl: String? = null,
    val streamUrl: String? = null,
    val itemId: String? = null,
    val videoId: String? = null,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val isPlaying: Boolean = true,
    val audioStreamIndex: Int? = null,
    val subtitleStreamIndex: Int? = null,
    val queue: List<MeshQueueTrack> = emptyList(),
    val queueIndex: Int = 0,
    val shuffle: Boolean = false,
    val repeatMode: String = "off",
    val provider: String? = null,
    val virtualAppId: String? = null,
    val virtualAppRoute: String? = null,
    val virtualAppStateJson: String? = null,
    val webUrl: String? = null,
    val clipboardText: String? = null,
    val fileName: String? = null,
    val fileMimeType: String? = null,
    val fileUrl: String? = null,
    val fileBase64: String? = null,
    val togetherRoomId: String? = null,
    val autoExecute: Boolean = true,
    val pauseSourceOnAck: Boolean = true,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("handoffId", handoffId)
        sourceDeviceId?.let { put("sourceDeviceId", it) }
        put("targetDeviceId", targetDeviceId)
        put("kind", kind.wireId)
        put("title", title)
        subtitle?.let { put("subtitle", it) }
        artworkUrl?.let { put("artworkUrl", it) }
        streamUrl?.let { put("streamUrl", it) }
        itemId?.let { put("itemId", it) }
        videoId?.let { put("videoId", it) }
        put("positionMs", positionMs.coerceAtLeast(0L))
        put("durationMs", durationMs.coerceAtLeast(0L))
        put("isPlaying", isPlaying)
        audioStreamIndex?.let { put("audioStreamIndex", it) }
        subtitleStreamIndex?.let { put("subtitleStreamIndex", it) }
        put("queue", JSONArray().apply { queue.forEach { put(it.toJson()) } })
        put("queueIndex", queueIndex.coerceAtLeast(0))
        put("shuffle", shuffle)
        put("repeatMode", repeatMode.ifBlank { "off" })
        provider?.let { put("provider", it) }
        virtualAppId?.let { put("virtualAppId", it) }
        virtualAppRoute?.let { put("virtualAppRoute", it) }
        virtualAppStateJson?.let { put("virtualAppStateJson", it) }
        webUrl?.let { put("webUrl", it) }
        clipboardText?.let { put("clipboardText", it) }
        fileName?.let { put("fileName", it) }
        fileMimeType?.let { put("fileMimeType", it) }
        fileUrl?.let { put("fileUrl", it) }
        fileBase64?.let { put("fileBase64", it) }
        togetherRoomId?.let { put("togetherRoomId", it) }
        put("autoExecute", autoExecute)
        put("pauseSourceOnAck", pauseSourceOnAck)
    }

    companion object {
        fun fromJson(json: JSONObject): MeshHandoffEnvelope = MeshHandoffEnvelope(
            handoffId = json.optString("handoffId", json.optString("handoff_id", UUID.randomUUID().toString())),
            sourceDeviceId = json.optStringOrNull("sourceDeviceId") ?: json.optStringOrNull("source_device_id"),
            targetDeviceId = json.optString("targetDeviceId", json.optString("target_device_id")),
            kind = MeshHandoffKind.fromWire(json.optStringOrNull("kind")),
            title = json.optString("title"),
            subtitle = json.optStringOrNull("subtitle"),
            artworkUrl = json.optStringOrNull("artworkUrl") ?: json.optStringOrNull("artwork_url"),
            streamUrl = json.optStringOrNull("streamUrl") ?: json.optStringOrNull("stream_url"),
            itemId = json.optStringOrNull("itemId") ?: json.optStringOrNull("item_id"),
            videoId = json.optStringOrNull("videoId") ?: json.optStringOrNull("video_id"),
            positionMs = json.optLongOrNull("positionMs") ?: json.optLong("position_ms", 0L),
            durationMs = json.optLongOrNull("durationMs") ?: json.optLong("duration_ms", 0L),
            isPlaying = json.optBoolean("isPlaying", json.optBoolean("is_playing", true)),
            audioStreamIndex = json.optIntOrNull("audioStreamIndex") ?: json.optIntOrNull("audio_stream_index"),
            subtitleStreamIndex = json.optIntOrNull("subtitleStreamIndex") ?: json.optIntOrNull("subtitle_stream_index"),
            queue = json.optJSONArray("queue")?.toObjectList()?.map(MeshQueueTrack::fromJson).orEmpty(),
            queueIndex = json.optInt("queueIndex", json.optInt("queue_index", 0)).coerceAtLeast(0),
            shuffle = json.optBoolean("shuffle", false),
            repeatMode = json.optString("repeatMode", json.optString("repeat_mode", "off")),
            provider = json.optStringOrNull("provider"),
            virtualAppId = json.optStringOrNull("virtualAppId") ?: json.optStringOrNull("virtual_app_id"),
            virtualAppRoute = json.optStringOrNull("virtualAppRoute") ?: json.optStringOrNull("virtual_app_route"),
            virtualAppStateJson = json.optStringOrNull("virtualAppStateJson") ?: json.optStringOrNull("virtual_app_state_json"),
            webUrl = json.optStringOrNull("webUrl") ?: json.optStringOrNull("web_url"),
            clipboardText = json.optStringOrNull("clipboardText") ?: json.optStringOrNull("clipboard_text"),
            fileName = json.optStringOrNull("fileName") ?: json.optStringOrNull("file_name"),
            fileMimeType = json.optStringOrNull("fileMimeType") ?: json.optStringOrNull("file_mime_type"),
            fileUrl = json.optStringOrNull("fileUrl") ?: json.optStringOrNull("file_url"),
            fileBase64 = json.optStringOrNull("fileBase64") ?: json.optStringOrNull("file_base64"),
            togetherRoomId = json.optStringOrNull("togetherRoomId") ?: json.optStringOrNull("together_room_id"),
            autoExecute = json.optBoolean("autoExecute", true),
            pauseSourceOnAck = json.optBoolean("pauseSourceOnAck", true),
        )
    }
}

data class MeshHandoffAck(
    val handoffId: String,
    val targetDeviceId: String,
    val ok: Boolean,
    val message: String = "",
    val transport: String? = null,
    val activePlayback: MeshPlaybackState? = null,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("handoffId", handoffId)
        put("targetDeviceId", targetDeviceId)
        put("ok", ok)
        put("message", message)
        transport?.let { put("transport", it) }
        activePlayback?.let { put("activePlayback", it.toJson()) }
    }

    companion object {
        fun fromJson(json: JSONObject): MeshHandoffAck = MeshHandoffAck(
            handoffId = json.optString("handoffId", json.optString("handoff_id")),
            targetDeviceId = json.optString("targetDeviceId", json.optString("target_device_id")),
            ok = json.optBoolean("ok", false),
            message = json.optString("message"),
            transport = json.optStringOrNull("transport"),
            activePlayback = json.optJSONObject("activePlayback")?.let(MeshPlaybackState::fromJson),
        )
    }
}

data class MeshClipboardItem(
    val id: String = UUID.randomUUID().toString(),
    val text: String,
    val mimeType: String = "text/plain",
    val sourceDeviceId: String,
    val sourceDeviceName: String? = null,
    val updatedAtEpochMs: Long = System.currentTimeMillis(),
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("text", text)
        put("mimeType", mimeType)
        put("sourceDeviceId", sourceDeviceId)
        sourceDeviceName?.let { put("sourceDeviceName", it) }
        put("updatedAtEpochMs", updatedAtEpochMs)
    }

    companion object {
        fun fromJson(json: JSONObject): MeshClipboardItem = MeshClipboardItem(
            id = json.optString("id", UUID.randomUUID().toString()),
            text = json.optString("text"),
            mimeType = json.optString("mimeType", "text/plain"),
            sourceDeviceId = json.optString("sourceDeviceId", json.optString("source_device_id")),
            sourceDeviceName = json.optStringOrNull("sourceDeviceName") ?: json.optStringOrNull("source_device_name"),
            updatedAtEpochMs = json.optLongOrNull("updatedAtEpochMs") ?: System.currentTimeMillis(),
        )
    }
}

data class MeshTogetherRoom(
    val roomId: String,
    val hostDeviceId: String,
    val kind: String,
    val itemId: String,
    val title: String = "",
    val positionMs: Long = 0L,
    val isPlaying: Boolean = true,
    val participants: List<String> = emptyList(),
    val serverTimestampMs: Long = System.currentTimeMillis(),
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("roomId", roomId)
        put("hostDeviceId", hostDeviceId)
        put("kind", kind)
        put("itemId", itemId)
        put("title", title)
        put("positionMs", positionMs.coerceAtLeast(0L))
        put("isPlaying", isPlaying)
        put("participants", JSONArray(participants))
        put("serverTimestampMs", serverTimestampMs)
    }

    companion object {
        fun fromJson(json: JSONObject): MeshTogetherRoom = MeshTogetherRoom(
            roomId = json.optString("roomId", json.optString("room_id")),
            hostDeviceId = json.optString("hostDeviceId", json.optString("host_device_id")),
            kind = json.optString("kind", "music_audio"),
            itemId = json.optString("itemId", json.optString("item_id")),
            title = json.optString("title"),
            positionMs = json.optLongOrNull("positionMs") ?: json.optLong("position_ms", 0L),
            isPlaying = json.optBoolean("isPlaying", json.optBoolean("is_playing", true)),
            participants = json.optJSONArray("participants")?.toStringList().orEmpty(),
            serverTimestampMs = json.optLongOrNull("serverTimestampMs") ?: System.currentTimeMillis(),
        )
    }
}

data class MeshFleetSnapshot(
    val devices: List<MeshDevice> = emptyList(),
    val clipboard: List<MeshClipboardItem> = emptyList(),
    val togetherRooms: List<MeshTogetherRoom> = emptyList(),
)

sealed interface MeshEvent {
    data class ActivityUpdated(val deviceId: String, val activity: MeshActivityState) : MeshEvent
    data class ClipboardUpdated(val item: MeshClipboardItem) : MeshEvent
    data class TogetherUpdated(val room: MeshTogetherRoom?) : MeshEvent
    data class FleetChanged(val devices: List<MeshDevice>) : MeshEvent
}
