// SPDX-License-Identifier: MIT
package de.faserf.recommendation

/**
 * Default genres excluded from recommendations unless explicitly requested.
 */
val DEFAULT_NOISE_GENRES: List<String> = listOf(
    "News",
    "Talk",
    "Reality",
    "Soap",
    "Kids",
    "Variety",
    "Game Show",
    "Documentary",
)

/**
 * Strategy for fetching recommendation candidates.
 */
enum class RecommendationSourceMode(val wireValue: String) {
    HYBRID("hybrid"),
    STREAMHUB("streamhub"),
    LOCAL("local"),
    SEERR("seerr");

    companion object {
        fun fromWire(raw: String?): RecommendationSourceMode =
            entries.firstOrNull { it.wireValue.equals(raw?.trim(), ignoreCase = true) } ?: HYBRID
    }
}

/**
 * Profile configuration using public Auto defaults (no personal ratios or tags).
 *
 * `seriesRatioPct` and `animeRatioPct` accept `-1` for Auto (inferred from watch history)
 * or explicit percentages in `0..100`.
 */
data class RecommendationProfileConfig(
    val seriesRatioPct: Int = -1,
    val animeRatioPct: Int = -1,
    val excludeWatched: Boolean = true,
    val excludeInProgress: Boolean = true,
    val earlyDropPenalty: Boolean = true,
    val minRating: Double = 6.8,
    val minEpisodes: Int = 6,
    val minYear: Int = 0,
    val maxYear: Int = 0,
    val excludedTags: List<String> = emptyList(),
    val excludedGenres: List<String> = DEFAULT_NOISE_GENRES,
    val excludedLanguages: List<String> = emptyList(),
    val manualScrollPauseSec: Int = 20,
    val sourceMode: RecommendationSourceMode = RecommendationSourceMode.HYBRID,
)

/**
 * Normalized watch-history entry for a movie or series consumed by [WatchDepthAnalyzer].
 */
data class WatchHistoryEntry(
    val title: String,
    val mediaType: String,
    val genres: List<String> = emptyList(),
    val tags: List<String> = emptyList(),
    val tmdbId: Int? = null,
    val year: Int? = null,
    val isAnime: Boolean = false,
    val isFavorite: Boolean = false,
    val isPlayed: Boolean = false,
    val playCount: Int = 0,
    val playedEpisodes: Int = 0,
    val totalEpisodes: Int = 0,
    val hasPartialPlayback: Boolean = false,
    val lastPlayedEpochMs: Long? = null,
    val originalLanguage: String? = null,
    val path: String? = null,
    val isPrimaryLibrary: Boolean = true,
)

/**
 * Aggregated user taste profile derived from watch history.
 */
data class UserTasteSummary(
    val genreWeights: Map<String, Double> = emptyMap(),
    val earlyDropGenrePenalties: Map<String, Double> = emptyMap(),
    val droppedFranchiseKeys: Set<String> = emptySet(),
    val watchedKeys: Set<String> = emptySet(),
    val inProgressKeys: Set<String> = emptySet(),
    val seriesAffinityRatio: Double = 0.5,
    val animeAffinityRatio: Double = 0.0,
    val completedHits: List<String> = emptyList(),
    val inProgressTitles: List<String> = emptyList(),
    val droppedEarly: List<String> = emptyList(),
    val hasHistory: Boolean = false,
)

/**
 * Candidate media item eligible for filtering, taste scoring, and quota selection.
 */
data class RecommendationCandidate(
    val id: String,
    val title: String,
    val mediaType: String,
    val genres: List<String> = emptyList(),
    val tags: List<String> = emptyList(),
    val tmdbId: Int? = null,
    val year: Int? = null,
    val rating: Double? = null,
    val voteCount: Int? = null,
    val episodeCount: Int? = null,
    val overview: String? = null,
    val posterUrl: String? = null,
    val originalLanguage: String? = null,
    val isAnime: Boolean = false,
    val isLocalLibrary: Boolean = false,
    val reason: String = "",
    val metadataSource: String = "local",
    val slug: String = "",
)

/**
 * Scored recommendation candidate with score breakdown and bucket classification.
 */
data class RankedRecommendation(
    val candidate: RecommendationCandidate,
    val score: Double,
    val genreAffinity: Double,
    val isAnime: Boolean,
    val isSeries: Boolean,
    val earlyDropPenaltyApplied: Double = 0.0,
)
