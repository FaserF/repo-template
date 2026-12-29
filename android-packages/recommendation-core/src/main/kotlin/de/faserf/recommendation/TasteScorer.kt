// SPDX-License-Identifier: MIT
package de.faserf.recommendation

import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min

/**
 * Scores filtered recommendation candidates using Bayesian rating shrinkage, genre affinity,
 * metadata completeness, anime/series bonuses, Spec v2.0 era/length affinity curves,
 * proportional library share boosts, and early-drop genre & franchise penalties.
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

    // Spec v2.0 era & length affinity curve parameters.
    const val YEAR_MAX_BONUS = 3.0
    const val YEAR_MIN_PENALTY = -2.0
    const val YEAR_MIN_IQR = 4.0
    const val YEAR_IQR_MULTIPLIER = 1.5
    const val EPISODE_MAX_BONUS = 3.0
    const val EPISODE_MIN_PENALTY = -3.0
    const val EPISODE_LOG_SPREAD = 2.5

    const val EXPLICIT_POSITIVE_THRESHOLD = 8.0
    const val EXPLICIT_NEGATIVE_THRESHOLD = 5.5
    const val EXPLICIT_POSITIVE_BOOST = 4.5
    const val EXPLICIT_NEGATIVE_PENALTY = -6.0
    const val LANGUAGE_UNMATCHED_PENALTY = -4.5
    const val SUBSCRIBED_PROVIDER_DEMOTE_PENALTY = -3.5

    fun computeMatchPercent(score: Double, minScore: Double, maxScore: Double): Int {
        if (score.isNaN() || score.isInfinite()) return 55
        if (maxScore <= minScore) return score.toInt().coerceIn(55, 99)
        val ratio = ((score - minScore) / (maxScore - minScore)).coerceIn(0.0, 1.0)
        return kotlin.math.round(55.0 + (ratio * 44.0)).toInt()
    }

    private val LN_2 = ln(2.0)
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

    /**
     * Smooth era affinity curve anchored at user release-year quantiles (`p25`, `median`, `p75`).
     */
    fun computeEraCurveBonus(
        candidateYear: Int?,
        p25Year: Double,
        medianYear: Double,
        p75Year: Double,
    ): Double {
        if (candidateYear == null || candidateYear <= 0) return 0.0
        val iqr = max(YEAR_MIN_IQR, p75Year - p25Year)
        val spread = iqr * YEAR_IQR_MULTIPLIER
        val distance = abs(candidateYear.toDouble() - medianYear)
        val t = min(1.0, distance / spread)
        return YEAR_MAX_BONUS - ((YEAR_MAX_BONUS - YEAR_MIN_PENALTY) * t)
    }

    /**
     * Smooth log2 episode-length affinity curve centered on user median episode count.
     */
    fun computeLengthCurveBonus(
        candidateEpisodes: Int?,
        medianEpisodes: Double,
    ): Double {
        if (candidateEpisodes == null || candidateEpisodes <= 0 || medianEpisodes <= 0.0) return 0.0
        val log2Distance = abs(ln(candidateEpisodes.toDouble() / medianEpisodes) / LN_2)
        val raw = EPISODE_MAX_BONUS - ((log2Distance / EPISODE_LOG_SPREAD) * EPISODE_MAX_BONUS)
        return max(EPISODE_MIN_PENALTY, raw)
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

        val useLengthCurve = taste.hasLengthCurve && isSeries && candidate.episodeCount != null
        val lengthCurveBonus = if (useLengthCurve) {
            val medianEp = when {
                isAnime && taste.animeMedianEpisodes != null -> taste.animeMedianEpisodes
                !isAnime && taste.liveMedianEpisodes != null -> taste.liveMedianEpisodes
                else -> taste.medianEpisodes
            }
            if (medianEp != null && medianEp > 0.0) {
                computeLengthCurveBonus(candidate.episodeCount, medianEp)
            } else {
                0.0
            }
        } else {
            0.0
        }
        val episodeBonus = if (useLengthCurve) {
            lengthCurveBonus
        } else if (isSeries && candidate.episodeCount != null) {
            when {
                candidate.episodeCount >= max(10, config.minEpisodes) -> 3.0
                candidate.episodeCount < 4 -> -4.0
                else -> 0.0
            }
        } else {
            0.0
        }

        val useEraCurve = taste.hasEraCurve &&
            taste.p25Year != null &&
            taste.medianYear != null &&
            taste.p75Year != null
        val eraCurveBonus = if (useEraCurve) {
            computeEraCurveBonus(candidate.year, taste.p25Year, taste.medianYear, taste.p75Year)
        } else {
            0.0
        }
        val yearBonus = if (useEraCurve) {
            eraCurveBonus
        } else {
            when {
                candidate.year != null && candidate.year >= 2018 -> 2.5
                candidate.year != null && candidate.year >= 2010 -> 1.0
                else -> 0.0
            }
        }

        val libraryBoost = computeCandidateLibraryBoost(candidate, taste)
        val dropPenalty = if (config.earlyDropPenalty) computeEarlyDropPenalty(candidate, taste) else 0.0

        var explicitAdj = 0.0
        if (taste.explicitRatings.isNotEmpty()) {
            val tmdbKey = candidate.tmdbId?.takeIf { it > 0 }?.let { "tmdb:${candidate.mediaType}:$it" }
            val titleKey = RecommendationGenreHelpers.normalizeTitleKey(candidate.title)
            val franchiseKey = RecommendationGenreHelpers.normalizeFranchiseKey(candidate.title)
            val explicit = (if (tmdbKey != null) taste.explicitRatings[tmdbKey] else null)
                ?: taste.explicitRatings[titleKey]
                ?: (if (franchiseKey.length >= MIN_FRANCHISE_KEY_LEN) taste.explicitRatings[franchiseKey] else null)
            if (explicit != null) {
                explicitAdj = when {
                    explicit >= EXPLICIT_POSITIVE_THRESHOLD -> EXPLICIT_POSITIVE_BOOST
                    explicit <= EXPLICIT_NEGATIVE_THRESHOLD -> EXPLICIT_NEGATIVE_PENALTY
                    else -> 0.0
                }
            }
        }

        val langAdj = if (
            taste.preferredLanguages.isNotEmpty() &&
            taste.languageTaggedWatchCount >= 5 &&
            !candidate.originalLanguage.isNullOrBlank()
        ) {
            val lang = candidate.originalLanguage.trim().lowercase()
            if (lang.length >= 2 && lang !in taste.preferredLanguages) LANGUAGE_UNMATCHED_PENALTY else 0.0
        } else {
            0.0
        }

        val providerAdj = if (
            !config.excludeSubscribedProviders &&
            config.subscribedStreamingProviders.isNotEmpty() &&
            candidate.streamingProviders.isNotEmpty()
        ) {
            val subSet = config.subscribedStreamingProviders.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet()
            if (candidate.streamingProviders.any { it.trim().lowercase() in subSet }) SUBSCRIBED_PROVIDER_DEMOTE_PENALTY else 0.0
        } else {
            0.0
        }

        val totalScore = (bayesian * RATING_MULTIPLIER) +
            (genreAffinity * GENRE_AFFINITY_WEIGHT) +
            completeness +
            animeBonus +
            episodeBonus +
            yearBonus +
            libraryBoost +
            explicitAdj +
            langAdj +
            providerAdj -
            dropPenalty

        return RankedRecommendation(
            candidate = candidate,
            score = totalScore,
            genreAffinity = genreAffinity,
            isAnime = isAnime,
            isSeries = isSeries,
            earlyDropPenaltyApplied = dropPenalty,
            eraAffinityBonus = eraCurveBonus,
            lengthAffinityBonus = lengthCurveBonus,
            libraryBoost = libraryBoost,
        )
    }

    fun rank(
        candidates: List<RecommendationCandidate>,
        taste: UserTasteSummary,
        config: RecommendationProfileConfig = RecommendationProfileConfig(),
    ): List<RankedRecommendation> {
        val sorted = candidates.map { score(it, taste, config) }.sortedByDescending { it.score }
        if (sorted.isEmpty()) return sorted
        val minScore = sorted.minOf { it.score }
        val maxScore = sorted.maxOf { it.score }
        return sorted.map { r ->
            val pct = r.candidate.matchPercent ?: computeMatchPercent(r.score, minScore, maxScore)
            r.copy(matchPercent = pct)
        }
    }

    private fun computeCandidateLibraryBoost(
        candidate: RecommendationCandidate,
        taste: UserTasteSummary,
    ): Double {
        if (taste.libraryWeights.isEmpty()) return 0.0
        val libKey = candidate.libraryId?.trim().orEmpty().ifEmpty { candidate.libraryName?.trim().orEmpty() }
        if (libKey.isEmpty()) return 0.0
        val weight = taste.libraryWeights[libKey]
            ?: taste.libraryWeights.values.firstOrNull { it.name.equals(libKey, ignoreCase = true) }
            ?: return 0.0
        val maxShare = taste.libraryWeights.values
            .filter { it.mode != LibraryWeightMode.EXCLUDED }
            .maxOfOrNull { it.effectiveShare } ?: 0.0
        return ProportionalLibraryWeighter.computeLibraryBoost(weight, maxShare)
    }
}
