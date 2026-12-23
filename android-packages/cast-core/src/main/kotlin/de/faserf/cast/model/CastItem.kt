package de.faserf.cast.model

import org.json.JSONArray
import org.json.JSONObject

/** Domain payload identifying what the receiver should load and play. */
sealed interface CastItem {
    fun toJson(): JSONObject

    data class Video(
        val itemId: String,
        val startMs: Long = 0L,
        val mediaIndex: Int? = null,
        val mediaSourceId: String? = null,
        val strict: Boolean = false,
    ) : CastItem {
        init {
            require(itemId.isNotBlank()) { "itemId must not be blank" }
            require(startMs >= 0L) { "startMs must be >= 0" }
        }

        override fun toJson(): JSONObject = JSONObject().apply {
            put("type", TYPE_VIDEO)
            put("itemId", itemId)
            put("startMs", startMs)
            mediaIndex?.let { put("mediaIndex", it) }
            mediaSourceId?.let { put("mediaSourceId", it) }
            put("strict", strict)
        }
    }

    data class LiveTv(
        val channelId: String,
        val channelNumber: String? = null,
        val startFromBeginning: Boolean = false,
    ) : CastItem {
        init {
            require(channelId.isNotBlank()) { "channelId must not be blank" }
        }

        override fun toJson(): JSONObject = JSONObject().apply {
            put("type", TYPE_LIVE_TV)
            put("channelId", channelId)
            channelNumber?.let { put("channelNumber", it) }
            put("startFromBeginning", startFromBeginning)
        }
    }

    data class MusicQueue(
        val trackIds: List<String>,
        val startIndex: Int = 0,
        val startMs: Long = 0L,
        val title: String? = null,
        val context: String? = null,
        val shuffle: Boolean = false,
    ) : CastItem {
        init {
            require(trackIds.isNotEmpty() && trackIds.all { it.isNotBlank() }) {
                "trackIds must contain at least one non-blank ID"
            }
            require(startIndex in trackIds.indices) {
                "startIndex ($startIndex) must be within trackIds indices"
            }
            require(startMs >= 0L) { "startMs must be >= 0" }
        }

        override fun toJson(): JSONObject = JSONObject().apply {
            put("type", TYPE_MUSIC_QUEUE)
            put("trackIds", JSONArray(trackIds))
            put("startIndex", startIndex)
            put("startMs", startMs)
            title?.let { put("title", it) }
            context?.let { put("context", it) }
            put("shuffle", shuffle)
        }
    }

    companion object {
        private const val TYPE_VIDEO = "video"
        private const val TYPE_LIVE_TV = "live_tv"
        private const val TYPE_MUSIC_QUEUE = "music_queue"

        fun fromJson(json: JSONObject): CastItem = when (val type = json.getString("type")) {
            TYPE_VIDEO -> Video(
                itemId = json.getString("itemId"),
                startMs = json.optLong("startMs", 0L),
                mediaIndex = if (json.has("mediaIndex") && !json.isNull("mediaIndex")) json.getInt("mediaIndex") else null,
                mediaSourceId = json.optStringOrNull("mediaSourceId"),
                strict = json.optBoolean("strict", false),
            )
            TYPE_LIVE_TV -> LiveTv(
                channelId = json.getString("channelId"),
                channelNumber = json.optStringOrNull("channelNumber"),
                startFromBeginning = json.optBoolean("startFromBeginning", false),
            )
            TYPE_MUSIC_QUEUE -> {
                val array = json.getJSONArray("trackIds")
                val ids = buildList(array.length()) {
                    for (i in 0 until array.length()) add(array.getString(i))
                }
                MusicQueue(
                    trackIds = ids,
                    startIndex = json.optInt("startIndex", 0),
                    startMs = json.optLong("startMs", 0L),
                    title = json.optStringOrNull("title"),
                    context = json.optStringOrNull("context"),
                    shuffle = json.optBoolean("shuffle", false),
                )
            }
            else -> throw IllegalArgumentException("Unsupported CastItem type: $type")
        }
    }
}

internal fun JSONObject.optStringOrNull(key: String): String? =
    if (has(key) && !isNull(key)) getString(key).takeIf { it.isNotEmpty() } else null
