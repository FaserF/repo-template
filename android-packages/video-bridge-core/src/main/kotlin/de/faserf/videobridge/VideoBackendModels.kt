package de.faserf.videobridge

/**
 * Strict 4-tier runtime resolution order for video playback and feed integration.
 */
enum class VideoBackendTier(
    val priority: Int,
    val displayName: String,
    val supportsFinishOnEnded: Boolean,
    val supportsChannelsRefresh: Boolean,
    val supportsSearchProvider: Boolean,
) {
    SMARTTUBE(
        priority = 1,
        displayName = "SmartTube",
        supportsFinishOnEnded = true,
        supportsChannelsRefresh = true,
        supportsSearchProvider = true,
    ),
    MORPHE_YOUTUBE(
        priority = 2,
        displayName = "Morphe YouTube",
        supportsFinishOnEnded = false,
        supportsChannelsRefresh = false,
        supportsSearchProvider = false,
    ),
    REVANCED_YOUTUBE(
        priority = 3,
        displayName = "ReVanced YouTube",
        supportsFinishOnEnded = false,
        supportsChannelsRefresh = false,
        supportsSearchProvider = false,
    ),
    NEWPIPE_FAMILY(
        priority = 4,
        displayName = "NewPipe",
        supportsFinishOnEnded = false,
        supportsChannelsRefresh = false,
        supportsSearchProvider = false,
    ),
    OFFICIAL_YOUTUBE(
        priority = 5,
        displayName = "Official YouTube",
        supportsFinishOnEnded = false,
        supportsChannelsRefresh = false,
        supportsSearchProvider = false,
    ),
}

/**
 * Describes a discovered video backend installed on the current device.
 */
data class InstalledVideoBackend(
    val tier: VideoBackendTier,
    val packageName: String,
    val displayLabel: String,
    val searchAuthority: String? = null,
    val supportsFinishOnEnded: Boolean = tier.supportsFinishOnEnded,
    val supportsChannelsRefresh: Boolean = tier.supportsChannelsRefresh,
    val isTvVariant: Boolean = false,
)

/**
 * Normalized feed categories surfaced by the Video Virtual App and Home rows.
 */
enum class VideoFeedKind {
    RECOMMENDED,
    SUBSCRIPTIONS,
    HISTORY,
    PLAYLISTS,
    CHANNEL,
}

/**
 * Single playable video entry extracted from TV Preview Channels.
 */
data class VideoFeedItem(
    val id: String,
    val title: String,
    val subtitle: String? = null,
    val thumbnailUrl: String? = null,
    val playbackUrl: String,
    val videoId: String? = null,
    val channelName: String? = null,
    val durationMillis: Long? = null,
    val isLive: Boolean = false,
    val kind: VideoFeedKind = VideoFeedKind.RECOMMENDED,
    val sourcePackage: String = "",
)

/**
 * Grouped shelf of preview programs from a backend channel.
 */
data class VideoFeedShelf(
    val id: String,
    val title: String,
    val kind: VideoFeedKind,
    val sourcePackage: String,
    val items: List<VideoFeedItem>,
)

/**
 * Single search hit parsed from a backend search suggestion ContentProvider.
 */
data class VideoSearchResult(
    val id: String,
    val videoId: String?,
    val title: String,
    val description: String? = null,
    val thumbnailUrl: String? = null,
    val width: Int? = null,
    val height: Int? = null,
    val isLive: Boolean = false,
    val productionYear: Int? = null,
    val durationMillis: Long? = null,
    val sourcePackage: String = "",
    val playbackUrl: String = "",
)

/**
 * Lightweight metadata and transport snapshot of the active video MediaSession.
 */
data class VideoSessionSnapshot(
    val packageName: String,
    val title: String? = null,
    val artistOrChannel: String? = null,
    val albumArtUri: String? = null,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val isPlaying: Boolean = false,
    val playbackStateCode: Int = 0,
)

/**
 * Canonical runtime package IDs and integration constants across all 4 tiers.
 */
