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
        val repeatMode: String? = null,
        val provider: String? = null,
        val lyricsOffsetMs: Long = 0L,
        val paletteArgb: Int? = null,
        val tracksMetaJson: String? = null,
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
            repeatMode?.let { put("repeatMode", it) }
            provider?.let { put("provider", it) }
            if (lyricsOffsetMs != 0L) put("lyricsOffsetMs", lyricsOffsetMs)
            paletteArgb?.let { put("paletteArgb", it) }
            tracksMetaJson?.let { put("tracksMetaJson", it) }
        }
    }

    data class YouTubeVideo(
        val videoId: String,
        val startMs: Long = 0L,
        val title: String? = null,
        val channelName: String? = null,
        val sponsorBlock: Boolean = true,
    ) : CastItem {
        init {
            require(videoId.isNotBlank()) { "videoId must not be blank" }
            require(startMs >= 0L) { "startMs must be >= 0" }
        }

        override fun toJson(): JSONObject = JSONObject().apply {
            put("type", TYPE_YOUTUBE_VIDEO)
            put("videoId", videoId)
            put("startMs", startMs)
            title?.let { put("title", it) }
            channelName?.let { put("channelName", it) }
            put("sponsorBlock", sponsorBlock)
        }
    }

    companion object {
        private const val TYPE_VIDEO = "video"
        private const val TYPE_LIVE_TV = "live_tv"
        private const val TYPE_MUSIC_QUEUE = "music_queue"
        private const val TYPE_YOUTUBE_VIDEO = "youtube_video"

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
                    repeatMode = json.optStringOrNull("repeatMode"),
                    provider = json.optStringOrNull("provider"),
                    lyricsOffsetMs = json.optLong("lyricsOffsetMs", 0L),
                    paletteArgb = if (json.has("paletteArgb") && !json.isNull("paletteArgb")) json.getInt("paletteArgb") else null,
                    tracksMetaJson = json.optStringOrNull("tracksMetaJson"),
                )
            }
            TYPE_YOUTUBE_VIDEO -> YouTubeVideo(
                videoId = json.getString("videoId"),
                startMs = json.optLong("startMs", 0L),
                title = json.optStringOrNull("title"),
                channelName = json.optStringOrNull("channelName"),
                sponsorBlock = json.optBoolean("sponsorBlock", true),
            )
            else -> throw IllegalArgumentException("Unsupported CastItem type: $type")
        }
    }
}

internal fun JSONObject.optStringOrNull(key: String): String? =
    if (has(key) && !isNull(key)) getString(key).takeIf { it.isNotEmpty() } else null
