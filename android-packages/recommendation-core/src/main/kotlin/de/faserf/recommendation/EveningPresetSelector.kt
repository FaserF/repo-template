// SPDX-License-Identifier: MIT
package de.faserf.recommendation

/**
 * Canonical 0-token evening quick-picker presets aligned with Spec v2.1 `eveningQuickPresets`.
 */
object EveningPresetSelector {
    val ALL = EveningPreset(
        id = "all",
        label = "All Picks",
        mediaTypes = setOf("movie", "series"),
    )
    val CATCH_UP_NEW = EveningPreset(
        id = "catch_up_new",
        label = "New Episodes",
        mediaTypes = setOf("series"),
    )
    val ANIME = EveningPreset(
        id = "anime",
        label = "Anime",
        mediaTypes = setOf("movie", "series"),
        animeOnly = true,
        aliases = setOf("quick_anime"),
    )
    @Deprecated("Use ANIME (Spec v2.1 canonical preset id 'anime').", replaceWith = ReplaceWith("ANIME"))
    val QUICK_ANIME = ANIME
    val BINGE_SERIES = EveningPreset(
        id = "binge_series",
        label = "Binge Series",
        mediaTypes = setOf("series"),
        minEpisodeCount = 8,
    )
    val MOVIE_NIGHT = EveningPreset(
        id = "movie_night",
        label = "Movie Night",
        mediaTypes = setOf("movie"),
        minBayesianRating = 7.0,
    )
    val HIDDEN_GEMS = EveningPreset(
        id = "hidden_gems",
        label = "Hidden Gems",
        mediaTypes = setOf("movie", "series"),
        minBayesianRating = 7.2,
    )
    val SURPRISE = EveningPreset(
        id = "surprise",
        label = "Surprise",
        mediaTypes = setOf("movie", "series"),
    )

    val PRESETS: List<EveningPreset> = listOf(
        ALL,
        CATCH_UP_NEW,
        ANIME,
        BINGE_SERIES,
        MOVIE_NIGHT,
        HIDDEN_GEMS,
        SURPRISE,
    )

    private val PRESETS_BY_ID: Map<String, EveningPreset> = PRESETS.associateBy { it.id }

    fun normalizePresetId(presetId: String?): String {
        val key = presetId?.trim()?.lowercase().orEmpty()
        return if (key == "quick_anime") ANIME.id else key.ifEmpty { ALL.id }
    }

    fun findPreset(presetId: String?): EveningPreset {
        val key = normalizePresetId(presetId)
        return PRESETS_BY_ID[key] ?: ALL
    }

    fun matches(candidate: RecommendationCandidate, preset: EveningPreset): Boolean {
        val isSeries = RecommendationGenreHelpers.isSeriesMediaType(candidate.mediaType)
        val typeWire = if (isSeries) "series" else "movie"
        if (typeWire !in preset.mediaTypes) return false

        if (preset.id == CATCH_UP_NEW.id) {
            if (!candidate.hasNewEpisodesWithin30d && candidate.newRegularEpisodeCount <= 0) {
                return false
            }
        }

        if (preset.animeOnly) {
            val isAnime = candidate.isAnime || RecommendationGenreHelpers.isLikelyAnime(
                genres = candidate.genres,
                originalLanguage = candidate.originalLanguage,
                source = candidate.metadataSource,
            )
            if (!isAnime) return false
        }

        val maxRuntime = preset.maxEpisodeRuntimeMin
        if (maxRuntime != null && candidate.episodeRuntimeMin != null && candidate.episodeRuntimeMin > maxRuntime) {
            return false
        }

        val minEp = preset.minEpisodeCount
        if (minEp != null && (candidate.episodeCount == null || candidate.episodeCount < minEp)) {
            return false
        }

        val minRating = preset.minBayesianRating
        if (minRating != null) {
            val bayesian = TasteScorer.bayesianRating(candidate.rating, candidate.voteCount)
            if (bayesian < minRating) return false
        }

        return true
    }

    fun select(
        candidates: List<RecommendationCandidate>,
        presetId: String?,
        taste: UserTasteSummary? = null,
        config: RecommendationProfileConfig = RecommendationProfileConfig(),
        limit: Int = 20,
    ): List<RecommendationCandidate> {
        if (limit <= 0 || candidates.isEmpty()) return emptyList()
        val preset = findPreset(presetId)
        val matching = candidates.filter { matches(it, preset) }
        if (taste == null) {
            return matching.take(limit)
        }
        return TasteScorer.rank(matching, taste, config)
            .take(limit)
            .map { it.candidate }
    }
}
