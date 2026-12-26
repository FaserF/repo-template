// SPDX-License-Identifier: MIT
package de.faserf.mesh

import de.faserf.network.optBoolOrNull
import de.faserf.network.optDoubleOrNull
import de.faserf.network.optIntOrNull
import de.faserf.network.optLongOrNull
import de.faserf.network.optStringOrNull
import de.faserf.network.toObjectList
import org.json.JSONArray
import org.json.JSONObject

private fun JSONObject.optBoolAny(camel: String, snake: String, default: Boolean): Boolean =
    optBoolOrNull(camel) ?: optBoolOrNull(snake) ?: default

private fun JSONObject.optIntAny(camel: String, snake: String, default: Int): Int =
    optIntOrNull(camel) ?: optIntOrNull(snake) ?: default

private fun JSONObject.optLongAny(camel: String, snake: String, default: Long): Long =
    optLongOrNull(camel) ?: optLongOrNull(snake) ?: default

private fun JSONObject.optStrAny(camel: String, snake: String): String? =
    optStringOrNull(camel) ?: optStringOrNull(snake)

enum class SharedSessionAppKind(val wireId: String, val displayLabel: String) {
    MUSIC_HUB("music_hub", "Music Hub"), CINEMA("cinema", "Cinema"),
    VIDEO_YOUTUBE("video_youtube", "YouTube"), LIVE_TV("live_tv", "Live TV"),
    HERMES_AI("hermes_ai", "Hermes AI"), NEXSCORE("nexscore", "NexScore"),
    WEB_AMBIENT("web_ambient", "Web Ambient"), ;
    companion object {
        fun fromWire(value: String?): SharedSessionAppKind =
            entries.firstOrNull { it.wireId.equals(value?.trim(), ignoreCase = true) } ?: MUSIC_HUB
    }
}

enum class SharedPlaybackMode(val wireId: String, val displayLabel: String) {
    HOST_SPEAKER("host_speaker", "Host Speaker"), SYNCED("synced", "Synced Playback"), ;
    companion object {
        fun fromWire(value: String?): SharedPlaybackMode =
            entries.firstOrNull { it.wireId.equals(value?.trim(), ignoreCase = true) } ?: HOST_SPEAKER
    }
}

enum class SharedQueueMode(val wireId: String, val displayLabel: String) {
    FIFO("fifo", "FIFO"), ROUND_ROBIN("round_robin", "Round-Robin"), ;
    companion object {
        fun fromWire(value: String?): SharedQueueMode =
            entries.firstOrNull { it.wireId.equals(value?.trim(), ignoreCase = true) } ?: FIFO
    }
}

enum class SharedParticipantStatus(val wireId: String) {
    PENDING("pending"), ACTIVE("active"), KICKED("kicked"), ;
    companion object {
        fun fromWire(value: String?): SharedParticipantStatus =
            entries.firstOrNull { it.wireId.equals(value?.trim(), ignoreCase = true) } ?: PENDING
    }
}

enum class SharedSessionEventType(val wireId: String) {
    STATE_UPDATED("state_updated"), PARTICIPANT_JOINED("participant_joined"),
    PARTICIPANT_APPROVED("participant_approved"), PARTICIPANT_KICKED("participant_kicked"),
    PERMISSIONS_UPDATED("permissions_updated"), QUEUE_UPDATED("queue_updated"),
    PLAYBACK_UPDATED("playback_updated"), VOTE_TO_SKIP("vote_to_skip"),
    REACTION("reaction"), LINK_ROTATED("link_rotated"), SESSION_ENDED("session_ended"), ;
    companion object {
        fun fromWire(value: String?): SharedSessionEventType =
            entries.firstOrNull { it.wireId.equals(value?.trim(), ignoreCase = true) } ?: STATE_UPDATED
    }
}

