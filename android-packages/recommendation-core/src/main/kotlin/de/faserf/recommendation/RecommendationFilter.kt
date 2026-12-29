// SPDX-License-Identifier: MIT
package de.faserf.recommendation

/**
 * Filters recommendation candidates against watch history, tag/genre/language exclusions,
 * quality/year/episode thresholds, and franchise deduplication.
 */
object RecommendationFilter {
    private const val MIN_FRANCHISE_KEY_LEN = 5

    fun filter(
        candidates: List<RecommendationCandidate>,
        taste: UserTasteSummary,
        config: RecommendationProfileConfig,
        deduplicateFranchises: Boolean = true,
    ): List<RecommendationCandidate> {
        val excludedLangs = config.excludedLanguages
            .map { it.trim().lowercase() }
            .filter { it.isNotEmpty() }
            .toSet()
        val seenFranchises = linkedSetOf<String>()
        val result = mutableListOf<RecommendationCandidate>()

        for (candidate in candidates) {
            if (isExcluded(candidate, taste, config, excludedLangs)) {
                continue
            }
            if (deduplicateFranchises) {
                val franchiseKey = RecommendationGenreHelpers.normalizeFranchiseKey(candidate.title)
                if (franchiseKey.length >= MIN_FRANCHISE_KEY_LEN && !seenFranchises.add(franchiseKey)) {
                    continue
                }
            }
            result.add(candidate)
        }
        return result
    }

    fun isExcluded(
        candidate: RecommendationCandidate,
        taste: UserTasteSummary,
        config: RecommendationProfileConfig,
        excludedLangs: Set<String> = config.excludedLanguages.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet(),
    ): Boolean {
        if (RecommendationGenreHelpers.isJunkTitle(candidate.title)) {
            return true
        }
        if (RecommendationGenreHelpers.hasExcludedTag(candidate.tags, config.excludedTags)) {
            return true
        }
        if (RecommendationGenreHelpers.hasNoiseGenre(candidate.genres, config.excludedGenres)) {
            return true
        }
        if (excludedLangs.isNotEmpty()) {
            val lang = candidate.originalLanguage?.trim()?.lowercase()
            if (!lang.isNullOrEmpty() && lang in excludedLangs) {
                return true
            }
        }

        val titleKey = RecommendationGenreHelpers.normalizeTitleKey(candidate.title)
        val franchiseKey = RecommendationGenreHelpers.normalizeFranchiseKey(candidate.title)
        if (!candidate.hasNewEpisodesWithin30d) {
            if (config.excludeWatched && matchesAnyKey(titleKey, franchiseKey, taste.watchedKeys)) {
                return true
            }
            if (config.excludeInProgress && matchesAnyKey(titleKey, franchiseKey, taste.inProgressKeys)) {
                return true
            }
        }

        val rating = candidate.rating
        if (rating != null && config.minRating > 0.0 && rating < config.minRating) {
            return true
        }

        val year = candidate.year
        if (year != null) {
            if (config.minYear > 0 && year < config.minYear) return true
            if (config.maxYear > 0 && year > config.maxYear) return true
        }

        val isSeries = RecommendationGenreHelpers.isSeriesMediaType(candidate.mediaType)
        val episodeCount = candidate.episodeCount
        if (isSeries && config.minEpisodes > 0 && episodeCount != null && episodeCount < config.minEpisodes) {
            return true
        }

        return false
    }

    private fun matchesAnyKey(titleKey: String, franchiseKey: String, keys: Set<String>): Boolean {
        if (keys.isEmpty()) return false
        if (titleKey.isNotEmpty() && titleKey in keys) return true
        return franchiseKey.length >= MIN_FRANCHISE_KEY_LEN && franchiseKey in keys
    }
}