object VideoBridgePackages {
    val SMARTTUBE_PACKAGES: List<String> = listOf(
        "org.smarttube.stable",
        "org.smarttube.beta",
        "com.teamsmarttube.videomanager.tv",
        "com.liskovsoft.smarttubetv.beta",
        "com.liskovsoft.smarttubetv",
    )

    val MORPHE_YOUTUBE_PACKAGES: List<String> = listOf(
        "app.morphe.android.youtube",
        "morphe.android.youtube",
        "app.morphe.youtube",
    )

    val REVANCED_YOUTUBE_PACKAGES: List<String> = listOf(
        "app.revanced.android.youtube",
        "app.rvx.android.youtube",
        "com.rvx.android.youtube",
        "app.revanced.youtube",
        "com.vanced.android.youtube",
    )

    val NEWPIPE_FAMILY_PACKAGES: List<String> = listOf(
        "org.schabi.newpipe",
        "InfinityLoop1309.NewPipeEnhanced",
        "org.polymorphicshade.tubular",
        "com.github.libretube",
    )

    val OFFICIAL_YOUTUBE_PACKAGES: List<String> = listOf(
        "com.google.android.youtube.tv",
        "com.google.android.youtube",
        "com.google.android.youtube.tvkids",
    )

    val TV_VARIANT_PACKAGES: Set<String> = (
        SMARTTUBE_PACKAGES + listOf(
            "com.google.android.youtube.tv",
            "com.google.android.youtube.tvkids",
        )
    ).toSet()

    val ALL_VIDEO_PACKAGES: Set<String> = (
        SMARTTUBE_PACKAGES +
            MORPHE_YOUTUBE_PACKAGES +
            REVANCED_YOUTUBE_PACKAGES +
            NEWPIPE_FAMILY_PACKAGES +
            OFFICIAL_YOUTUBE_PACKAGES
    ).toSet()

    val MUSIC_PACKAGES: List<String> = listOf(
        "com.spotify.tv.android",
        "com.spotify.music",
        "com.google.android.apps.youtube.music",
        "com.google.android.apps.youtube.music.tv",
        "app.morphe.android.apps.youtube.music",
        "app.revanced.android.apps.youtube.music",
        "app.rvx.android.apps.youtube.music",
        "app.revanced.android.youtube.music",
    )

    val MORPHE_TOKENS: List<String> = listOf("morphe")
    val REVANCED_TOKENS: List<String> = listOf("revanced", "rvx", "vanced")

    const val SMARTTUBE_CHANNELS_RECEIVER: String =
        "com.liskovsoft.leanbackassistant.channels.UpdateChannelsReceiver"
    const val SMARTTUBE_CHANNELS_ACTION: String =
        "com.liskovsoft.leanbackassistant.channels.ACTION_UPDATE_CHANNELS"

    val SECTION_ACTIVITY_SIMPLE_NAMES: Map<VideoFeedKind, String> = mapOf(
        VideoFeedKind.SUBSCRIPTIONS to "SubscriptionsLauncherActivity",
        VideoFeedKind.HISTORY to "HistoryLauncherActivity",
        VideoFeedKind.PLAYLISTS to "PlaylistsLauncherActivity",
        VideoFeedKind.CHANNEL to "ChannelsLauncherActivity",
    )

    fun packagesForTier(tier: VideoBackendTier): List<String> = when (tier) {
        VideoBackendTier.SMARTTUBE -> SMARTTUBE_PACKAGES
        VideoBackendTier.MORPHE_YOUTUBE -> MORPHE_YOUTUBE_PACKAGES
        VideoBackendTier.REVANCED_YOUTUBE -> REVANCED_YOUTUBE_PACKAGES
        VideoBackendTier.NEWPIPE_FAMILY -> NEWPIPE_FAMILY_PACKAGES
        VideoBackendTier.OFFICIAL_YOUTUBE -> OFFICIAL_YOUTUBE_PACKAGES
    }
}
