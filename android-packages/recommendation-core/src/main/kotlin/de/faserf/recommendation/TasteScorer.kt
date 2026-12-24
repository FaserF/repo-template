// SPDX-License-Identifier: MIT
package de.faserf.recommendation

import kotlin.math.max
import kotlin.math.min

/**
 * Scores filtered recommendation candidates using Bayesian rating shrinkage, genre affinity,
 * metadata completeness, anime/series bonuses, and early-drop genre & franchise penalties.
 */
object TasteScorer {
    const val PRIOR_MEAN = 6.8
    const val CONFIDENCE_VOTES = 180.0
    const val UNKNOWN_VOTE_WEIGHT = 0.25
    const val MISSING_RATING_PENALTY = 0.8
    const val RATING_MULTIPLIER = 5.0
    const val GENRE_AFFINITY_WEIGHT = 26.0
    const val AFFINITY_SATURATION_DIVISOR = 2.2
    const val ANIME_AFFINITY_THRESHOLD = 0.35
    const val ANIME_BONUS = 6.0
    const val EARLY_DROP_GENRE_PENALTY_WEIGHT = 8.0
    const val EARLY_DROP_MAX_GENRE_PENALTY = 12.0
    const val EARLY_DROP_FRANCHISE_PENALTY = 30.0
    private const val MIN_FRANCHISE_KEY_LEN = 5

    fun bayesianRating(
        rating: Double?,
        voteCount: Int?,
        priorMean: Double = PRIOR_MEAN,
        confidenceVotes: Double = CONFIDENCE_VOTES,
    ): Double {
        if (rating == null || rating <= 0.0) {
            return priorMean - MISSING_RATING_PENALTY
        }
        if (voteCount == null || voteCount <= 0) {
            return (rating * UNKNOWN_VOTE_WEIGHT) + (priorMean * (1.0 - UNKNOWN_VOTE_WEIGHT))
        }
        val votes = max(0, voteCount).toDouble()
        return ((votes / (votes + confidenceVotes)) * rating) +
            ((confidenceVotes / (votes + confidenceVotes)) * priorMean)
    }

    fun computeGenreAffinity(
        candidateGenres: Collection<String>?,
        genreWeights: Map<String, Double>,
    ): Double {
        if (candidateGenres.isNullOrEmpty() || genreWeights.isEmpty()) return 0.0
        val canonical = RecommendationGenreHelpers.expandCanonicalGenres(candidateGenres)
        if (canonical.isEmpty()) return 0.0
        val maxWeight = genreWeights.values.maxOrNull() ?: 0.0
        if (maxWeight <= 0.0) return 0.0

        val normalizedWeights = genreWeights.entries.associate { it.key.lowercase() to it.value }
        var matched = 0.0
        for (genre in canonical) {
            val weight = normalizedWeights[genre.lowercase()] ?: 0.0
            matched += weight / maxWeight
        }
        return min(1.0, matched / AFFINITY_SATURATION_DIVISOR)
    }

    fun computeEarlyDropPenalty(
        candidate: RecommendationCandidate,
        taste: UserTasteSummary,
    ): Double {
        var penalty = 0.0
        if (taste.earlyDropGenrePenalties.isNotEmpty() && candidate.genres.isNotEmpty()) {
            val normalizedDrops = taste.earlyDropGenrePenalties.entries
                .associate { it.key.lowercase() to it.value }
            var rawDropSum = 0.0
            for (genre in RecommendationGenreHelpers.expandCanonicalGenres(candidate.genres)) {
                rawDropSum += normalizedDrops[genre.lowercase()] ?: 0.0
            }
            penalty += min(EARLY_DROP_MAX_GENRE_PENALTY, rawDropSum * EARLY_DROP_GENRE_PENALTY_WEIGHT)
        }
        val franchiseKey = RecommendationGenreHelpers.normalizeFranchiseKey(candidate.title)
        if (franchiseKey.length >= MIN_FRANCHISE_KEY_LEN && franchiseKey in taste.droppedFranchiseKeys) {
            penalty += EARLY_DROP_FRANCHISE_PENALTY
        }
        return penalty
    }

    fun score(
        candidate: RecommendationCandidate,
        taste: UserTasteSummary,
        config: RecommendationProfileConfig = RecommendationProfileConfig(),
    ): RankedRecommendation {
        val bayesian = bayesianRating(candidate.rating, candidate.voteCount)
        val genreAffinity = computeGenreAffinity(candidate.genres, taste.genreWeights)
        val isSeries = RecommendationGenreHelpers.isSeriesMediaType(candidate.mediaType)
        val isAnime = candidate.isAnime || RecommendationGenreHelpers.isLikelyAnime(
            genres = candidate.genres,
            originalLanguage = candidate.originalLanguage,
            source = candidate.metadataSource,
        )

        val completeness = (if (candidate.genres.isNotEmpty()) 6.0 else -8.0) +
            (if (!candidate.overview.isNullOrBlank()) 5.0 else -6.0) +
            (if (candidate.tmdbId != null && candidate.tmdbId > 0) 3.0 else 0.0) +
            (if (candidate.isLocalLibrary) 2.5 else 0.0)

        val animeBonus = if (isAnime && taste.animeAffinityRatio >= ANIME_AFFINITY_THRESHOLD) ANIME_BONUS else 0.0
        val episodeBonus = if (isSeries && candidate.episodeCount != null) {
            when {
                candidate.episodeCount >= max(10, config.minEpisodes) -> 3.0
                candidate.episodeCount < 4 -> -4.0
                else -> 0.0
            }
        } else {
            0.0
        }
        val yearBonus = when {
            candidate.year != null && candidate.year >= 2018 -> 2.5
            candidate.year != null && candidate.year >= 2010 -> 1.0
            else -> 0.0
        }
        val dropPenalty = if (config.earlyDropPenalty) computeEarlyDropPenalty(candidate, taste) else 0.0

        val totalScore = (bayesian * RATING_MULTIPLIER) +
            (genreAffinity * GENRE_AFFINITY_WEIGHT) +
            completeness +
            animeBonus +
            episodeBonus +
            yearBonus -
            dropPenalty

        return RankedRecommendation(
            candidate = candidate,
            score = totalScore,
            genreAffinity = genreAffinity,
            isAnime = isAnime,
            isSeries = isSeries,
            earlyDropPenaltyApplied = dropPenalty,
        )
    }

    fun rank(
        candidates: List<RecommendationCandidate>,
        taste: UserTasteSummary,
        config: RecommendationProfileConfig = RecommendationProfileConfig(),
    ): List<RankedRecommendation> =
        candidates.map { score(it, taste, config) }.sortedByDescending { it.score }
}