data class SharedSessionPermissions(
    val queueView: Boolean = true,
    val queueAdd: Boolean = true,
    val queueRemoveOwn: Boolean = true,
    val queueRemoveAny: Boolean = false,
    val queueReorder: Boolean = false,
    val playbackPlayPause: Boolean = false,
    val playbackSkip: Boolean = false,
    val playbackSeek: Boolean = false,
    val volumeControl: Boolean = false,
) {
    fun applyOverrides(overrides: SharedSessionPermissionOverrides?): SharedSessionPermissions {
        if (overrides == null) return this
        return copy(
            queueView = overrides.queueView ?: queueView,
            queueAdd = overrides.queueAdd ?: queueAdd,
            queueRemoveOwn = overrides.queueRemoveOwn ?: queueRemoveOwn,
            queueRemoveAny = overrides.queueRemoveAny ?: queueRemoveAny,
            queueReorder = overrides.queueReorder ?: queueReorder,
            playbackPlayPause = overrides.playbackPlayPause ?: playbackPlayPause,
            playbackSkip = overrides.playbackSkip ?: playbackSkip,
            playbackSeek = overrides.playbackSeek ?: playbackSeek,
            volumeControl = overrides.volumeControl ?: volumeControl,
        )
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("queueView", queueView); put("queueAdd", queueAdd); put("queueRemoveOwn", queueRemoveOwn)
        put("queueRemoveAny", queueRemoveAny); put("queueReorder", queueReorder); put("playbackPlayPause", playbackPlayPause)
        put("playbackSkip", playbackSkip); put("playbackSeek", playbackSeek); put("volumeControl", volumeControl)
    }

    companion object {
        fun fromJson(json: JSONObject): SharedSessionPermissions = SharedSessionPermissions(
            queueView = json.optBoolAny("queueView", "queue_view", true),
            queueAdd = json.optBoolAny("queueAdd", "queue_add", true),
            queueRemoveOwn = json.optBoolAny("queueRemoveOwn", "queue_remove_own", true),
            queueRemoveAny = json.optBoolAny("queueRemoveAny", "queue_remove_any", false),
            queueReorder = json.optBoolAny("queueReorder", "queue_reorder", false),
            playbackPlayPause = json.optBoolAny("playbackPlayPause", "playback_play_pause", false),
            playbackSkip = json.optBoolAny("playbackSkip", "playback_skip", false),
            playbackSeek = json.optBoolAny("playbackSeek", "playback_seek", false),
            volumeControl = json.optBoolAny("volumeControl", "volume_control", false),
        )
    }
}

data class SharedSessionPermissionOverrides(
    val queueView: Boolean? = null,
    val queueAdd: Boolean? = null,
    val queueRemoveOwn: Boolean? = null,
    val queueRemoveAny: Boolean? = null,
    val queueReorder: Boolean? = null,
    val playbackPlayPause: Boolean? = null,
    val playbackSkip: Boolean? = null,
    val playbackSeek: Boolean? = null,
    val volumeControl: Boolean? = null,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        queueView?.let { put("queueView", it) }; queueAdd?.let { put("queueAdd", it) }
        queueRemoveOwn?.let { put("queueRemoveOwn", it) }; queueRemoveAny?.let { put("queueRemoveAny", it) }
        queueReorder?.let { put("queueReorder", it) }; playbackPlayPause?.let { put("playbackPlayPause", it) }
        playbackSkip?.let { put("playbackSkip", it) }; playbackSeek?.let { put("playbackSeek", it) }
        volumeControl?.let { put("volumeControl", it) }
    }

    companion object {
        fun fromJson(json: JSONObject): SharedSessionPermissionOverrides = SharedSessionPermissionOverrides(
            queueView = json.optBoolOrNull("queueView") ?: json.optBoolOrNull("queue_view"),
            queueAdd = json.optBoolOrNull("queueAdd") ?: json.optBoolOrNull("queue_add"),
            queueRemoveOwn = json.optBoolOrNull("queueRemoveOwn") ?: json.optBoolOrNull("queue_remove_own"),
            queueRemoveAny = json.optBoolOrNull("queueRemoveAny") ?: json.optBoolOrNull("queue_remove_any"),
            queueReorder = json.optBoolOrNull("queueReorder") ?: json.optBoolOrNull("queue_reorder"),
            playbackPlayPause = json.optBoolOrNull("playbackPlayPause") ?: json.optBoolOrNull("playback_play_pause"),
            playbackSkip = json.optBoolOrNull("playbackSkip") ?: json.optBoolOrNull("playback_skip"),
            playbackSeek = json.optBoolOrNull("playbackSeek") ?: json.optBoolOrNull("playback_seek"),
            volumeControl = json.optBoolOrNull("volumeControl") ?: json.optBoolOrNull("volume_control"),
        )
    }
}

