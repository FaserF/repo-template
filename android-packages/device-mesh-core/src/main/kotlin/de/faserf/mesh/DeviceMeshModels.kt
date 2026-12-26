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

enum class MeshPlatform(val wireId: String, val displayLabel: String) {
    ANDROID_PHONE("android_phone", "Android Phone"),
    ANDROID_TV("android_tv", "Android TV"),
    WINDOWS_DESKTOP("windows_desktop", "Windows"),
    WEB_PWA("web_pwa", "Web"),
    ;

    companion object {
        fun fromWire(value: String?): MeshPlatform = when (value?.trim()?.lowercase()) {
            "android_tv", "tv", "leanback", "google_tv" -> ANDROID_TV
            "windows_desktop", "windows", "desktop", "pc", "win" -> WINDOWS_DESKTOP
            "web_pwa", "web", "pwa", "browser" -> WEB_PWA
            else -> ANDROID_PHONE
        }
    }
}

enum class MeshHandoffKind(val wireId: String) {
    MUSIC_AUDIO("music_audio"),
    VIDEO_YOUTUBE("video_youtube"),
    CINEMA_VIDEO("cinema_video"),
    LIVE_TV("live_tv"),
    CAMERA_STREAM("camera_stream"),
    VIRTUAL_APP("virtual_app"),
    WEB_URL("web_url"),
    CLIPBOARD_TEXT("clipboard_text"),
    SHARED_FILE("shared_file"),
    SCREEN_MIRROR("screen_mirror"),
    VOICE_CALL("voice_call"),
    TOGETHER_JOIN("together_join"),
    ;

    companion object {
        fun fromWire(value: String?): MeshHandoffKind =
            entries.firstOrNull { it.wireId.equals(value?.trim(), ignoreCase = true) } ?: VIRTUAL_APP
    }
}

enum class MeshConnectAction(val wireId: String) {
    PLAY("play"),
    PAUSE("pause"),
    TOGGLE("toggle"),
    STOP("stop"),
    NEXT("next"),
    PREVIOUS("previous"),
    SEEK("seek"),
    VOLUME("volume"),
    MUTE("mute"),
    SHUFFLE("shuffle"),
    REPEAT("repeat"),
    AUDIO_ONLY("audio_only"),
    QUEUE_ADD("queue_add"),
    QUEUE_REMOVE("queue_remove"),
    QUEUE_REORDER("queue_reorder"),
    QUEUE_JUMP("queue_jump"),
    TRANSFER("transfer"),
    ;

    companion object {
        fun fromWire(value: String?): MeshConnectAction =
            entries.firstOrNull { it.wireId.equals(value?.trim(), ignoreCase = true) } ?: TOGGLE
    }
}

data class MeshQueueTrack(
    val id: String,
    val title: String,
    val artist: String = "",
    val album: String = "",
    val artworkUrl: String? = null,
    val streamUrl: String? = null,
    val provider: String = "music_hub",
    val durationMs: Long = 0L,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("title", title)
        put("artist", artist)
        put("album", album)
        artworkUrl?.let { put("artworkUrl", it) }
        streamUrl?.let { put("streamUrl", it) }
        put("provider", provider)
        put("durationMs", durationMs.coerceAtLeast(0L))
    }

    companion object {
        fun fromJson(json: JSONObject): MeshQueueTrack = MeshQueueTrack(
            id = json.optString("id"),
            title = json.optString("title", "Track"),
            artist = json.optString("artist"),
            album = json.optString("album"),
            artworkUrl = json.optStringOrNull("artworkUrl") ?: json.optStringOrNull("artwork_url"),
            streamUrl = json.optStringOrNull("streamUrl") ?: json.optStringOrNull("stream_url"),
            provider = json.optString("provider", "music_hub"),
            durationMs = json.optLongOrNull("durationMs") ?: json.optLong("duration_ms", 0L),
        )
    }
}

