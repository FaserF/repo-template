// SPDX-License-Identifier: MIT
package de.faserf.recommendation

/**
 * Detects previously completed or deeply watched series that have new regular episodes
 * within the Spec v2.0 `continuingNewEpisodes` recency window (30d standard, 60d extended
 * for favorites, rewatched, or >=90% prior completion), ignoring S00 specials, early drops,
 * and >45d hiatus gaps.
 */
object ContinuingSeriesDetector {
    const val IGNORE_SPECIALS_SEASON_ZERO: Boolean = true
    const val MIN_PLAYED_REGULAR_EPISODES: Int = 3
    const val MIN_PRIOR_COMPLETION_RATIO: Double = 0.7
    const val RECENT_WINDOW_DAYS: Int = 30
    const val EXTENDED_FAVORITE_WINDOW_DAYS: Int = 60
    const val EXTENDED_COMPLETION_THRESHOLD: Double = 0.9
    const val BULK_IMPORT_MAX_NEW_EPISODES: Int = 25
    const val BULK_IMPORT_UNWATCHED_BURST_MIN: Int = 10
    const val BULK_IMPORT_FULL_CATALOG_RATIO: Double = 0.8
    const val BULK_IMPORT_FULL_CATALOG_MIN: Int = 12

    fun evaluate(
        input: ContinuingSeriesInput,
        excludedTags: List<String> = emptyList(),
    ): ContinuingSeriesMatch {
        if (RecommendationGenreHelpers.hasExcludedTag(input.tags, excludedTags)) {
            return ContinuingSeriesMatch(
                title = input.title,
                eligible = false,
                newEpisodeCount = 0,
                windowDays = RECENT_WINDOW_DAYS,
                priorCompletionRatio = 0.0,
                reason = "excluded_tag",
            )
        }

        val regularCandidates = input.newRegularEpisodes.filter { ep ->
            (!IGNORE_SPECIALS_SEASON_ZERO || ep.season > 0) && ep.episode > 0
        }
        val existedBefore = (input.totalRegularEpisodes - regularCandidates.size).coerceAtLeast(0)
        val priorTotal = existedBefore.coerceAtLeast(input.playedRegularEpisodes)
        val priorCompletion = if (priorTotal > 0) {
            (input.playedRegularEpisodes.toDouble() / priorTotal).coerceIn(0.0, 1.0)
        } else {
            0.0
        }

        val isBulkImport = regularCandidates.size > BULK_IMPORT_MAX_NEW_EPISODES ||
            (regularCandidates.size >= BULK_IMPORT_UNWATCHED_BURST_MIN && existedBefore == 0) ||
            (input.totalRegularEpisodes >= BULK_IMPORT_FULL_CATALOG_MIN &&
                regularCandidates.size >= input.totalRegularEpisodes * BULK_IMPORT_FULL_CATALOG_RATIO)
        if (isBulkImport) {
            return ContinuingSeriesMatch(
                title = input.title,
                eligible = false,
                newEpisodeCount = 0,
                windowDays = RECENT_WINDOW_DAYS,
                priorCompletionRatio = priorCompletion,
                reason = "bulk_import_guard",
            )
        }

        val useExtendedWindow = input.isFavorite ||
            priorCompletion >= EXTENDED_COMPLETION_THRESHOLD ||
            input.maxEpisodePlayCount >= 2
        val windowDays = if (useExtendedWindow) EXTENDED_FAVORITE_WINDOW_DAYS else RECENT_WINDOW_DAYS

        if (input.playedRegularEpisodes < MIN_PLAYED_REGULAR_EPISODES) {
            return ContinuingSeriesMatch(
                title = input.title,
                eligible = false,
                newEpisodeCount = 0,
                windowDays = windowDays,
                priorCompletionRatio = priorCompletion,
                reason = "insufficient_played_episodes",
            )
        }

        if (priorCompletion < MIN_PRIOR_COMPLETION_RATIO) {
            return ContinuingSeriesMatch(
                title = input.title,
                eligible = false,
                newEpisodeCount = 0,
                windowDays = windowDays,
                priorCompletionRatio = priorCompletion,
                reason = "below_prior_completion_ratio",
            )
        }

        val qualifyingEpisodes = regularCandidates.filter { ep ->
            val ageDays = ep.addedDaysAgo ?: ep.premiereDaysAgo
            ageDays != null && ageDays >= 0.0 && ageDays <= windowDays.toDouble()
        }

        if (qualifyingEpisodes.isEmpty()) {
            return ContinuingSeriesMatch(
                title = input.title,
                eligible = false,
                newEpisodeCount = 0,
                windowDays = windowDays,
                priorCompletionRatio = priorCompletion,
                reason = "no_recent_regular_episodes",
            )
        }

        return ContinuingSeriesMatch(
            title = input.title,
            eligible = true,
            newEpisodeCount = qualifyingEpisodes.size,
            windowDays = windowDays,
            priorCompletionRatio = priorCompletion,
            reason = "continuing_new_episodes",
        )
    }

    fun detectAll(
        inputs: List<ContinuingSeriesInput>,
        excludedTags: List<String> = emptyList(),
    ): List<ContinuingSeriesMatch> = inputs.map { evaluate(it, excludedTags) }.filter { it.eligible }
}
