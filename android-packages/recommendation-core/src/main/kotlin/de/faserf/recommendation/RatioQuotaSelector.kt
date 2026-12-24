// SPDX-License-Identifier: MIT
package de.faserf.recommendation

import kotlin.math.roundToInt

/**
 * 2D percentage quota selector balancing `seriesRatioPct` (series vs movies) and
 * `animeRatioPct` (anime vs non-anime), resolving `-1` from [UserTasteSummary] with a
 * 50% series fallback, graceful bucket backfill, and franchise deduplication.
 */
object RatioQuotaSelector {
    private const val AUTO_SENTINEL = -1
    private const val AUTO_SERIES_FALLBACK_PCT = 50
    private const val MIN_FRANCHISE_KEY_LEN = 5

    data class ResolvedQuotaTargets(
        val seriesRatioPct: Int,
        val animeRatioPct: Int,
        val targetSeriesAnime: Int,
        val targetSeriesNonAnime: Int,
        val targetMovieAnime: Int,
        val targetMovieNonAnime: Int,
    )

    fun resolveTargets(
        totalCount: Int,
        seriesRatioPct: Int,
        animeRatioPct: Int,
        taste: UserTasteSummary,
    ): ResolvedQuotaTargets {
        val safeTotal = totalCount.coerceAtLeast(0)
        val resolvedSeriesPct = when {
            seriesRatioPct >= 0 -> seriesRatioPct.coerceIn(0, 100)
            taste.hasHistory -> (taste.seriesAffinityRatio.coerceIn(0.0, 1.0) * 100.0).roundToInt()
            else -> AUTO_SERIES_FALLBACK_PCT
        }
        val resolvedAnimePct = when {
            animeRatioPct >= 0 -> animeRatioPct.coerceIn(0, 100)
            taste.hasHistory -> (taste.animeAffinityRatio.coerceIn(0.0, 1.0) * 100.0).roundToInt()
            else -> 0
        }

        val targetSeries = (safeTotal * (resolvedSeriesPct / 100.0)).roundToInt().coerceIn(0, safeTotal)
        val targetMovies = safeTotal - targetSeries
        val targetSeriesAnime = (targetSeries * (resolvedAnimePct / 100.0)).roundToInt().coerceIn(0, targetSeries)
        val targetSeriesNonAnime = targetSeries - targetSeriesAnime
        val targetMovieAnime = (targetMovies * (resolvedAnimePct / 100.0)).roundToInt().coerceIn(0, targetMovies)
        val targetMovieNonAnime = targetMovies - targetMovieAnime

        return ResolvedQuotaTargets(
            seriesRatioPct = resolvedSeriesPct,
            animeRatioPct = resolvedAnimePct,
            targetSeriesAnime = targetSeriesAnime,
            targetSeriesNonAnime = targetSeriesNonAnime,
            targetMovieAnime = targetMovieAnime,
            targetMovieNonAnime = targetMovieNonAnime,
        )
    }

    fun select(
        ranked: List<RankedRecommendation>,
        totalCount: Int,
        taste: UserTasteSummary,
        seriesRatioPct: Int = AUTO_SENTINEL,
        animeRatioPct: Int = AUTO_SENTINEL,
    ): List<RankedRecommendation> {
        if (totalCount <= 0 || ranked.isEmpty()) return emptyList()
        val sorted = ranked.sortedByDescending { it.score }
        val targets = resolveTargets(totalCount, seriesRatioPct, animeRatioPct, taste)

        val selected = mutableListOf<RankedRecommendation>()
        val selectedIndices = BooleanArray(sorted.size)
        val usedFranchises = linkedSetOf<String>()

        fun tryAdd(index: Int): Boolean {
            if (selected.size >= totalCount || selectedIndices[index]) return false
            val item = sorted[index]
            val franchiseKey = RecommendationGenreHelpers.normalizeFranchiseKey(item.candidate.title)
            if (franchiseKey.length >= MIN_FRANCHISE_KEY_LEN && !usedFranchises.add(franchiseKey)) {
                return false
            }
            selectedIndices[index] = true
            selected.add(item)
            return true
        }

        fun fillBucket(quota: Int, predicate: (RankedRecommendation) -> Boolean) {
            if (quota <= 0) return
            var taken = 0
            for (i in sorted.indices) {
                if (taken >= quota || selected.size >= totalCount) break
                if (!selectedIndices[i] && predicate(sorted[i]) && tryAdd(i)) {
                    taken++
                }
            }
        }

        // Phase 1: exact 2D buckets.
        fillBucket(targets.targetSeriesAnime) { it.isSeries && it.isAnime }
        fillBucket(targets.targetSeriesNonAnime) { it.isSeries && !it.isAnime }
        fillBucket(targets.targetMovieAnime) { !it.isSeries && it.isAnime }
        fillBucket(targets.targetMovieNonAnime) { !it.isSeries && !it.isAnime }

        // Phase 2: graceful backfill within same media type first, then remaining highest-scored items.
        if (selected.size < totalCount) {
            val targetSeriesTotal = targets.targetSeriesAnime + targets.targetSeriesNonAnime
            val currentSeries = selected.count { it.isSeries }
            val seriesDeficit = (targetSeriesTotal - currentSeries).coerceAtLeast(0)
            fillBucket(seriesDeficit) { it.isSeries }

            val targetMovieTotal = targets.targetMovieAnime + targets.targetMovieNonAnime
            val currentMovies = selected.count { !it.isSeries }
            val movieDeficit = (targetMovieTotal - currentMovies).coerceAtLeast(0)
            fillBucket(movieDeficit) { !it.isSeries }
        }

        if (selected.size < totalCount) {
            for (i in sorted.indices) {
                if (selected.size >= totalCount) break
                tryAdd(i)
            }
        }

        return selected
    }
}