data class SharedSessionConfig(
    val appKind: SharedSessionAppKind = SharedSessionAppKind.MUSIC_HUB,
    val playbackMode: SharedPlaybackMode = SharedPlaybackMode.HOST_SPEAKER,
    val queueMode: SharedQueueMode = SharedQueueMode.FIFO,
    val maxParticipants: Int = 12,
    val passwordRequired: Boolean = false,
    val knockToJoin: Boolean = false,
    val voteToSkipThreshold: Double = 0.5,
    val guestRateLimitPerMin: Int = 10,
    val idleTtlMinutes: Int = 120,
    val permissions: SharedSessionPermissions = SharedSessionPermissions(),
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("appKind", appKind.wireId); put("playbackMode", playbackMode.wireId); put("queueMode", queueMode.wireId)
        put("maxParticipants", maxParticipants.coerceIn(2, 50)); put("passwordRequired", passwordRequired)
        put("knockToJoin", knockToJoin); put("voteToSkipThreshold", voteToSkipThreshold.coerceIn(0.0, 1.0))
        put("guestRateLimitPerMin", guestRateLimitPerMin.coerceIn(1, 60))
        put("idleTtlMinutes", idleTtlMinutes.coerceIn(5, 1440)); put("permissions", permissions.toJson())
    }

    companion object {
        fun fromJson(json: JSONObject): SharedSessionConfig = SharedSessionConfig(
            appKind = SharedSessionAppKind.fromWire(json.optStrAny("appKind", "app_kind")),
            playbackMode = SharedPlaybackMode.fromWire(json.optStrAny("playbackMode", "playback_mode")),
            queueMode = SharedQueueMode.fromWire(json.optStrAny("queueMode", "queue_mode")),
            maxParticipants = json.optIntAny("maxParticipants", "max_participants", 12).coerceIn(2, 50),
            passwordRequired = json.optBoolAny("passwordRequired", "password_required", false),
            knockToJoin = json.optBoolAny("knockToJoin", "knock_to_join", false),
            voteToSkipThreshold = (json.optDoubleOrNull("voteToSkipThreshold") ?: json.optDoubleOrNull("vote_to_skip_threshold") ?: 0.5).coerceIn(0.0, 1.0),
            guestRateLimitPerMin = json.optIntAny("guestRateLimitPerMin", "guest_rate_limit_per_min", 10).coerceIn(1, 60),
            idleTtlMinutes = json.optIntAny("idleTtlMinutes", "idle_ttl_minutes", 120).coerceIn(5, 1440),
            permissions = json.optJSONObject("permissions")?.let(SharedSessionPermissions::fromJson) ?: SharedSessionPermissions(),
        )
    }
}