data class MeshPlaybackState(
    val trackId: String? = null,
    val title: String,
    val artist: String = "",
    val album: String = "",
    val artworkUrl: String? = null,
    val streamUrl: String? = null,
    val provider: String = "music_hub",
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val isPlaying: Boolean = false,
    val volume: Float? = null,
    val muted: Boolean = false,
    val shuffle: Boolean = false,
    val repeatMode: String = "off",
    val audioOnly: Boolean = false,
    val audioStreamIndex: Int? = null,
    val subtitleStreamIndex: Int? = null,
    val queue: List<MeshQueueTrack> = emptyList(),
    val queueIndex: Int = 0,
    val updatedAtEpochMs: Long = System.currentTimeMillis(),
) {
    fun toJson(): JSONObject = JSONObject().apply {
        trackId?.let { put("trackId", it) }
        put("title", title)
        put("artist", artist)
        put("album", album)
        artworkUrl?.let { put("artworkUrl", it) }
        streamUrl?.let { put("streamUrl", it) }
        put("provider", provider)
        put("positionMs", positionMs.coerceAtLeast(0L))
        put("durationMs", durationMs.coerceAtLeast(0L))
        put("isPlaying", isPlaying)
        volume?.let { put("volume", it.coerceIn(0f, 1f).toDouble()) }
        put("muted", muted)
        put("shuffle", shuffle)
        put("repeatMode", repeatMode.ifBlank { "off" })
        put("audioOnly", audioOnly)
        audioStreamIndex?.let { put("audioStreamIndex", it.coerceAtLeast(0)) }
        subtitleStreamIndex?.let { put("subtitleStreamIndex", it.coerceAtLeast(0)) }
        put("queue", JSONArray().apply { queue.forEach { put(it.toJson()) } })
        put("queueIndex", queueIndex.coerceAtLeast(0))
        put("updatedAtEpochMs", updatedAtEpochMs)
    }

    companion object {
        fun fromJson(json: JSONObject): MeshPlaybackState = MeshPlaybackState(
            trackId = json.optStringOrNull("trackId") ?: json.optStringOrNull("track_id"),
            title = json.optString("title"),
            artist = json.optString("artist"),
            album = json.optString("album"),
            artworkUrl = json.optStringOrNull("artworkUrl") ?: json.optStringOrNull("artwork_url"),
            streamUrl = json.optStringOrNull("streamUrl") ?: json.optStringOrNull("stream_url"),
            provider = json.optString("provider", "music_hub"),
            positionMs = json.optLongOrNull("positionMs") ?: json.optLong("position_ms", 0L),
            durationMs = json.optLongOrNull("durationMs") ?: json.optLong("duration_ms", 0L),
            isPlaying = json.optBoolean("isPlaying", json.optBoolean("is_playing", false)),
            volume = (json.optDoubleOrNull("volume"))?.toFloat()?.coerceIn(0f, 1f),
            muted = json.optBoolean("muted", false),
            shuffle = json.optBoolean("shuffle", false),
            repeatMode = json.optString("repeatMode", json.optString("repeat_mode", "off")),
            audioOnly = json.optBoolean("audioOnly", json.optBoolean("audio_only", false)),
            audioStreamIndex = json.optIntOrNull("audioStreamIndex") ?: json.optIntOrNull("audio_stream_index"),
            subtitleStreamIndex = json.optIntOrNull("subtitleStreamIndex") ?: json.optIntOrNull("subtitle_stream_index"),
            queue = json.optJSONArray("queue")?.toObjectList()?.map(MeshQueueTrack::fromJson).orEmpty(),
            queueIndex = json.optInt("queueIndex", json.optInt("queue_index", 0)).coerceAtLeast(0),
            updatedAtEpochMs = json.optLongOrNull("updatedAtEpochMs") ?: System.currentTimeMillis(),
        )
    }
}

