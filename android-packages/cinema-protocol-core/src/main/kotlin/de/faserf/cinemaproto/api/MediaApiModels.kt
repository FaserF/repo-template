// SPDX-License-Identifier: MIT
package de.faserf.cinemaproto.api

import de.faserf.cinemaproto.vault.MediaServerKind

/**
 * Strongly typed library view returned by `/UserViews`.
 */
data class LibraryView(
    val id: String,
    val serverId: String,
    val name: String,
    val collectionType: String?,
    val itemCount: Int? = null,
    val primaryImageUrl: String? = null,
)

/**
 * Cross-server external provider identifiers used for deduplication and Seerr matching.
 */
data class ExternalIds(
    val tmdbId: String? = null,
    val tvdbId: String? = null,
    val imdbId: String? = null,
    val musicBrainzId: String? = null,
) {
    /**
     * Canonical deduplication keys ordered by match specificity.
     */
    fun dedupeKeys(kind: String, seasonNumber: Int? = null, episodeNumber: Int? = null): List<String> {
        val suffix = when {
            seasonNumber != null && episodeNumber != null -> ":s${seasonNumber}e$episodeNumber"
            seasonNumber != null -> ":s$seasonNumber"
            else -> ""
        }
        val normType = kind.lowercase()
        return buildList {
            if (!tmdbId.isNullOrBlank()) add("$normType:tmdb:$tmdbId$suffix")
            if (!tvdbId.isNullOrBlank()) add("$normType:tvdb:$tvdbId$suffix")
            if (!imdbId.isNullOrBlank()) add("$normType:imdb:$imdbId$suffix")
            if (!musicBrainzId.isNullOrBlank()) add("$normType:mb:$musicBrainzId$suffix")
        }
    }
}

/**
 * Detailed stream descriptor (video, audio, subtitle, or attachment).
 */
data class MediaStream(
    val index: Int,
    val type: String,
    val codec: String? = null,
    val title: String? = null,
    val displayTitle: String? = null,
    val language: String? = null,
    val width: Int? = null,
    val height: Int? = null,
    val bitRate: Long? = null,
    val bitDepth: Int? = null,
    val frameRate: Double? = null,
    val channels: Int? = null,
    val channelLayout: String? = null,
    val profile: String? = null,
    val videoRange: String? = null,
    val videoRangeType: String? = null,
    val videoDoViTitle: String? = null,
    val dvProfile: Int? = null,
    val isDefault: Boolean = false,
    val isForced: Boolean = false,
    val isExternal: Boolean = false,
    val isHearingImpaired: Boolean = false,
    val isTextSubtitle: Boolean = false,
    val deliveryUrl: String? = null,
)

/**
 * Playable file/version container attached to a media item.
 */
data class MediaSource(
    val id: String,
    val name: String? = null,
    val container: String? = null,
    val path: String? = null,
    val sizeBytes: Long? = null,
    val bitRate: Long? = null,
    val runTimeTicks: Long? = null,
    val supportsDirectPlay: Boolean = true,
    val supportsDirectStream: Boolean = true,
    val supportsTranscoding: Boolean = true,
    val protocol: String? = null,
    val directStreamUrl: String? = null,
    val streams: List<MediaStream> = emptyList(),
)

/**
 * Chapter marker inside a playable item.
 */
data class MediaChapter(
    val name: String,
    val startPositionMs: Long,
    val imageTag: String? = null,
)

/**
 * Person entry (actor, director, writer, guest star).
 */
data class MediaPerson(
    val id: String,
    val serverId: String,
    val name: String,
    val role: String? = null,
    val type: String? = null,
    val primaryImageUrl: String? = null,
)

/**
 * Unified Jellyfin / Emby media item model.
 */
data class MediaItem(
    val id: String,
    val serverId: String,
    val serverKind: MediaServerKind,
    val name: String,
    val type: String,
    val overview: String? = null,
    val productionYear: Int? = null,
    val premiereDate: String? = null,
    val officialRating: String? = null,
    val communityRating: Double? = null,
    val criticRating: Double? = null,
    val runTimeMs: Long? = null,
    val playbackPositionMs: Long = 0L,
    val played: Boolean = false,
    val isFavorite: Boolean = false,
    val playedPercentage: Double? = null,
    val seriesId: String? = null,
    val seriesName: String? = null,
    val seasonId: String? = null,
    val seasonName: String? = null,
    val indexNumber: Int? = null,
    val parentIndexNumber: Int? = null,
    val albumId: String? = null,
    val albumName: String? = null,
    val artists: List<String> = emptyList(),
    val genres: List<String> = emptyList(),
    val isFolder: Boolean = false,
    val externalIds: ExternalIds = ExternalIds(),
    val mediaSources: List<MediaSource> = emptyList(),
    val chapters: List<MediaChapter> = emptyList(),
    val people: List<MediaPerson> = emptyList(),
    val remoteTrailers: List<String> = emptyList(),
    val trickplay: List<TrickplayManifest> = emptyList(),
    val primaryImageUrl: String? = null,
    val backdropImageUrl: String? = null,
    val logoImageUrl: String? = null,
    val thumbImageUrl: String? = null,
    val seriesPrimaryImageUrl: String? = null,
    val parentThumbImageUrl: String? = null,
    val parentBackdropImageUrl: String? = null,
    val badges: MediaBadges = MediaBadges(),
    val lastPlayedDate: String? = null,
    val dateCreated: String? = null,
    val parentId: String? = null,
    val libraryName: String? = null,
)