data class SharedSessionParticipant(
    val guestId: String,
    val displayName: String,
    val status: SharedParticipantStatus = SharedParticipantStatus.ACTIVE,
    val isHost: Boolean = false,
    val permissionOverrides: SharedSessionPermissionOverrides? = null,
    val joinedAtEpochMs: Long = System.currentTimeMillis(),
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("guestId", guestId); put("displayName", displayName); put("status", status.wireId); put("isHost", isHost)
        permissionOverrides?.let { put("permissionOverrides", it.toJson()) }
        put("joinedAtEpochMs", joinedAtEpochMs.coerceAtLeast(0L))
    }

    companion object {
        fun fromJson(json: JSONObject): SharedSessionParticipant = SharedSessionParticipant(
            guestId = json.optString("guestId", json.optString("guest_id")),
            displayName = json.optString("displayName", json.optString("display_name", "Guest")),
            status = SharedParticipantStatus.fromWire(json.optStringOrNull("status")),
            isHost = json.optBoolOrNull("isHost") ?: json.optBoolOrNull("is_host") ?: false,
            permissionOverrides = (json.optJSONObject("permissionOverrides") ?: json.optJSONObject("permission_overrides"))
                ?.let(SharedSessionPermissionOverrides::fromJson),
            joinedAtEpochMs = json.optLongOrNull("joinedAtEpochMs") ?: json.optLongOrNull("joined_at_epoch_ms") ?: 0L,
        )
    }
}

data class SharedSessionQueueItem(
    val id: String,
    val title: String,
    val artist: String = "",
    val artworkUrl: String? = null,
    val streamUrl: String? = null,
    val provider: String = "music_hub",
    val durationMs: Long = 0L,
    val addedByGuestId: String,
    val addedByName: String,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id); put("title", title); put("artist", artist)
        artworkUrl?.let { put("artworkUrl", it) }; streamUrl?.let { put("streamUrl", it) }
        put("provider", provider); put("durationMs", durationMs.coerceAtLeast(0L))
        put("addedByGuestId", addedByGuestId); put("addedByName", addedByName)
    }

    companion object {
        fun fromJson(json: JSONObject): SharedSessionQueueItem = SharedSessionQueueItem(
            id = json.optString("id"),
            title = json.optString("title", "Untitled"),
            artist = json.optString("artist"),
            artworkUrl = json.optStrAny("artworkUrl", "artwork_url"),
            streamUrl = json.optStrAny("streamUrl", "stream_url"),
            provider = json.optString("provider", "music_hub"),
            durationMs = json.optLongAny("durationMs", "duration_ms", 0L).coerceAtLeast(0L),
            addedByGuestId = json.optStrAny("addedByGuestId", "added_by_guest_id").orEmpty(),
            addedByName = json.optStrAny("addedByName", "added_by_name") ?: "Guest",
        )
    }
}

data class SharedSessionState(
    val sessionId: String,
    val shareToken: String,
    val title: String,
    val hostDeviceId: String,
    val hostName: String,
    val active: Boolean = true,
    val config: SharedSessionConfig = SharedSessionConfig(),
    val participants: List<SharedSessionParticipant> = emptyList(),
    val queue: List<SharedSessionQueueItem> = emptyList(),
    val queueIndex: Int = 0,
    val isPlaying: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val voteToSkipCount: Int = 0,
    val voteToSkipNeeded: Int = 0,
    val serverTimestampMs: Long = System.currentTimeMillis(),
    val expiresAtEpochMs: Long = 0L,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("sessionId", sessionId); put("shareToken", shareToken); put("title", title)
        put("hostDeviceId", hostDeviceId); put("hostName", hostName); put("active", active)
        put("config", config.toJson())
        put("participants", JSONArray().apply { participants.forEach { put(it.toJson()) } })
        put("queue", JSONArray().apply { queue.forEach { put(it.toJson()) } })
        put("queueIndex", queueIndex.coerceAtLeast(0)); put("isPlaying", isPlaying)
        put("positionMs", positionMs.coerceAtLeast(0L)); put("durationMs", durationMs.coerceAtLeast(0L))
        put("voteToSkipCount", voteToSkipCount.coerceAtLeast(0)); put("voteToSkipNeeded", voteToSkipNeeded.coerceAtLeast(0))
        put("serverTimestampMs", serverTimestampMs.coerceAtLeast(0L)); put("expiresAtEpochMs", expiresAtEpochMs.coerceAtLeast(0L))
    }

    companion object {
        fun fromJson(json: JSONObject): SharedSessionState = SharedSessionState(
            sessionId = json.optStrAny("sessionId", "session_id").orEmpty(),
            shareToken = json.optStrAny("shareToken", "share_token").orEmpty(),
            title = json.optString("title", "Shared Session"),
            hostDeviceId = json.optStrAny("hostDeviceId", "host_device_id").orEmpty(),
            hostName = json.optStrAny("hostName", "host_name") ?: "Host",
            active = json.optBoolOrNull("active") ?: true,
            config = json.optJSONObject("config")?.let(SharedSessionConfig::fromJson) ?: SharedSessionConfig(),
            participants = json.optJSONArray("participants")?.toObjectList()?.map(SharedSessionParticipant::fromJson).orEmpty(),
            queue = json.optJSONArray("queue")?.toObjectList()?.map(SharedSessionQueueItem::fromJson).orEmpty(),
            queueIndex = json.optIntAny("queueIndex", "queue_index", 0).coerceAtLeast(0),
            isPlaying = json.optBoolAny("isPlaying", "is_playing", false),
            positionMs = json.optLongAny("positionMs", "position_ms", 0L).coerceAtLeast(0L),
            durationMs = json.optLongAny("durationMs", "duration_ms", 0L).coerceAtLeast(0L),
            voteToSkipCount = json.optIntAny("voteToSkipCount", "vote_to_skip_count", 0).coerceAtLeast(0),
            voteToSkipNeeded = json.optIntAny("voteToSkipNeeded", "vote_to_skip_needed", 0).coerceAtLeast(0),
            serverTimestampMs = json.optLongAny("serverTimestampMs", "server_timestamp_ms", 0L).coerceAtLeast(0L),
            expiresAtEpochMs = json.optLongAny("expiresAtEpochMs", "expires_at_epoch_ms", 0L).coerceAtLeast(0L),
        )
    }
}

