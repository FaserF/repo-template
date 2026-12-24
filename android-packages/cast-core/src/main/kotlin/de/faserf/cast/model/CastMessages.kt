package de.faserf.cast.model

import org.json.JSONArray
import org.json.JSONObject

/** Encrypted bidirectional commands sent from a Cast sender to a receiver. */
sealed interface CastCommand {
    data class Load(val access: CastServerAccess, val item: CastItem) : CastCommand
    data object Play : CastCommand
    data object Pause : CastCommand
    data class Seek(val positionMs: Long) : CastCommand
    data object Stop : CastCommand
    data class SetRate(val rate: Float) : CastCommand
    data class SetVolume(val volume: Float, val muted: Boolean? = null) : CastCommand
    data class SelectAudioTrack(val trackIndex: Int, val trackId: String? = null) : CastCommand
    data class SelectSubtitleTrack(val trackIndex: Int?, val trackId: String? = null) : CastCommand
    data object QueueNext : CastCommand
    data object QueuePrev : CastCommand
    data class QueueJump(val index: Int) : CastCommand
    data class QueueReorder(val fromIndex: Int, val toIndex: Int) : CastCommand
    data class QueueRemove(val index: Int) : CastCommand
    data class QueueShuffle(val enabled: Boolean) : CastCommand
    data object RequestSnapshot : CastCommand
    data class RequestTransferOut(
        val requesterDeviceId: String,
        val requesterDeviceName: String,
    ) : CastCommand
    data class Disconnect(val reason: String? = null) : CastCommand
}

/** Encrypted bidirectional events sent from a Cast receiver to senders. */
sealed interface CastEvent {
    data class Welcome(
        val receiverId: String,
        val receiverName: String,
        val protocolVersion: Int,
        val capabilities: Set<String> = emptySet(),
    ) : CastEvent

    data class Snapshot(val snapshot: CastPlaybackSnapshot) : CastEvent

    data class Error(
        val code: String,
        val message: String,
        val recoverable: Boolean = true,
    ) : CastEvent

    data class Unpaired(val reason: String = "unpaired") : CastEvent

    data class QueueUpdated(
        val queueItems: List<CastQueueEntry>,
        val activeQueueIndex: Int,
        val shuffled: Boolean = false,
    ) : CastEvent

    data class TransferState(
        val payloadJson: String,
    ) : CastEvent

    data class LoadAck(
        val ok: Boolean,
        val code: String,
        val message: String,
        val itemType: String,
    ) : CastEvent
}

/** JSON codec for encrypted [CastCommand] and [CastEvent] payloads. */
object CastMessageCodec {
    fun encodeCommand(command: CastCommand): ByteArray {
        val json = when (command) {
            is CastCommand.Load -> JSONObject()
                .put("cmd", "load")
                .put("access", command.access.toJson())
                .put("item", command.item.toJson())
            CastCommand.Play -> JSONObject().put("cmd", "play")
            CastCommand.Pause -> JSONObject().put("cmd", "pause")
            is CastCommand.Seek -> JSONObject().put("cmd", "seek").put("positionMs", command.positionMs)
            CastCommand.Stop -> JSONObject().put("cmd", "stop")
            is CastCommand.SetRate -> JSONObject().put("cmd", "set_rate").put("rate", command.rate.toDouble())
            is CastCommand.SetVolume -> JSONObject().put("cmd", "set_volume")
                .put("volume", command.volume.toDouble())
                .apply { command.muted?.let { put("muted", it) } }
            is CastCommand.SelectAudioTrack -> JSONObject().put("cmd", "select_audio")
                .put("trackIndex", command.trackIndex)
                .apply { command.trackId?.let { put("trackId", it) } }
            is CastCommand.SelectSubtitleTrack -> JSONObject().put("cmd", "select_subtitle")
                .apply {
                    command.trackIndex?.let { put("trackIndex", it) }
                    command.trackId?.let { put("trackId", it) }
                }
            CastCommand.QueueNext -> JSONObject().put("cmd", "queue_next")
            CastCommand.QueuePrev -> JSONObject().put("cmd", "queue_prev")
            is CastCommand.QueueJump -> JSONObject().put("cmd", "queue_jump").put("index", command.index)
            is CastCommand.QueueReorder -> JSONObject().put("cmd", "queue_reorder")
                .put("fromIndex", command.fromIndex)
                .put("toIndex", command.toIndex)
            is CastCommand.QueueRemove -> JSONObject().put("cmd", "queue_remove").put("index", command.index)
            is CastCommand.QueueShuffle -> JSONObject().put("cmd", "queue_shuffle").put("enabled", command.enabled)
            CastCommand.RequestSnapshot -> JSONObject().put("cmd", "request_snapshot")
            is CastCommand.RequestTransferOut -> JSONObject().put("cmd", "request_transfer_out")
                .put("requesterDeviceId", command.requesterDeviceId)
                .put("requesterDeviceName", command.requesterDeviceName)
            is CastCommand.Disconnect -> JSONObject().put("cmd", "disconnect")
                .apply { command.reason?.let { put("reason", it) } }
        }
        return json.toString().toByteArray(Charsets.UTF_8)
    }

