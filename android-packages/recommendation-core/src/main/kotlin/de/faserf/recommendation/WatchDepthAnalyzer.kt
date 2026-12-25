// SPDX-License-Identifier: MIT
package de.faserf.recommendation

import kotlin.math.min
import kotlin.math.round

/**
 * Analyzes watch history to compute taste weights, recency boosts, watch-depth bonuses,
 * early-drop penalties, exclusion keys, and inferred series/anime ratios.
 */
object WatchDepthAnalyzer {
    private const val MS_PER_DAY = 86_400_000.0
    private const val STALE_DROP_DAYS = 45.0
    private const val EPISODE_DEPTH_PER_EP = 0.6
    private const val EPISODE_DEPTH_CAP = 80
    private const val COMPLETION_RATIO_WEIGHT = 25.0
    private const val SERIES_MAX_PLAY_EXTRA_BONUS = 10.0
    private const val SERIES_MAX_PLAY_EXTRA_CAP = 4
    private const val REWATCH_EPISODE_BONUS = 0.75
    private const val REWATCH_EPISODE_CAP = 20
    private const val MIN_SAMPLES_FOR_CURVE = 3
    private const val MAX_TRACKED_GENRES = 15
    private const val MIN_FRANCHISE_KEY_LEN = 5

    private data class EngagedHit(
        val score: Double,
        val label: String,
        val isSeries: Boolean,
        val isAnime: Boolean,
        val isEmptyShell: Boolean,
        val genres: List<String>,
        val year: Int? = null,
        val totalEpisodes: Int = 0,
    )