data class SharedSessionCreateRequest(
    val title: String,
    val hostDeviceId: String,
    val hostName: String,
    val config: SharedSessionConfig = SharedSessionConfig(),
    val password: String? = null,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("title", title)
        put("hostDeviceId", hostDeviceId)
        put("hostName", hostName)
        put("config", config.toJson())
        if (!password.isNullOrBlank()) put("password", password)
    }

    companion object {
        fun fromJson(json: JSONObject): SharedSessionCreateRequest = SharedSessionCreateRequest(
            title = json.optString("title", "Shared Session"),
            hostDeviceId = json.optString("hostDeviceId", json.optString("host_device_id")),
            hostName = json.optString("hostName", json.optString("host_name", "Host")),
            config = json.optJSONObject("config")?.let(SharedSessionConfig::fromJson) ?: SharedSessionConfig(),
            password = json.optStringOrNull("password"),
        )
    }
}

data class SharedSessionJoinRequest(
    val displayName: String,
    val password: String? = null,
    val deviceId: String? = null,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("displayName", displayName)
        if (!password.isNullOrBlank()) put("password", password)
        if (!deviceId.isNullOrBlank()) put("deviceId", deviceId)
    }

    companion object {
        fun fromJson(json: JSONObject): SharedSessionJoinRequest = SharedSessionJoinRequest(
            displayName = json.optString("displayName", json.optString("display_name", "Guest")),
            password = json.optStringOrNull("password"),
            deviceId = json.optStringOrNull("deviceId") ?: json.optStringOrNull("device_id"),
        )
    }
}

