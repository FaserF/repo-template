// SPDX-License-Identifier: MIT
package de.faserf.cinemaproto.settings

import de.faserf.cinemaproto.common.optBoolOrNull
import de.faserf.cinemaproto.common.optDoubleOrNull
import de.faserf.cinemaproto.common.optIntOrNull
import de.faserf.cinemaproto.common.optLongOrNull
import de.faserf.cinemaproto.common.optNonBlankString
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/**
 * Remembered playback preferences for a single media item or series scope.
 */
data class TrackMemoryEntry(
    val audioStreamIndex: Int? = null,
    val audioLanguage: String? = null,
    val subtitleStreamIndex: Int? = null,
    val subtitleLanguage: String? = null,
    val subtitlesEnabled: Boolean? = null,
    val playbackSpeed: Double? = null,
    val zoomMode: String? = null,
    val shaderPreset: ShaderPreset? = null,
    val updatedAtEpochMs: Long = 0L,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("audioStreamIndex", audioStreamIndex)
        put("audioLanguage", audioLanguage)
        put("subtitleStreamIndex", subtitleStreamIndex)
        put("subtitleLanguage", subtitleLanguage)
        put("subtitlesEnabled", subtitlesEnabled)
        put("playbackSpeed", playbackSpeed)
        put("zoomMode", zoomMode)
        put("shaderPreset", shaderPreset?.wireName)
        put("updatedAtEpochMs", updatedAtEpochMs)
    }

    companion object {
        fun fromJson(obj: JSONObject): TrackMemoryEntry = TrackMemoryEntry(
            audioStreamIndex = obj.optIntOrNull("audioStreamIndex"),
            audioLanguage = obj.optNonBlankString("audioLanguage"),
            subtitleStreamIndex = obj.optIntOrNull("subtitleStreamIndex"),
            subtitleLanguage = obj.optNonBlankString("subtitleLanguage"),
            subtitlesEnabled = obj.optBoolOrNull("subtitlesEnabled"),
            playbackSpeed = obj.optDoubleOrNull("playbackSpeed"),
            zoomMode = obj.optNonBlankString("zoomMode"),
            shaderPreset = obj.optNonBlankString("shaderPreset")?.let(ShaderPreset::fromWire),
            updatedAtEpochMs = obj.optLongOrNull("updatedAtEpochMs") ?: 0L,
        )
    }
}

/**
 * Thread-safe scoped track memory store supporting item-level and series-level overrides
 * with JSON serialization for platform storage persistence.
 */
class ScopedTrackMemoryStore(
    initialEntries: Map<String, TrackMemoryEntry> = emptyMap(),
) {
    private val entries = ConcurrentHashMap<String, TrackMemoryEntry>().apply {
        putAll(initialEntries)
    }

    fun itemKey(serverId: String, itemId: String): String = "item:$serverId:$itemId"
    fun seriesKey(serverId: String, seriesId: String): String = "series:$serverId:$seriesId"

    /**
     * Records preferences according to [scope] (per-item, per-series, or off).
     */
    fun remember(
        scope: TrackMemoryScope,
        serverId: String,
        itemId: String,
        seriesId: String? = null,
        entry: TrackMemoryEntry,
    ) {
        when (scope) {
            TrackMemoryScope.OFF -> Unit
            TrackMemoryScope.PER_ITEM -> entries[itemKey(serverId, itemId)] = entry
            TrackMemoryScope.PER_SERIES -> {
                val key = if (!seriesId.isNullOrBlank()) {
                    seriesKey(serverId, seriesId)
                } else {
                    itemKey(serverId, itemId)
                }
                entries[key] = entry
            }
        }
    }

    /**
     * Resolves remembered preferences using item -> series precedence.
     */
    fun resolve(
        scope: TrackMemoryScope,
        serverId: String,
        itemId: String,
        seriesId: String? = null,
    ): TrackMemoryEntry? {
        if (scope == TrackMemoryScope.OFF) return null
        entries[itemKey(serverId, itemId)]?.let { return it }
        if (!seriesId.isNullOrBlank()) {
            entries[seriesKey(serverId, seriesId)]?.let { return it }
        }
        return null
    }

    fun remove(key: String): TrackMemoryEntry? = entries.remove(key)
    fun clear() = entries.clear()
    fun snapshot(): Map<String, TrackMemoryEntry> = LinkedHashMap(entries)

    fun toJsonString(indent: Int = 2): String {
        val root = JSONObject()
        for ((key, entry) in entries) {
            root.put(key, entry.toJson())
        }
        return root.toString(indent)
    }

    companion object {
        fun fromJsonString(raw: String): ScopedTrackMemoryStore {
            val obj = JSONObject(raw)
            val map = LinkedHashMap<String, TrackMemoryEntry>()
            for (key in obj.keys()) {
                obj.optJSONObject(key)?.let { entryObj ->
                    map[key] = TrackMemoryEntry.fromJson(entryObj)
                }
            }
            return ScopedTrackMemoryStore(map)
        }
    }
}
