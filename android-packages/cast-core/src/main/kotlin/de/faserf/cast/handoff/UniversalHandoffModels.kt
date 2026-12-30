package de.faserf.cast.handoff

/**
 * Classifies content being handed off so target pickers only present compatible receivers.
 */
enum class HandoffContentKind(
    val requiresVideo: Boolean,
    val isMedia: Boolean = true,
    val supportsCastWebFallback: Boolean = true,
) {
    MUSIC_AUDIO(requiresVideo = false, isMedia = true, supportsCastWebFallback = true),
    VIDEO_YOUTUBE(requiresVideo = true, isMedia = true, supportsCastWebFallback = true),
    CINEMA_VIDEO(requiresVideo = true, isMedia = true, supportsCastWebFallback = true),
    LIVE_TV(requiresVideo = true, isMedia = true, supportsCastWebFallback = true),
    CAMERA_STREAM(requiresVideo = true, isMedia = true, supportsCastWebFallback = true),
    VIRTUAL_APP(requiresVideo = true, isMedia = false, supportsCastWebFallback = false),
    WEB_URL(requiresVideo = true, isMedia = false, supportsCastWebFallback = true),
    CLIPBOARD_TEXT(requiresVideo = false, isMedia = false, supportsCastWebFallback = false),
    SHARED_FILE(requiresVideo = false, isMedia = false, supportsCastWebFallback = false),
    SCREEN_MIRROR(requiresVideo = true, isMedia = true, supportsCastWebFallback = true),
    VOICE_CALL(requiresVideo = false, isMedia = false, supportsCastWebFallback = false),
    CONTINUITY_CAMERA(requiresVideo = true, isMedia = false, supportsCastWebFallback = false),
}

enum class HandoffProtocol(val badgeLabel: String, val priority: Int) {
    FASERF_PEER("FaserF Encrypted", priority = 0),
    SERVER_RELAY("Server Relay", priority = 1),
    GOOGLE_CAST("Google Cast", priority = 2),
    MATTER_CASTING("Matter Casting", priority = 3),
    AIRPLAY_2("AirPlay 2", priority = 4),
    DLNA_UPNP("DLNA / UPnP", priority = 5),
    HOME_ASSISTANT("Home Assistant", priority = 6),
}

enum class HandoffDeviceCategory {
    SPEAKER,
    SPEAKER_GROUP,
    TV_DISPLAY,
    PHONE_TABLET,
    DESKTOP,
}

data class HandoffTarget(
    val id: String,
    val name: String,
    val protocol: HandoffProtocol,
    val category: HandoffDeviceCategory,
    val host: String? = null,
    val port: Int? = null,
    val supportsAudio: Boolean,
    val supportsVideo: Boolean,
    val haEntityId: String? = null,
    val modelName: String? = null,
    val isPaired: Boolean = false,
    val isActiveOutput: Boolean = false,
    val roomName: String? = null,
    val isOnline: Boolean = true,
)

/**
 * Single protocol endpoint belonging to a deduplicated physical [HandoffDeviceGroup].
 */
data class HandoffTargetRoute(
    val targetId: String,
    val protocol: HandoffProtocol,
    val host: String? = null,
    val port: Int? = null,
    val haEntityId: String? = null,
    val supportsAudio: Boolean = true,
    val supportsVideo: Boolean = false,
    val isPaired: Boolean = false,
    val isActiveOutput: Boolean = false,
    val isOnline: Boolean = true,
    val rawTarget: HandoffTarget? = null,
)

/**
 * Deduplicated physical receiver bundling all compatible routes ranked by protocol priority.
 */
data class HandoffDeviceGroup(
    val groupId: String,
    val name: String,
    val category: HandoffDeviceCategory,
    val roomName: String? = null,
    val host: String? = null,
    val modelName: String? = null,
    val primaryRoute: HandoffTargetRoute,
    val routes: List<HandoffTargetRoute>,
    val supportsAudio: Boolean,
    val supportsVideo: Boolean,
    val isOnline: Boolean = true,
    val isActiveOutput: Boolean = false,
    val isPaired: Boolean = false,
)

/**
 * Cross-device live playback or app activity snapshot shown in pull/handoff pickers.
 */
data class LiveActivityRecord(
    val activityId: String,
    val deviceId: String,
    val deviceName: String,
    val kind: HandoffContentKind,
    val title: String,
    val subtitle: String = "",
    val artworkUrl: String? = null,
    val roomName: String? = null,
    val isPlaying: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val updatedAtMs: Long = 0L,
    val canPull: Boolean = true,
    val payload: UniversalHandoffPayload? = null,
    val deviceType: String = "",
    val appId: String = "",
    val appLabel: String = "",
    val active: Boolean = true,
)

/**
 * Synchronized watch/listen-together room state distributed across participants.
 */
data class TogetherRoomState(
    val roomId: String,
    val mediaKind: String,
    val itemId: String,
    val hostDeviceId: String,
    val title: String = "",
    val positionMs: Long = 0L,
    val isPlaying: Boolean = false,
    val participants: List<String> = emptyList(),
    val updatedAtMs: Long = 0L,
    val serverTimestampMs: Long = 0L,
)

/**
 * Payload carried across FaserF Peer Cast, Server Relay, Google Cast v2, DLNA, AirPlay, Matter,
 * and Home Assistant media players.
 */
data class UniversalHandoffPayload(
    val kind: HandoffContentKind,
    val title: String,
    val subtitle: String = "",
    val artworkUrl: String = "",
    val streamUrl: String = "",
    val contentType: String = "audio/mpeg",
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val isPlaying: Boolean = true,
    val serverId: String? = null,
    val itemId: String? = null,
    val mediaSourceId: String? = null,
    val videoId: String? = null,
    val trackIds: List<String> = emptyList(),
    val startIndex: Int = 0,
    val shuffle: Boolean = false,
    val repeatMode: String? = null,
    val provider: String? = null,
    val lyricsOffsetMs: Long = 0L,
    val paletteArgb: Int? = null,
    val sponsorBlock: Boolean = true,
    val tracksMetaJson: String? = null,
    val audioStreamIndex: Int? = null,
    val subtitleStreamIndex: Int? = null,
    val virtualAppId: String? = null,
    val virtualAppRoute: String? = null,
    val virtualAppStateJson: String? = null,
    val webUrl: String? = null,
    val clipboardText: String? = null,
    val fileName: String? = null,
    val fileMimeType: String? = null,
    val fileTransferUrl: String? = null,
    val multiRoomTargetIds: List<String> = emptyList(),
    val pullFromDeviceId: String? = null,
    val pauseSourceOnSuccess: Boolean = true,
    val togetherRoomId: String? = null,
)