    fun analyze(
        history: List<WatchHistoryEntry>,
        excludedTags: List<String> = emptyList(),
        nowEpochMs: Long = System.currentTimeMillis(),
    ): UserTasteSummary {
        val hits = mutableListOf<EngagedHit>()
        val inProgressTitles = mutableListOf<Pair<Long, String>>()
        val droppedEarly = mutableListOf<String>()
        val watchedKeys = linkedSetOf<String>()
        val inProgressKeys = linkedSetOf<String>()
        val droppedFranchiseKeys = linkedSetOf<String>()
        val dropGenrePenalties = linkedMapOf<String, Double>()

        for (entry in history) {
            if (RecommendationGenreHelpers.hasExcludedTag(entry.tags, excludedTags)) {
                continue
            }
            val cleanTitle = RecommendationGenreHelpers.cleanDisplayTitle(entry.title)
            if (cleanTitle.isEmpty()) continue
            val titleKey = RecommendationGenreHelpers.normalizeTitleKey(cleanTitle)
            val franchiseKey = RecommendationGenreHelpers.normalizeFranchiseKey(cleanTitle)
            val isSeries = RecommendationGenreHelpers.isSeriesMediaType(entry.mediaType)
            val isAnime = entry.isAnime || RecommendationGenreHelpers.isLikelyAnime(
                genres = entry.genres,
                originalLanguage = entry.originalLanguage,
                path = entry.path,
            )
            val label = if (entry.year != null) "$cleanTitle (${entry.year})" else cleanTitle
            val daysSince = entry.lastPlayedEpochMs?.let { (nowEpochMs - it) / MS_PER_DAY }
            val recencyBoost = computeRecencyBoost(daysSince)
            val primaryBonus = if (entry.isPrimaryLibrary) 5.0 else 0.0

            if (!isSeries) {
                classifyMovie(
                    entry = entry,
                    label = label,
                    titleKey = titleKey,
                    franchiseKey = franchiseKey,
                    isAnime = isAnime,
                    daysSince = daysSince,
                    recencyBoost = recencyBoost,
                    primaryBonus = primaryBonus,
                    hits = hits,
                    watchedKeys = watchedKeys,
                    inProgressKeys = inProgressKeys,
                    inProgressTitles = inProgressTitles,
                    droppedEarly = droppedEarly,
                    droppedFranchiseKeys = droppedFranchiseKeys,
                    dropGenrePenalties = dropGenrePenalties,
                )
            } else {
                classifySeries(
                    entry = entry,
                    label = label,
                    titleKey = titleKey,
                    franchiseKey = franchiseKey,
                    isAnime = isAnime,
                    daysSince = daysSince,
                    recencyBoost = recencyBoost,
                    primaryBonus = primaryBonus,
                    hits = hits,
                    watchedKeys = watchedKeys,
                    inProgressKeys = inProgressKeys,
                    inProgressTitles = inProgressTitles,
                    droppedEarly = droppedEarly,
                    droppedFranchiseKeys = droppedFranchiseKeys,
                    dropGenrePenalties = dropGenrePenalties,
                )
            }
        }

        val realHits = hits.filter { !it.isEmptyShell }
        val scoringHits = if (realHits.size >= 5) realHits else hits
        val genreWeights = aggregateGenreWeights(scoringHits)
        val seriesRatio = if (scoringHits.isEmpty()) {
            0.5
        } else {
            round2(scoringHits.count { it.isSeries }.toDouble() / scoringHits.size)
        }
        val animeRatio = if (scoringHits.isEmpty()) {
            0.0
        } else {
            round2(scoringHits.count { it.isAnime }.toDouble() / scoringHits.size)
        }

        val years = scoringHits.mapNotNull { it.year?.takeIf { y -> y in 1900..2100 }?.toDouble() }.sorted()
        val hasEraCurve = years.size >= MIN_SAMPLES_FOR_CURVE
        val p25Year = if (hasEraCurve) round2(percentile(years, 0.25)) else null
        val medianYear = if (hasEraCurve) round2(percentile(years, 0.50)) else null
        val p75Year = if (hasEraCurve) round2(percentile(years, 0.75)) else null

        val seriesEpCounts = scoringHits
            .filter { it.isSeries && it.totalEpisodes > 0 }
            .map { it.totalEpisodes.toDouble() }
            .sorted()
        val animeEpCounts = scoringHits
            .filter { it.isSeries && it.isAnime && it.totalEpisodes > 0 }
            .map { it.totalEpisodes.toDouble() }
            .sorted()
        val liveEpCounts = scoringHits
            .filter { it.isSeries && !it.isAnime && it.totalEpisodes > 0 }
            .map { it.totalEpisodes.toDouble() }
            .sorted()
        val hasLengthCurve = seriesEpCounts.size >= MIN_SAMPLES_FOR_CURVE
        val medianEpisodes = if (hasLengthCurve) round2(percentile(seriesEpCounts, 0.50)) else null
        val animeMedianEpisodes = if (animeEpCounts.size >= MIN_SAMPLES_FOR_CURVE) {
            round2(percentile(animeEpCounts, 0.50))
        } else {
            null
        }
        val liveMedianEpisodes = if (liveEpCounts.size >= MIN_SAMPLES_FOR_CURVE) {
            round2(percentile(liveEpCounts, 0.50))
        } else {
            null
        }

        val libraryWeights = computeLibraryWeightsFromHistory(history, excludedTags)

        return UserTasteSummary(
            genreWeights = genreWeights,
            earlyDropGenrePenalties = dropGenrePenalties.mapValues { round2(it.value) },
            droppedFranchiseKeys = droppedFranchiseKeys,
            watchedKeys = watchedKeys,
            inProgressKeys = inProgressKeys,
            seriesAffinityRatio = seriesRatio,
            animeAffinityRatio = animeRatio,
            completedHits = hits.sortedByDescending { it.score }.map { it.label }.distinct().take(80),
            inProgressTitles = inProgressTitles.sortedByDescending { it.first }.map { it.second }.distinct().take(25),
            droppedEarly = droppedEarly.distinct().take(30),
            hasHistory = scoringHits.isNotEmpty(),
            p25Year = p25Year,
            medianYear = medianYear,
            p75Year = p75Year,
            hasEraCurve = hasEraCurve,
            medianEpisodes = medianEpisodes,
            animeMedianEpisodes = animeMedianEpisodes,
            liveMedianEpisodes = liveMedianEpisodes,
            hasLengthCurve = hasLengthCurve,
            libraryWeights = libraryWeights,
        )
    }

    /**
     * Spec v2.0 series rewatch depth bonus from max episode play count and rewatched episode count.
     */
    fun computeRewatchBonus(maxPlayCount: Int, rewatchEpisodeCount: Int): Double {
        val extraPlays = (maxPlayCount - 1).coerceIn(0, SERIES_MAX_PLAY_EXTRA_CAP)
        val cappedRewatchEpisodes = rewatchEpisodeCount.coerceIn(0, REWATCH_EPISODE_CAP)
        return (extraPlays * SERIES_MAX_PLAY_EXTRA_BONUS) + (cappedRewatchEpisodes * REWATCH_EPISODE_BONUS)
    }

    fun computeRecencyBoost(daysSinceLastPlayed: Double?): Double {
        if (daysSinceLastPlayed == null || daysSinceLastPlayed < 0.0) return 0.0
        return when {
            daysSinceLastPlayed <= 14.0 -> 20.0
            daysSinceLastPlayed <= 45.0 -> 12.0
            daysSinceLastPlayed <= 180.0 -> 5.0
            else -> 0.0
        }
    }

