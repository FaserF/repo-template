package de.faserf.cast.model

import org.json.JSONArray
import org.json.JSONObject

/** Domain payload identifying what the receiver should load and play or open. */
sealed interface CastItem {
    val typeName: String

    fun toJson(): JSONObject

    data class Video(
        val itemId: String,
        val startMs: Long = 0L,
        val mediaIndex: Int? = null,
        val mediaSourceId: String? = null,
        val strict: Boolean = false,
        val audioStreamIndex: Int? = null,
        val subtitleStreamIndex: Int? = null,
        val streamUrl: String? = null,
        val title: String? = null,
        val artworkUrl: String? = null,
    ) : CastItem {
        override val typeName: String get() = TYPE_VIDEO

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
            audioStreamIndex?.let { put("audioStreamIndex", it) }
            subtitleStreamIndex?.let { put("subtitleStreamIndex", it) }
            streamUrl?.let { put("streamUrl", it) }
            title?.let { put("title", it) }
            artworkUrl?.let { put("artworkUrl", it) }
        }
    }

    data class LiveTv(
        val channelId: String,
        val channelNumber: String? = null,
        val startFromBeginning: Boolean = false,
    ) : CastItem {
        override val typeName: String get() = TYPE_LIVE_TV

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
        override val typeName: String get() = TYPE_MUSIC_QUEUE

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
        override val typeName: String get() = TYPE_YOUTUBE_VIDEO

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

    data class CameraStream(
        val entityId: String,
        val streamUrl: String,
        val title: String? = null,
        val snapshotUrl: String? = null,
    ) : CastItem {
        override val typeName: String get() = TYPE_CAMERA_STREAM

        init {
            require(entityId.isNotBlank()) { "entityId must not be blank" }
            require(streamUrl.isNotBlank()) { "streamUrl must not be blank" }
        }

        override fun toJson(): JSONObject = JSONObject().apply {
            put("type", TYPE_CAMERA_STREAM)
            put("entityId", entityId)
            put("streamUrl", streamUrl)
            title?.let { put("title", it) }
            snapshotUrl?.let { put("snapshotUrl", it) }
        }
    }

    data class VirtualApp(
        val appId: String,
        val route: String? = null,
        val title: String? = null,
        val stateJson: String? = null,
        val deepLinkUri: String? = null,
    ) : CastItem {
        override val typeName: String get() = TYPE_VIRTUAL_APP

        init {
            require(appId.isNotBlank()) { "appId must not be blank" }
        }

        override fun toJson(): JSONObject = JSONObject().apply {
            put("type", TYPE_VIRTUAL_APP)
            put("appId", appId)
            route?.let { put("route", it) }
            title?.let { put("title", it) }
            stateJson?.let { put("stateJson", it) }
            deepLinkUri?.let { put("deepLinkUri", it) }
        }
    }

    data class WebUrl(
        val url: String,
        val title: String? = null,
        val openExternally: Boolean = false,
    ) : CastItem {
        override val typeName: String get() = TYPE_WEB_URL

        init {
            require(url.isNotBlank()) { "url must not be blank" }
        }

        override fun toJson(): JSONObject = JSONObject().apply {
            put("type", TYPE_WEB_URL)
            put("url", url)
            title?.let { put("title", it) }
            put("openExternally", openExternally)
        }
    }

    data class ClipboardFile(
        val kind: String,
        val text: String? = null,
        val fileName: String? = null,
        val mimeType: String? = null,
        val downloadUrl: String? = null,
        val sizeBytes: Long? = null,
    ) : CastItem {
        override val typeName: String get() = TYPE_CLIPBOARD_FILE

        init {
            require(kind.isNotBlank()) { "kind must not be blank" }
        }

        override fun toJson(): JSONObject = JSONObject().apply {
            put("type", TYPE_CLIPBOARD_FILE)
            put("kind", kind)
            text?.let { put("text", it) }
            fileName?.let { put("fileName", it) }
            mimeType?.let { put("mimeType", it) }
            downloadUrl?.let { put("downloadUrl", it) }
            sizeBytes?.let { put("sizeBytes", it) }
        }
    }

    data class ScreenMirror(
        val wsUrl: String,
        val width: Int? = null,
        val height: Int? = null,
        val fps: Int? = null,
        val audioEnabled: Boolean = true,
    ) : CastItem {
        override val typeName: String get() = TYPE_SCREEN_MIRROR

        init {
            require(wsUrl.isNotBlank()) { "wsUrl must not be blank" }
        }

        override fun toJson(): JSONObject = JSONObject().apply {
            put("type", TYPE_SCREEN_MIRROR)
            put("wsUrl", wsUrl)
            width?.let { put("width", it) }
            height?.let { put("height", it) }
            fps?.let { put("fps", it) }
            put("audioEnabled", audioEnabled)
        }
    }

    data class TogetherJoin(
        val roomId: String,
        val mediaKind: String,
        val itemId: String,
        val startMs: Long = 0L,
    ) : CastItem {
        override val typeName: String get() = TYPE_TOGETHER_JOIN

        init {
            require(roomId.isNotBlank()) { "roomId must not be blank" }
            require(mediaKind.isNotBlank()) { "mediaKind must not be blank" }
            require(itemId.isNotBlank()) { "itemId must not be blank" }
            require(startMs >= 0L) { "startMs must be >= 0" }
        }

        override fun toJson(): JSONObject = JSONObject().apply {
            put("type", TYPE_TOGETHER_JOIN)
            put("roomId", roomId)
            put("mediaKind", mediaKind)
            put("itemId", itemId)
            put("startMs", startMs)
        }
    }

    data class VoiceCallTransfer(
        val callId: String,
        val mode: String,
        val streamUrl: String? = null,
        val peerLabel: String? = null,
    ) : CastItem {
        override val typeName: String get() = TYPE_VOICE_CALL_TRANSFER

        init {
            require(callId.isNotBlank()) { "callId must not be blank" }
            require(mode.isNotBlank()) { "mode must not be blank" }
        }

        override fun toJson(): JSONObject = JSONObject().apply {
            put("type", TYPE_VOICE_CALL_TRANSFER)
            put("callId", callId)
            put("mode", mode)
            streamUrl?.let { put("streamUrl", it) }
            peerLabel?.let { put("peerLabel", it) }
        }
    }

    companion object {
        const val TYPE_VIDEO = "video"
        const val TYPE_LIVE_TV = "live_tv"
        const val TYPE_MUSIC_QUEUE = "music_queue"
        const val TYPE_YOUTUBE_VIDEO = "youtube_video"
        const val TYPE_CAMERA_STREAM = "camera_stream"
        const val TYPE_VIRTUAL_APP = "virtual_app"
        const val TYPE_WEB_URL = "web_url"
        const val TYPE_CLIPBOARD_FILE = "clipboard_file"
        const val TYPE_SCREEN_MIRROR = "screen_mirror"
        const val TYPE_TOGETHER_JOIN = "together_join"
        const val TYPE_VOICE_CALL_TRANSFER = "voice_call_transfer"

        fun fromJson(json: JSONObject): CastItem = when (val type = json.getString("type")) {
            TYPE_VIDEO -> Video(
                itemId = json.getString("itemId"),
                startMs = json.optLong("startMs", 0L),
                mediaIndex = json.optIntOrNull("mediaIndex"),
                mediaSourceId = json.optStringOrNull("mediaSourceId"),
                strict = json.optBoolean("strict", false),
                audioStreamIndex = json.optIntOrNull("audioStreamIndex"),
                subtitleStreamIndex = json.optIntOrNull("subtitleStreamIndex"),
                streamUrl = json.optStringOrNull("streamUrl"),
                title = json.optStringOrNull("title"),
                artworkUrl = json.optStringOrNull("artworkUrl"),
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
                    paletteArgb = json.optIntOrNull("paletteArgb"),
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
            TYPE_CAMERA_STREAM -> CameraStream(
                entityId = json.getString("entityId"),
                streamUrl = json.getString("streamUrl"),
                title = json.optStringOrNull("title"),
                snapshotUrl = json.optStringOrNull("snapshotUrl"),
            )
            TYPE_VIRTUAL_APP -> VirtualApp(
                appId = json.getString("appId"),
                route = json.optStringOrNull("route"),
                title = json.optStringOrNull("title"),
                stateJson = json.optStringOrNull("stateJson"),
                deepLinkUri = json.optStringOrNull("deepLinkUri"),
            )
            TYPE_WEB_URL -> WebUrl(
                url = json.getString("url"),
                title = json.optStringOrNull("title"),
                openExternally = json.optBoolean("openExternally", false),
            )
            TYPE_CLIPBOARD_FILE -> ClipboardFile(
                kind = json.getString("kind"),
                text = json.optStringOrNull("text"),
                fileName = json.optStringOrNull("fileName"),
                mimeType = json.optStringOrNull("mimeType"),
                downloadUrl = json.optStringOrNull("downloadUrl"),
                sizeBytes = json.optLongOrNull("sizeBytes"),
            )
            TYPE_SCREEN_MIRROR -> ScreenMirror(
                wsUrl = json.getString("wsUrl"),
                width = json.optIntOrNull("width"),
                height = json.optIntOrNull("height"),
                fps = json.optIntOrNull("fps"),
                audioEnabled = json.optBoolean("audioEnabled", true),
            )
            TYPE_TOGETHER_JOIN -> TogetherJoin(
                roomId = json.getString("roomId"),
                mediaKind = json.getString("mediaKind"),
                itemId = json.getString("itemId"),
                startMs = json.optLong("startMs", 0L),
            )
            TYPE_VOICE_CALL_TRANSFER -> VoiceCallTransfer(
                callId = json.getString("callId"),
                mode = json.getString("mode"),
                streamUrl = json.optStringOrNull("streamUrl"),
                peerLabel = json.optStringOrNull("peerLabel"),
            )
            else -> throw IllegalArgumentException("Unsupported CastItem type: $type")
        }
    }
}

internal fun JSONObject.optStringOrNull(key: String): String? =
    if (has(key) && !isNull(key)) getString(key).takeIf { it.isNotEmpty() } else null

internal fun JSONObject.optIntOrNull(key: String): Int? =
    if (has(key) && !isNull(key)) getInt(key) else null

internal fun JSONObject.optLongOrNull(key: String): Long? =
    if (has(key) && !isNull(key)) getLong(key) else null
