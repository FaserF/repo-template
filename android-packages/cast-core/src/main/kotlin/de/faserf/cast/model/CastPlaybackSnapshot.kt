package de.faserf.cast.model

import org.json.JSONArray
import org.json.JSONObject

/** Playback lifecycle state reported by a Cast receiver. */
enum class CastPlaybackState {
    IDLE,
    LOADING,
    BUFFERING,
    PLAYING,
    PAUSED,
    ENDED,
    ERROR;

    companion object {
        fun fromWire(value: String): CastPlaybackState = entries.firstOrNull {
            it.name.equals(value, ignoreCase = true)
        } ?: IDLE
    }
}

/** Audio or subtitle track metadata exposed by the active receiver player. */
data class CastTrackInfo(
    val id: String,
    val index: Int,
    val label: String,
    val language: String? = null,
    val codec: String? = null,
    val isDefault: Boolean = false,
    val isSelected: Boolean = false,
    val isExternal: Boolean = false,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("index", index)
        put("label", label)
        language?.let { put("language", it) }
        codec?.let { put("codec", it) }
        put("isDefault", isDefault)
        put("isSelected", isSelected)
        put("isExternal", isExternal)
    }

    companion object {
        fun fromJson(json: JSONObject): CastTrackInfo = CastTrackInfo(
            id = json.getString("id"),
            index = json.getInt("index"),
            label = json.getString("label"),
            language = json.optStringOrNull("language"),
            codec = json.optStringOrNull("codec"),
            isDefault = json.optBoolean("isDefault", false),
            isSelected = json.optBoolean("isSelected", false),
            isExternal = json.optBoolean("isExternal", false),
        )
    }
}

/** Entry within the receiver's active playback queue. */
data class CastQueueEntry(
    val itemId: String,
    val title: String,
    val subtitle: String? = null,
    val artworkUrl: String? = null,
    val durationMs: Long = 0L,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("itemId", itemId)
        put("title", title)
        subtitle?.let { put("subtitle", it) }
        artworkUrl?.let { put("artworkUrl", it) }
        put("durationMs", durationMs)
    }

    companion object {
        fun fromJson(json: JSONObject): CastQueueEntry = CastQueueEntry(
            itemId = json.getString("itemId"),
            title = json.getString("title"),
            subtitle = json.optStringOrNull("subtitle"),
            artworkUrl = json.optStringOrNull("artworkUrl"),
            durationMs = json.optLong("durationMs", 0L),
        )
    }
}

/** Complete playback state snapshot emitted from receiver to connected senders. */
data class CastPlaybackSnapshot(
    val state: CastPlaybackState = CastPlaybackState.IDLE,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val volume: Float = 1.0f,
    val rate: Float = 1.0f,
    val muted: Boolean = false,
    val title: String? = null,
    val subtitle: String? = null,
    val artworkUrl: String? = null,
    val audioTracks: List<CastTrackInfo> = emptyList(),
    val subtitleTracks: List<CastTrackInfo> = emptyList(),
    val queueItems: List<CastQueueEntry> = emptyList(),
    val activeQueueIndex: Int = -1,
    val isLive: Boolean = false,
    val itemId: String? = null,
    val errorMessage: String? = null,
    val updatedAtMs: Long = System.currentTimeMillis(),
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("state", state.name)
        put("positionMs", positionMs)
        put("durationMs", durationMs)
        put("volume", volume.toDouble())
        put("rate", rate.toDouble())
        put("muted", muted)
        title?.let { put("title", it) }
        subtitle?.let { put("subtitle", it) }
        artworkUrl?.let { put("artworkUrl", it) }
        put("audioTracks", JSONArray().apply { audioTracks.forEach { put(it.toJson()) } })
        put("subtitleTracks", JSONArray().apply { subtitleTracks.forEach { put(it.toJson()) } })
        put("queueItems", JSONArray().apply { queueItems.forEach { put(it.toJson()) } })
        put("activeQueueIndex", activeQueueIndex)
        put("isLive", isLive)
        itemId?.let { put("itemId", it) }
        errorMessage?.let { put("errorMessage", it) }
        put("updatedAtMs", updatedAtMs)
    }

    companion object {
        fun fromJson(json: JSONObject): CastPlaybackSnapshot = CastPlaybackSnapshot(
            state = CastPlaybackState.fromWire(json.optString("state", CastPlaybackState.IDLE.name)),
            positionMs = json.optLong("positionMs", 0L),
            durationMs = json.optLong("durationMs", 0L),
            volume = json.optDouble("volume", 1.0).toFloat(),
            rate = json.optDouble("rate", 1.0).toFloat(),
            muted = json.optBoolean("muted", false),
            title = json.optStringOrNull("title"),
            subtitle = json.optStringOrNull("subtitle"),
            artworkUrl = json.optStringOrNull("artworkUrl"),
            audioTracks = json.optJSONArray("audioTracks").toList { CastTrackInfo.fromJson(it) },
            subtitleTracks = json.optJSONArray("subtitleTracks").toList { CastTrackInfo.fromJson(it) },
            queueItems = json.optJSONArray("queueItems").toList { CastQueueEntry.fromJson(it) },
            activeQueueIndex = json.optInt("activeQueueIndex", -1),
            isLive = json.optBoolean("isLive", false),
            itemId = json.optStringOrNull("itemId"),
            errorMessage = json.optStringOrNull("errorMessage"),
            updatedAtMs = json.optLong("updatedAtMs", 0L),
        )
    }
}

internal fun <T> JSONArray?.toList(transform: (JSONObject) -> T): List<T> {
    if (this == null) return emptyList()
    return buildList(length()) {
        for (i in 0 until length()) add(transform(getJSONObject(i)))
    }
}