    private fun classifyMovie(
        entry: WatchHistoryEntry,
        label: String,
        titleKey: String,
        franchiseKey: String,
        isAnime: Boolean,
        daysSince: Double?,
        recencyBoost: Double,
        primaryBonus: Double,
        hits: MutableList<EngagedHit>,
        watchedKeys: MutableSet<String>,
        inProgressKeys: MutableSet<String>,
        inProgressTitles: MutableList<Pair<Long, String>>,
        droppedEarly: MutableList<String>,
        droppedFranchiseKeys: MutableSet<String>,
        dropGenrePenalties: MutableMap<String, Double>,
    ) {
        if (entry.isFavorite || entry.isPlayed || entry.playCount > 0) {
            addKeys(watchedKeys, titleKey, franchiseKey)
            val score = (if (entry.isFavorite) 100.0 else 0.0) +
                (min(entry.playCount, 6) * 12.0) +
                (if (entry.isPlayed) 25.0 else 0.0) +
                recencyBoost + primaryBonus
            hits.add(
                EngagedHit(
                    score = score,
                    label = label,
                    isSeries = false,
                    isAnime = isAnime,
                    isEmptyShell = false,
                    genres = entry.genres,
                    year = entry.year,
                    totalEpisodes = 0,
                ),
            )
        } else if (entry.hasPartialPlayback) {
            addKeys(inProgressKeys, titleKey, franchiseKey)
            if (daysSince != null && daysSince > STALE_DROP_DAYS) {
                recordEarlyDrop(entry.title, entry.genres, franchiseKey, droppedEarly, droppedFranchiseKeys, dropGenrePenalties)
            } else {
                inProgressTitles.add((entry.lastPlayedEpochMs ?: 0L) to label)
            }
        }
    }

    private fun classifySeries(
        entry: WatchHistoryEntry,
        label: String,
        titleKey: String,
        franchiseKey: String,
        isAnime: Boolean,
        daysSince: Double?,
        recencyBoost: Double,
        primaryBonus: Double,
        hits: MutableList<EngagedHit>,
        watchedKeys: MutableSet<String>,
        inProgressKeys: MutableSet<String>,
        inProgressTitles: MutableList<Pair<Long, String>>,
        droppedEarly: MutableList<String>,
        droppedFranchiseKeys: MutableSet<String>,
        dropGenrePenalties: MutableMap<String, Double>,
    ) {
        val playedEp = entry.playedEpisodes
        val totalEp = entry.totalEpisodes
        val isEmptyShell = totalEp == 0 && playedEp == 0
        val isRecent = daysSince != null && daysSince <= STALE_DROP_DAYS
        val isStale = daysSince != null && daysSince > STALE_DROP_DAYS
        val completionRatio = if (totalEp > 0) playedEp.toDouble() / totalEp else 0.0

        if (playedEp > 0 || entry.isPlayed || entry.hasPartialPlayback) {
            addKeys(inProgressKeys, titleKey, franchiseKey)
        }

        val displayLabel = if (totalEp > 0 && playedEp > 0) "$label [$playedEp/$totalEp Ep.]" else label
        val engaged = entry.isFavorite ||
            playedEp >= 5 ||
            (playedEp >= 3 && completionRatio >= 0.45) ||
            (entry.isPlayed && !isEmptyShell)

        if (engaged) {
            addKeys(watchedKeys, titleKey, franchiseKey)
            val depthBonus = min(playedEp, EPISODE_DEPTH_CAP) * EPISODE_DEPTH_PER_EP
            val rewatchBonus = computeRewatchBonus(entry.maxPlayCount, entry.rewatchEpisodeCount)
            val score = (if (entry.isFavorite) 100.0 else 0.0) +
                (if (entry.isPlayed) 35.0 else 0.0) +
                depthBonus +
                rewatchBonus +
                (completionRatio * COMPLETION_RATIO_WEIGHT) +
                recencyBoost + primaryBonus
            hits.add(
                EngagedHit(
                    score = score,
                    label = displayLabel,
                    isSeries = true,
                    isAnime = isAnime,
                    isEmptyShell = false,
                    genres = entry.genres,
                    year = entry.year,
                    totalEpisodes = totalEp,
                ),
            )
            if (playedEp > 0 && totalEp > playedEp && isRecent) {
                inProgressTitles.add((entry.lastPlayedEpochMs ?: 0L) to displayLabel)
            }
        } else if (playedEp in 3..4 || (playedEp > 0 && isRecent)) {
            inProgressTitles.add((entry.lastPlayedEpochMs ?: 0L) to displayLabel)
        } else if ((playedEp in 1..2 && totalEp >= 6 && isStale) ||
            (playedEp == 0 && entry.hasPartialPlayback && isStale)
        ) {
            recordEarlyDrop(entry.title, entry.genres, franchiseKey, droppedEarly, droppedFranchiseKeys, dropGenrePenalties)
        } else if (entry.isPlayed && isEmptyShell) {
            addKeys(watchedKeys, titleKey, franchiseKey)
            hits.add(EngagedHit(12.0, label, isSeries = true, isAnime = isAnime, isEmptyShell = true, genres = entry.genres))
        }
    }

