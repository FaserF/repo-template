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
 * Library weighting classification defined by Spec v2.0 `libraryProportionality`.
 */
enum class LibraryWeightMode(val wireValue: String) {
    PRIMARY("primary"),
    DEDUP_ONLY("dedup_only"),
    EXCLUDED("excluded"),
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
    val subscribedStreamingProviders: List<String> = emptyList(),
    val excludeSubscribedProviders: Boolean = false,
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
    val maxPlayCount: Int = 0,
    val rewatchEpisodeCount: Int = 0,
    val libraryId: String? = null,
    val libraryName: String? = null,
    val libraryCollectionType: String? = null,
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
    val p25Year: Double? = null,
    val medianYear: Double? = null,
    val p75Year: Double? = null,
    val hasEraCurve: Boolean = false,
    val medianEpisodes: Double? = null,
    val animeMedianEpisodes: Double? = null,
    val liveMedianEpisodes: Double? = null,
    val hasLengthCurve: Boolean = false,
    val libraryWeights: Map<String, LibraryWeightResult> = emptyMap(),
    val explicitRatings: Map<String, Double> = emptyMap(),
    val preferredLanguages: Map<String, Double> = emptyMap(),
    val languageTaggedWatchCount: Int = 0,
    val favoritePeople: Set<String> = emptySet(),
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
    val libraryId: String? = null,
    val libraryName: String? = null,
    val libraryCollectionType: String? = null,
    val episodeRuntimeMin: Int? = null,
    val newRegularEpisodeCount: Int = 0,
    val hasNewEpisodesWithin30d: Boolean = false,
    val matchPercent: Int? = null,
    val streamingProviders: List<String> = emptyList(),
    val people: List<String> = emptyList(),
    val latestSeason: Int? = null,
    val latestEpisode: Int? = null,
    val latestAddedUtc: String? = null,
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
    val eraAffinityBonus: Double = 0.0,
    val lengthAffinityBonus: Double = 0.0,
    val libraryBoost: Double = 0.0,
    val matchPercent: Int? = null,
)

/**
 * Metadata describing a newly released or newly added episode for [ContinuingSeriesDetector].
 */
data class EpisodeReleaseInfo(
    val season: Int,
    val episode: Int,
    val addedDaysAgo: Double? = null,
    val premiereDaysAgo: Double? = null,
)

/**
 * Input describing a previously watched series with potentially new episodes.
 */
data class ContinuingSeriesInput(
    val title: String,
    val isAnime: Boolean = false,
    val isFavorite: Boolean = false,
    val lastPlayedDaysAgo: Double? = null,
    val playedRegularEpisodes: Int = 0,
    val totalRegularEpisodes: Int = 0,
    val maxEpisodePlayCount: Int = 1,
    val newRegularEpisodes: List<EpisodeReleaseInfo> = emptyList(),
    val newSpecialEpisodes: List<EpisodeReleaseInfo> = emptyList(),
    val tags: List<String> = emptyList(),
    val libraryId: String? = null,
)

/**
 * Evaluation result from [ContinuingSeriesDetector].
 */
data class ContinuingSeriesMatch(
    val title: String,
    val eligible: Boolean,
    val newEpisodeCount: Int,
    val windowDays: Int,
    val priorCompletionRatio: Double,
    val reason: String = "",
)

/**
 * Engagement metrics for a single media library consumed by [ProportionalLibraryWeighter].
 */
data class LibraryEngagementInput(
    val name: String,
    val collectionType: String = "",
    val watchedEpisodes: Int = 0,
    val watchedMovies: Int = 0,
    val id: String = "",
)

/**
 * Soft-proportional weight computed for a library by [ProportionalLibraryWeighter].
 */
data class LibraryWeightResult(
    val id: String,
    val name: String,
    val collectionType: String,
    val mode: LibraryWeightMode,
    val engagementUnits: Double,
    val effectiveShare: Double,
)

/**
 * Canonical 0-token evening quick-picker preset definition.
 */
data class EveningPreset(
    val id: String,
    val label: String,
    val mediaTypes: Set<String>,
    val animeOnly: Boolean = false,
    val maxEpisodeRuntimeMin: Int? = null,
    val minEpisodeCount: Int? = null,
    val minBayesianRating: Double? = null,
    val aliases: Set<String> = emptySet(),
)

/**
 * Payload returned by StreamHub's evening feed endpoint.
 */
data class EveningFeedPayload(
    val presetId: String,
    val items: List<RecommendationCandidate>,
    val continuingItems: List<RecommendationCandidate> = emptyList(),
    val signature: String = "",
    val generatedAtIso: String? = null,
    val stale: Boolean = false,
)

/**
 * Payload returned by StreamHub's weekly digest endpoint.
 */
data class WeeklyDigestPayload(
    val title: String,
    val summary: String,
    val items: List<RecommendationCandidate> = emptyList(),
    val generatedAtIso: String? = null,
    val periodStartIso: String? = null,
    val periodEndIso: String? = null,
)
