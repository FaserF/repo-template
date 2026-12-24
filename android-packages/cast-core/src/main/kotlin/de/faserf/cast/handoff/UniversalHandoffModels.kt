package de.faserf.cast.handoff

/**
 * Classifies content being handed off so target pickers only present compatible receivers.
 */
enum class HandoffContentKind(val requiresVideo: Boolean) {
    MUSIC_AUDIO(requiresVideo = false),
    VIDEO_YOUTUBE(requiresVideo = true),
    CINEMA_VIDEO(requiresVideo = true),
    LIVE_TV(requiresVideo = true),
    CAMERA_STREAM(requiresVideo = true),
}

enum class HandoffProtocol(val badgeLabel: String) {
    FASERF_PEER("FaserF Encrypted"),
    GOOGLE_CAST("Google Cast"),
    HOME_ASSISTANT("Home Assistant"),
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
)

/**
 * Payload carried across FaserF Peer Cast, Google Cast v2, and Home Assistant media players.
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
)