    private fun recordEarlyDrop(
        rawTitle: String,
        genres: List<String>,
        franchiseKey: String,
        droppedEarly: MutableList<String>,
        droppedFranchiseKeys: MutableSet<String>,
        dropGenrePenalties: MutableMap<String, Double>,
    ) {
        val clean = RecommendationGenreHelpers.cleanDisplayTitle(rawTitle)
        droppedEarly.add(clean)
        if (franchiseKey.length >= MIN_FRANCHISE_KEY_LEN) {
            droppedFranchiseKeys.add(franchiseKey)
        }
        val canonicalGenres = RecommendationGenreHelpers.expandCanonicalGenres(genres)
        for (genre in canonicalGenres) {
            if (!RecommendationGenreHelpers.isNoiseGenre(genre)) {
                dropGenrePenalties[genre] = (dropGenrePenalties[genre] ?: 0.0) + 1.0
            }
        }
    }

    private fun aggregateGenreWeights(scoringHits: List<EngagedHit>): Map<String, Double> {
        val raw = linkedMapOf<String, Double>()
        for (hit in scoringHits) {
            val weight = if (hit.isEmptyShell) 0.3 else (hit.score / 40.0).coerceIn(0.5, 4.0)
            for (genre in RecommendationGenreHelpers.expandCanonicalGenres(hit.genres)) {
                if (!RecommendationGenreHelpers.isNoiseGenre(genre)) {
                    raw[genre] = (raw[genre] ?: 0.0) + weight
                }
            }
        }
        return raw.entries
            .sortedByDescending { it.value }
            .take(MAX_TRACKED_GENRES)
            .associate { it.key to round2(it.value) }
    }

    private fun computeLibraryWeightsFromHistory(
        history: List<WatchHistoryEntry>,
        excludedTags: List<String>,
    ): Map<String, LibraryWeightResult> {
        val grouped = linkedMapOf<String, Triple<String, String, Pair<Int, Int>>>()
        var hasLibraryMetadata = false
        for (entry in history) {
            if (RecommendationGenreHelpers.hasExcludedTag(entry.tags, excludedTags)) continue
            val libName = entry.libraryName?.trim().orEmpty()
            val libId = entry.libraryId?.trim().orEmpty()
            if (libName.isEmpty() && libId.isEmpty()) continue
            hasLibraryMetadata = true
            val key = libId.ifEmpty { libName }
            val name = libName.ifEmpty { libId }
            val collectionType = entry.libraryCollectionType?.trim().orEmpty()
            val prev = grouped[key]
            val prevEp = prev?.third?.first ?: 0
            val prevMovies = prev?.third?.second ?: 0
            val isSeries = RecommendationGenreHelpers.isSeriesMediaType(entry.mediaType)
            val addEp = if (isSeries) entry.playedEpisodes else 0
            val addMovie = if (!isSeries && (entry.isPlayed || entry.isFavorite || entry.playCount > 0)) 1 else 0
            grouped[key] = Triple(name, collectionType, (prevEp + addEp) to (prevMovies + addMovie))
        }
        if (!hasLibraryMetadata) return emptyMap()
        val inputs = grouped.entries.map { (id, triple) ->
            LibraryEngagementInput(
                id = id,
                name = triple.first,
                collectionType = triple.second,
                watchedEpisodes = triple.third.first,
                watchedMovies = triple.third.second,
            )
        }
        return ProportionalLibraryWeighter.computeWeights(inputs).associateBy { it.id }
    }

    private fun percentile(sorted: List<Double>, p: Double): Double {
        if (sorted.isEmpty()) return 0.0
        if (sorted.size == 1) return sorted.first()
        val pos = p.coerceIn(0.0, 1.0) * (sorted.size - 1)
        val low = pos.toInt()
        val high = min(sorted.size - 1, low + 1)
        val frac = pos - low
        return sorted[low] + ((sorted[high] - sorted[low]) * frac)
    }

    private fun addKeys(target: MutableSet<String>, titleKey: String, franchiseKey: String) {
        if (titleKey.isNotEmpty()) target.add(titleKey)
        if (franchiseKey.length >= MIN_FRANCHISE_KEY_LEN) target.add(franchiseKey)
    }

    private fun round2(value: Double): Double = round(value * 100.0) / 100.0
}