/**
 * Deduplicated cross-server item preserving alternative playable copies on other servers.
 */
data class DeduplicatedItem<T>(
    val primary: T,
    val alternatives: List<T> = emptyList(),
    val matchKey: String? = null,
) {
    val allCopies: List<T>
        get() = listOf(primary) + alternatives
    val hasMultipleCopies: Boolean
        get() = alternatives.isNotEmpty()
}

/**
 * Paginated list response returned by Jellyfin/Emby browse and search endpoints.
 */
data class PagedResult<T>(
    val items: List<T>,
    val totalRecordCount: Int,
    val startIndex: Int,
)

/**
 * Alphabetical index count entry for jump-bar navigation.
 */
data class AlphaIndexCount(
    val letter: String,
    val count: Int,
)

/**
 * Sort orders supported by Jellyfin/Emby library queries.
 */
enum class MediaSortBy(val wireValue: String) {
    SORT_NAME("SortName"),
    DATE_CREATED("DateCreated"),
    PREMIERE_DATE("PremiereDate"),
    COMMUNITY_RATING("CommunityRating"),
    CRITIC_RATING("CriticRating"),
    RUNTIME("Runtime"),
    DATE_PLAYED("DatePlayed"),
    PLAY_COUNT("PlayCount"),
    RANDOM("Random"),
}

/**
 * Direction for library sorting.
 */
enum class MediaSortOrder(val wireValue: String) {
    ASCENDING("Ascending"),
    DESCENDING("Descending"),
}

/**
 * Filter and sort options for library browse queries.
 */
data class BrowseQueryOptions(
    val startIndex: Int = 0,
    val limit: Int = 50,
    val sortBy: MediaSortBy = MediaSortBy.SORT_NAME,
    val sortOrder: MediaSortOrder = MediaSortOrder.ASCENDING,
    val genres: List<String> = emptyList(),
    val years: List<Int> = emptyList(),
    val filters: List<String> = emptyList(),
    val nameStartsWith: String? = null,
    val recursive: Boolean = true,
    val includeItemTypes: List<String> = emptyList(),
    val fields: List<String> = DEFAULT_FIELDS,
) {
    companion object {
        val DEFAULT_FIELDS = listOf(
            "Overview",
            "Genres",
            "ProviderIds",
            "MediaSources",
            "Chapters",
            "People",
            "DateCreated",
            "PremiereDate",
            "ExternalUrls",
            "ParentId",
        )
    }
}

/**
 * Parsed codec, HDR, Dolby Vision, and immersive audio capability badges.
 */
data class MediaBadges(
    val resolutionLabel: String? = null,
    val videoCodec: String? = null,
    val bitDepth: Int? = null,
    val hdrLabel: String? = null,
    val hasDolbyVision: Boolean = false,
    val dolbyVisionProfile: Int? = null,
    val audioCodec: String? = null,
    val audioChannelsLabel: String? = null,
    val hasAtmos: Boolean = false,
    val hasDtsX: Boolean = false,
    val hasLosslessAudio: Boolean = false,
    val container: String? = null,
    val labels: List<String> = emptyList(),
)

/**
 * Media segment types (Intro/Credits skip markers) shared across Jellyfin & Emby.
 */
enum class MediaSegmentType(val wireValue: String) {
    INTRO("Intro"),
    OUTRO("Outro"),
    RECAP("Recap"),
    PREVIEW("Preview"),
    COMMERCIAL("Commercial"),
    UNKNOWN("Unknown"),
    ;

    companion object {
        fun fromWire(value: String?): MediaSegmentType =
            entries.firstOrNull { it.wireValue.equals(value?.trim(), ignoreCase = true) }
                ?: when (value?.trim()?.lowercase()) {
                    "credits", "ending" -> OUTRO
                    "previouslyon" -> RECAP
                    else -> UNKNOWN
                }
    }
}

/**
 * Skip/chapter segment interval in milliseconds.
 */
data class MediaSegment(
    val id: String,
    val type: MediaSegmentType,
    val startPositionMs: Long,
    val endPositionMs: Long,
    val source: String = "native",
)
