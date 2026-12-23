package de.faserf.mediacore.sync

import de.faserf.mediacore.resolvers.SponsorBlockSegment

/**
 * First-class native audio source providers supported by FaserF Media Hub
 * and direct Jellyfin/Emby music integrations.
 */
enum class MusicSourceProvider(
    val apiKey: String,
    val displayName: String,
    val badgeLabel: String,
) {
    ALL("all", "All Sources", "ALL"),
    SPOTIFY("spotify", "Spotify", "SP"),
    YOUTUBE_MUSIC("youtube_music", "YouTube Music", "YTM"),
    SOUNDCLOUD("soundcloud", "SoundCloud", "SC"),
    JELLYFIN("jellyfin", "Jellyfin", "JF"),
    EMBY("emby", "Emby", "EM"),
    RADIO("radio", "Radio", "FM"),
    LOCAL("local", "Local", "LOC");

    companion object {
        fun fromRaw(raw: String?): MusicSourceProvider {
            val normalized = raw.orEmpty().trim().lowercase()
            if (normalized.isEmpty() || normalized == "all") return ALL
            return when {
                "spotify" in normalized -> SPOTIFY
                "youtube_music" in normalized ||
                    "ytmusic" in normalized ||
                    "yt_music" in normalized ||
                    "yt-music" in normalized ||
                    "youtube" in normalized ||
                    "innertube" in normalized -> YOUTUBE_MUSIC
                "soundcloud" in normalized || normalized == "sc" -> SOUNDCLOUD
                "jellyfin" in normalized -> JELLYFIN
                "emby" in normalized -> EMBY
                "radio" in normalized ||
                    "tunein" in normalized ||
                    "shoutcast" in normalized ||
                    "icecast" in normalized ||
                    "stream" in normalized -> RADIO
                "local" in normalized ||
                    "offline" in normalized ||
                    "flac" in normalized ||
                    "ncs_default" in normalized -> LOCAL
                else -> LOCAL
            }
        }
    }
}

/**
 * Standard library sections accepted by `GET /api/v1/library?section=...`.
 */
enum class MediaHubLibrarySection(val apiValue: String) {
    OVERVIEW("overview"),
    HOME("home"),
    PLAYLISTS("playlists"),
    LIKED("liked"),
    ALBUMS("albums"),
    ARTISTS("artists"),
    RECENT("recent"),
}

/**
 * Unified track/item model returned by Media Hub search, home shelves, library sections,
 * recent history, and AI mood recommendations.
 */
data class MediaHubTrack(
    val id: String,
    val title: String,
    val artist: String,
    val album: String = "",
    val subtitle: String = "",
    val artworkUrl: String = "",
    val durationMs: Long = 0L,
    val provider: MusicSourceProvider = MusicSourceProvider.LOCAL,
    val rawProvider: String = "",
    val itemType: String = "track",
    val isrc: String = "",
    val quality: String = "",
    val streamHintUrl: String = "",
    val hasLyrics: Boolean = false,
    val isLiked: Boolean = false,
    val videoId: String = "",
) {
    val badgeLabel: String
        get() = provider.badgeLabel

    val effectiveVideoId: String
        get() {
            if (videoId.isNotBlank()) return videoId
            val candidate = id.trim()
            return if (
                provider == MusicSourceProvider.YOUTUBE_MUSIC &&
                candidate.matches(YOUTUBE_ID_REGEX)
            ) {
                candidate
            } else {
                ""
            }
        }

    companion object {
        private val YOUTUBE_ID_REGEX = Regex("^[A-Za-z0-9_-]{11}$")
    }
}

/**
 * Home or library shelf grouping tracks, playlists, albums, or artists.
 */
data class MediaHubShelf(
    val id: String,
    val title: String,
    val layout: String = "horizontal",
    val items: List<MediaHubTrack> = emptyList(),
)

/**
 * Provider-aware search result payload from `GET /api/v1/search`.
 */
data class MediaHubSearchResult(
    val query: String,
    val sources: List<MusicSourceProvider> = emptyList(),
    val rawSources: List<String> = emptyList(),
    val items: List<MediaHubTrack> = emptyList(),
) {
    fun filterByProvider(provider: MusicSourceProvider): List<MediaHubTrack> =
        if (provider == MusicSourceProvider.ALL) items else items.filter { it.provider == provider }
}

/**
 * Recent history & liked tracks snapshot from `GET /api/v1/history/recent`.
 */
data class MediaHubHistoryResult(
    val recent: List<MediaHubTrack> = emptyList(),
    val liked: List<MediaHubTrack> = emptyList(),
)

/**
 * Word/syllable timing inside a synced lyric line.
 */
data class LyricsSyllable(
    val text: String,
    val startMs: Long,
    val endMs: Long,
)

/**
 * Line entry for synced (LRC/syllable) or plain lyrics.
 */
data class LyricsLine(
    val startMs: Long,
    val endMs: Long = 0L,
    val text: String,
    val romanization: String = "",
    val translation: String = "",
    val syllables: List<LyricsSyllable> = emptyList(),
) {
    val isSynced: Boolean
        get() = startMs >= 0L && (endMs > startMs || startMs > 0L)
}

/**
 * Resolved lyrics payload returned by Media Hub with optional sync offset.
 */
data class MediaHubLyrics(
    val trackId: String = "",
    val provider: String = "",
    val isSynced: Boolean = false,
    val offsetMs: Int = 0,
    val lines: List<LyricsLine> = emptyList(),
    val plainText: String = "",
    val meanings: String = "",
)

/**
 * Authenticated native playback stream target with optional Range-proxy fallback.
 * Never launches external third-party apps.
 */
data class ResolvedStream(
    val trackId: String,
    val provider: MusicSourceProvider,
    val url: String,
    val headers: Map<String, String> = emptyMap(),
    val quality: String = "auto",
    val bitrateKbps: Int = 0,
    val isProxied: Boolean = false,
    val isHls: Boolean = false,
    val mimeType: String = "",
    val proxyFallbackUrl: String = "",
)

/**
 * SponsorBlock skip segment model for YouTube Music tracks and music videos.
 */
data class SkipSegment(
    val category: String,
    val startMs: Long,
    val endMs: Long,
    val uuid: String = "",
    val actionType: String = "skip",
) {
    fun toCoreSegment(): SponsorBlockSegment =
        SponsorBlockSegment(category = category, startMs = startMs, endMs = endMs)
}