data class SharedSessionJoinPreview(
    val sessionId: String,
    val title: String,
    val hostName: String,
    val appKind: SharedSessionAppKind,
    val playbackMode: SharedPlaybackMode,
    val passwordRequired: Boolean,
    val knockToJoin: Boolean,
    val participantCount: Int,
    val maxParticipants: Int,
    val active: Boolean = true,
) {
    companion object {
        fun fromJson(json: JSONObject): SharedSessionJoinPreview = SharedSessionJoinPreview(
            sessionId = json.optString("sessionId", json.optString("session_id")),
            title = json.optString("title", "Shared Session"),
            hostName = json.optString("hostName", json.optString("host_name", "Host")),
            appKind = SharedSessionAppKind.fromWire(json.optStringOrNull("appKind") ?: json.optStringOrNull("app_kind")),
            playbackMode = SharedPlaybackMode.fromWire(json.optStringOrNull("playbackMode") ?: json.optStringOrNull("playback_mode")),
            passwordRequired = json.optBoolOrNull("passwordRequired") ?: json.optBoolOrNull("password_required") ?: false,
            knockToJoin = json.optBoolOrNull("knockToJoin") ?: json.optBoolOrNull("knock_to_join") ?: false,
            participantCount = (json.optIntOrNull("participantCount") ?: json.optIntOrNull("participant_count") ?: 0).coerceAtLeast(0),
            maxParticipants = (json.optIntOrNull("maxParticipants") ?: json.optIntOrNull("max_participants") ?: 12).coerceIn(2, 50),
            active = json.optBoolOrNull("active") ?: true,
        )
    }
}

data class SharedSessionJoinResponse(
    val guestId: String,
    val guestToken: String,
    val status: SharedParticipantStatus,
    val state: SharedSessionState? = null,
) {
    companion object {
        fun fromJson(json: JSONObject): SharedSessionJoinResponse = SharedSessionJoinResponse(
            guestId = json.optString("guestId", json.optString("guest_id")),
            guestToken = json.optString("guestToken", json.optString("guest_token")),
            status = SharedParticipantStatus.fromWire(json.optStringOrNull("status")),
            state = json.optJSONObject("state")?.let(SharedSessionState::fromJson),
        )
    }
}

data class SharedSessionEvent(
    val type: SharedSessionEventType,
    val sessionId: String,
    val timestampMs: Long = System.currentTimeMillis(),
    val actorId: String? = null,
    val message: String? = null,
    val emoji: String? = null,
    val state: SharedSessionState? = null,
    val participant: SharedSessionParticipant? = null,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("type", type.wireId); put("sessionId", sessionId); put("timestampMs", timestampMs.coerceAtLeast(0L))
        actorId?.let { put("actorId", it) }; message?.let { put("message", it) }; emoji?.let { put("emoji", it) }
        state?.let { put("state", it.toJson()) }; participant?.let { put("participant", it.toJson()) }
    }

    companion object {
        fun fromJson(json: JSONObject): SharedSessionEvent = SharedSessionEvent(
            type = SharedSessionEventType.fromWire(json.optStringOrNull("type")),
            sessionId = json.optString("sessionId", json.optString("session_id")),
            timestampMs = (json.optLongOrNull("timestampMs") ?: json.optLongOrNull("timestamp_ms") ?: 0L).coerceAtLeast(0L),
            actorId = json.optStringOrNull("actorId") ?: json.optStringOrNull("actor_id"),
            message = json.optStringOrNull("message"),
            emoji = json.optStringOrNull("emoji"),
            state = json.optJSONObject("state")?.let(SharedSessionState::fromJson),
            participant = json.optJSONObject("participant")?.let(SharedSessionParticipant::fromJson),
        )
    }
}

data class SharedSessionCatalogItem(
    val id: String,
    val title: String,
    val artist: String = "",
    val artworkUrl: String? = null,
    val streamUrl: String? = null,
    val provider: String = "music_hub",
    val durationMs: Long = 0L,
) {
    companion object {
        fun fromJson(json: JSONObject): SharedSessionCatalogItem = SharedSessionCatalogItem(
            id = json.optString("id"),
            title = json.optString("title", "Untitled"),
            artist = json.optString("artist"),
            artworkUrl = json.optStringOrNull("artworkUrl") ?: json.optStringOrNull("artwork_url"),
            streamUrl = json.optStringOrNull("streamUrl") ?: json.optStringOrNull("stream_url"),
            provider = json.optString("provider", "music_hub"),
            durationMs = (json.optLongOrNull("durationMs") ?: json.optLongOrNull("duration_ms") ?: 0L).coerceAtLeast(0L),
        )
    }
}