data class MeshActivityState(
    val appId: String,
    val kind: MeshHandoffKind,
    val title: String,
    val subtitle: String? = null,
    val artworkUrl: String? = null,
    val itemId: String? = null,
    val videoId: String? = null,
    val route: String? = null,
    val stateJson: String? = null,
    val webUrl: String? = null,
    val playback: MeshPlaybackState? = null,
    val updatedAtEpochMs: Long = System.currentTimeMillis(),
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("appId", appId)
        put("kind", kind.wireId)
        put("title", title)
        subtitle?.let { put("subtitle", it) }
        artworkUrl?.let { put("artworkUrl", it) }
        itemId?.let { put("itemId", it) }
        videoId?.let { put("videoId", it) }
        route?.let { put("route", it) }
        stateJson?.let { put("stateJson", it) }
        webUrl?.let { put("webUrl", it) }
        playback?.let { put("playback", it.toJson()) }
        put("updatedAtEpochMs", updatedAtEpochMs)
    }

    companion object {
        fun fromJson(json: JSONObject): MeshActivityState = MeshActivityState(
            appId = json.optString("appId", json.optString("app_id", "launcher")),
            kind = MeshHandoffKind.fromWire(json.optStringOrNull("kind")),
            title = json.optString("title"),
            subtitle = json.optStringOrNull("subtitle"),
            artworkUrl = json.optStringOrNull("artworkUrl") ?: json.optStringOrNull("artwork_url"),
            itemId = json.optStringOrNull("itemId") ?: json.optStringOrNull("item_id"),
            videoId = json.optStringOrNull("videoId") ?: json.optStringOrNull("video_id"),
            route = json.optStringOrNull("route"),
            stateJson = json.optStringOrNull("stateJson") ?: json.optStringOrNull("state_json"),
            webUrl = json.optStringOrNull("webUrl") ?: json.optStringOrNull("web_url"),
            playback = json.optJSONObject("playback")?.let(MeshPlaybackState::fromJson),
            updatedAtEpochMs = json.optLongOrNull("updatedAtEpochMs") ?: System.currentTimeMillis(),
        )
    }
}

data class MeshDevice(
    val deviceId: String,
    val name: String,
    val platform: MeshPlatform,
    val online: Boolean,
    val isLocal: Boolean = false,
    val lastSeenIso: String? = null,
    val companionUrl: String? = null,
    val transport: String? = null,
    val room: String? = null,
    val launcherVersion: String? = null,
    val capabilities: List<String> = emptyList(),
    val activeActivity: MeshActivityState? = null,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("deviceId", deviceId)
        put("name", name)
        put("platform", platform.wireId)
        put("online", online)
        put("isLocal", isLocal)
        lastSeenIso?.let { put("lastSeenIso", it) }
        companionUrl?.let { put("companionUrl", it) }
        transport?.let { put("transport", it) }
        room?.let { put("room", it) }
        launcherVersion?.let { put("launcherVersion", it) }
        put("capabilities", JSONArray(capabilities))
        activeActivity?.let { put("activeActivity", it.toJson()) }
    }

    companion object {
        fun fromJson(json: JSONObject): MeshDevice = MeshDevice(
            deviceId = json.optString("deviceId", json.optString("device_id")),
            name = json.optString("name", json.optString("deviceName", json.optString("deviceId"))),
            platform = MeshPlatform.fromWire(json.optStringOrNull("platform") ?: json.optStringOrNull("device_type")),
            online = json.optBoolean("online", false),
            isLocal = json.optBoolean("isLocal", false),
            lastSeenIso = json.optStringOrNull("lastSeenIso"),
            companionUrl = json.optStringOrNull("companionUrl"),
            transport = json.optStringOrNull("transport"),
            room = json.optStringOrNull("room"),
            launcherVersion = json.optStringOrNull("launcherVersion"),
            capabilities = json.optJSONArray("capabilities")?.toStringList().orEmpty(),
            activeActivity = json.optJSONObject("activeActivity")?.let(MeshActivityState::fromJson),
        )
    }
}

fun sortMeshDevices(devices: List<MeshDevice>): List<MeshDevice> =
    devices.sortedWith(
        compareByDescending<MeshDevice> { it.isLocal }
            .thenByDescending { it.online }
            .thenBy { it.name.lowercase() },
    )
