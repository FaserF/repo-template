// SPDX-License-Identifier: MIT
package de.faserf.cinemaproto.requests

import de.faserf.cinemaproto.api.MediaItem

/**
 * Supported Seerr media types.
 */
enum class SeerrMediaType(val wireName: String) {
    MOVIE("movie"),
    TV("tv"),
    PERSON("person"),
    UNKNOWN("unknown"),
    ;

    companion object {
        fun fromWire(value: String?): SeerrMediaType =
            entries.firstOrNull { it.wireName.equals(value?.trim(), ignoreCase = true) } ?: UNKNOWN
    }
}

/**
 * Official Seerr MediaInfo.status integer codes with inline UI display labels.
 */
enum class SeerrMediaStatus(val code: Int, val label: String) {
    UNKNOWN(1, "Not Requested"),
    PENDING(2, "Pending"),
    PROCESSING(3, "Processing"),
    PARTIALLY_AVAILABLE(4, "Partially Available"),
    AVAILABLE(5, "Available"),
    BLACKLISTED(6, "Blacklisted"),
    DELETED(7, "Deleted"),
    ;

    val isAvailableOrPartial: Boolean get() = this == AVAILABLE || this == PARTIALLY_AVAILABLE
    val isRequested: Boolean get() = this == PENDING || this == PROCESSING || isAvailableOrPartial

    companion object {
        fun fromCode(code: Int?): SeerrMediaStatus =
            entries.firstOrNull { it.code == code } ?: UNKNOWN
    }
}

/**
 * Summary item returned by Seerr trending, discover, popular, watchlist, and search endpoints.
 */
data class SeerrItem(
    val id: Int,
    val mediaType: SeerrMediaType,
    val title: String,
    val overview: String?,
    val releaseDate: String?,
    val year: Int?,
    val voteAverage: Double?,
    val posterUrl: String?,
    val backdropUrl: String?,
    val status: SeerrMediaStatus,
    val status4k: SeerrMediaStatus,
    val tmdbId: Int?,
    val tvdbId: Int?,
    val imdbId: String?,
)

/**
 * Per-season metadata & availability inside a Seerr TV show detail response.
 */
data class SeerrSeasonInfo(
    val seasonNumber: Int,
    val name: String,
    val episodeCount: Int,
    val airDate: String?,
    val status: SeerrMediaStatus,
    val status4k: SeerrMediaStatus,
)

/**
 * Full movie or TV detail record from Seerr `/api/v1/movie/{id}` or `/api/v1/tv/{id}`.
 */
data class SeerrMediaDetails(
    val item: SeerrItem,
    val runtimeMinutes: Int?,
    val genres: List<String>,
    val seasons: List<SeerrSeasonInfo> = emptyList(),
)

/**
 * Request submission payload supporting 1-click and advanced 4K/per-season/profile options.
 */
data class SeerrRequestPayload(
    val mediaType: SeerrMediaType,
    val mediaId: Int,
    val is4k: Boolean = false,
    val seasons: List<Int>? = null,
    val serverId: Int? = null,
    val profileId: Int? = null,
    val rootFolder: String? = null,
)

/**
 * Result returned after creating a Seerr media request.
 */
data class SeerrRequestResult(
    val requestId: Int,
    val mediaType: SeerrMediaType,
    val mediaId: Int,
    val status: SeerrMediaStatus,
    val is4k: Boolean,
    val requestedSeasons: List<Int>,
)

/**
 * Radarr or Sonarr server summary returned by Seerr `/api/v1/service/{radarr|sonarr}`.
 */
data class SeerrServiceServer(
    val id: Int,
    val name: String,
    val is4k: Boolean,
    val isDefault: Boolean,
    val activeProfileId: Int?,
    val activeDirectory: String?,
)

/**
 * External-ID match linking a Seerr discovery item back to connected Jellyfin/Emby items.
 */
data class SeerrAvailabilityMatch(
    val seerrItem: SeerrItem,
    val matchedLibraryItems: List<MediaItem>,
    val matchedBy: String?,
) {
    val isInLibrary: Boolean get() = matchedLibraryItems.isNotEmpty()
    val inlineStatusLabel: String
        get() = when {
            isInLibrary -> "Available in Library"
            seerrItem.status != SeerrMediaStatus.UNKNOWN -> seerrItem.status.label
            else -> "Not Requested"
        }
}