    fun decodeCommand(bytes: ByteArray): CastCommand {
        val json = JSONObject(bytes.toString(Charsets.UTF_8))
        return when (val cmd = json.getString("cmd")) {
            "load" -> CastCommand.Load(
                access = CastServerAccess.fromJson(json.getJSONObject("access")),
                item = CastItem.fromJson(json.getJSONObject("item")),
            )
            "play" -> CastCommand.Play
            "pause" -> CastCommand.Pause
            "seek" -> CastCommand.Seek(json.getLong("positionMs"))
            "stop" -> CastCommand.Stop
            "set_rate" -> CastCommand.SetRate(json.getDouble("rate").toFloat())
            "set_volume" -> CastCommand.SetVolume(
                volume = json.getDouble("volume").toFloat(),
                muted = if (json.has("muted") && !json.isNull("muted")) json.getBoolean("muted") else null,
            )
            "select_audio" -> CastCommand.SelectAudioTrack(
                trackIndex = json.getInt("trackIndex"),
                trackId = json.optStringOrNull("trackId"),
            )
            "select_subtitle" -> CastCommand.SelectSubtitleTrack(
                trackIndex = if (json.has("trackIndex") && !json.isNull("trackIndex")) json.getInt("trackIndex") else null,
                trackId = json.optStringOrNull("trackId"),
            )
            "queue_next" -> CastCommand.QueueNext
            "queue_prev" -> CastCommand.QueuePrev
            "queue_jump" -> CastCommand.QueueJump(json.getInt("index"))
            "queue_reorder" -> CastCommand.QueueReorder(json.getInt("fromIndex"), json.getInt("toIndex"))
            "queue_remove" -> CastCommand.QueueRemove(json.getInt("index"))
            "queue_shuffle" -> CastCommand.QueueShuffle(json.getBoolean("enabled"))
            "request_snapshot" -> CastCommand.RequestSnapshot
            "request_transfer_out" -> CastCommand.RequestTransferOut(
                requesterDeviceId = json.getString("requesterDeviceId"),
                requesterDeviceName = json.optString("requesterDeviceName", json.getString("requesterDeviceId")),
            )
            "disconnect" -> CastCommand.Disconnect(json.optStringOrNull("reason"))
            else -> throw IllegalArgumentException("Unknown CastCommand: $cmd")
        }
    }

    fun encodeEvent(event: CastEvent): ByteArray {
        val json = when (event) {
            is CastEvent.Welcome -> JSONObject()
                .put("evt", "welcome")
                .put("receiverId", event.receiverId)
                .put("receiverName", event.receiverName)
                .put("protocolVersion", event.protocolVersion)
                .put("capabilities", JSONArray(event.capabilities.sorted()))
            is CastEvent.Snapshot -> JSONObject()
                .put("evt", "snapshot")
                .put("snapshot", event.snapshot.toJson())
            is CastEvent.Error -> JSONObject()
                .put("evt", "error")
                .put("code", event.code)
                .put("message", event.message)
                .put("recoverable", event.recoverable)
            is CastEvent.Unpaired -> JSONObject()
                .put("evt", "unpaired")
                .put("reason", event.reason)
            is CastEvent.QueueUpdated -> JSONObject()
                .put("evt", "queue_updated")
                .put("queueItems", JSONArray().apply { event.queueItems.forEach { put(it.toJson()) } })
                .put("activeQueueIndex", event.activeQueueIndex)
                .put("shuffled", event.shuffled)
            is CastEvent.TransferState -> JSONObject()
                .put("evt", "transfer_state")
                .put("payloadJson", event.payloadJson)
            is CastEvent.LoadAck -> JSONObject()
                .put("evt", "load_ack")
                .put("ok", event.ok)
                .put("code", event.code)
                .put("message", event.message)
                .put("itemType", event.itemType)
        }
        return json.toString().toByteArray(Charsets.UTF_8)
    }

    fun decodeEvent(bytes: ByteArray): CastEvent {
        val json = JSONObject(bytes.toString(Charsets.UTF_8))
        return when (val evt = json.getString("evt")) {
            "welcome" -> {
                val capArray = json.optJSONArray("capabilities")
                val caps = if (capArray == null) emptySet() else buildSet {
                    for (i in 0 until capArray.length()) add(capArray.getString(i))
                }
                CastEvent.Welcome(
                    receiverId = json.getString("receiverId"),
                    receiverName = json.getString("receiverName"),
                    protocolVersion = json.getInt("protocolVersion"),
                    capabilities = caps,
                )
            }
            "snapshot" -> CastEvent.Snapshot(CastPlaybackSnapshot.fromJson(json.getJSONObject("snapshot")))
            "error" -> CastEvent.Error(
                code = json.getString("code"),
                message = json.getString("message"),
                recoverable = json.optBoolean("recoverable", true),
            )
            "unpaired" -> CastEvent.Unpaired(json.optString("reason", "unpaired"))
            "queue_updated" -> CastEvent.QueueUpdated(
                queueItems = json.optJSONArray("queueItems").toList { CastQueueEntry.fromJson(it) },
                activeQueueIndex = json.optInt("activeQueueIndex", -1),
                shuffled = json.optBoolean("shuffled", false),
            )
            "transfer_state" -> CastEvent.TransferState(
                payloadJson = json.getString("payloadJson"),
            )
            "load_ack" -> CastEvent.LoadAck(
                ok = json.getBoolean("ok"),
                code = json.optString("code", if (json.getBoolean("ok")) "ok" else "error"),
                message = json.optString("message", ""),
                itemType = json.optString("itemType", ""),
            )
            else -> throw IllegalArgumentException("Unknown CastEvent: $evt")
        }
    }
}
