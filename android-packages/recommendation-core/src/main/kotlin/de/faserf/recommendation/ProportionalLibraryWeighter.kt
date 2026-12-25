// SPDX-License-Identifier: MIT
package de.faserf.recommendation

import kotlin.math.max
import kotlin.math.min
import kotlin.math.round

/**
 * Soft-proportional library weighting and mirror deduplication aligned with Spec v2.0
 * `libraryProportionality` in `shared/recommendation-spec/recommendation-spec.json`.
 */
object ProportionalLibraryWeighter {
    const val MOVIE_ENGAGEMENT_UNITS: Double = 4.0
    const val OBSERVED_SHARE_WEIGHT: Double = 0.85
    const val UNIFORM_SHARE_WEIGHT: Double = 0.15
    const val DEDUP_ONLY_MAX_SHARE: Double = 0.15
    const val DEDUP_ONLY_FLOOR_SHARE: Double = 0.02
    const val MAX_LIBRARY_BOOST: Double = 8.0

    val EXCLUDED_COLLECTION_TYPES: Set<String> = setOf(
        "books",
        "playlists",
        "music",
        "photos",
        "boxsets",
    )

    val EXCLUDED_NAME_PATTERNS: List<String> = listOf(
        "misc",
        "z-misc",
        "youtube",
        "podcasts",
        "playlist",
        "sammlung",
        "collection",
        "bücher",
        "books",
        "manga",
    )

    val MIRROR_SUFFIX_PATTERNS: List<String> = listOf(
        "(emby)",
        "(silo)",
        "(mirror)",
        "(archive)",
    )

    fun classifyMode(name: String, collectionType: String): LibraryWeightMode {
        val normType = collectionType.trim().lowercase()
        val normName = name.trim().lowercase()
        if (normType in EXCLUDED_COLLECTION_TYPES) return LibraryWeightMode.EXCLUDED
        if (EXCLUDED_NAME_PATTERNS.any { normName.contains(it) }) return LibraryWeightMode.EXCLUDED
        if (MIRROR_SUFFIX_PATTERNS.any { normName.contains(it) }) return LibraryWeightMode.DEDUP_ONLY
        return LibraryWeightMode.PRIMARY
    }

    fun computeWeights(libraries: List<LibraryEngagementInput>): List<LibraryWeightResult> {
        if (libraries.isEmpty()) return emptyList()

        data class Prepared(
            val input: LibraryEngagementInput,
            val key: String,
            val mode: LibraryWeightMode,
            val units: Double,
        )

        val prepared = libraries.map { input ->
            val mode = classifyMode(input.name, input.collectionType)
            val units = max(0, input.watchedEpisodes) + (max(0, input.watchedMovies) * MOVIE_ENGAGEMENT_UNITS)
            val key = input.id.trim().ifEmpty { input.name.trim() }
            Prepared(input = input, key = key, mode = mode, units = units)
        }

        val primary = prepared.filter { it.mode == LibraryWeightMode.PRIMARY }
        val totalPrimaryUnits = primary.sumOf { it.units }
        val totalNonExcludedUnits = prepared
            .filter { it.mode != LibraryWeightMode.EXCLUDED }
            .sumOf { it.units }
        val uniformShare = if (primary.isNotEmpty()) 1.0 / primary.size else 0.0

        return prepared.map { p ->
            val share = when (p.mode) {
                LibraryWeightMode.EXCLUDED -> 0.0
                LibraryWeightMode.PRIMARY -> {
                    val observed = if (totalPrimaryUnits > 0.0) p.units / totalPrimaryUnits else uniformShare
                    (OBSERVED_SHARE_WEIGHT * observed) + (UNIFORM_SHARE_WEIGHT * uniformShare)
                }
                LibraryWeightMode.DEDUP_ONLY -> {
                    val raw = if (totalNonExcludedUnits > 0.0) p.units / totalNonExcludedUnits else 0.0
                    min(DEDUP_ONLY_MAX_SHARE, max(DEDUP_ONLY_FLOOR_SHARE, raw))
                }
            }
            LibraryWeightResult(
                id = p.key,
                name = p.input.name,
                collectionType = p.input.collectionType,
                mode = p.mode,
                engagementUnits = round4(p.units),
                effectiveShare = round4(share),
            )
        }
    }

    /**
     * Converts a library's effective share into a bounded additive score boost (`0..MAX_LIBRARY_BOOST`).
     */
    fun computeLibraryBoost(
        weight: LibraryWeightResult?,
        maxWeightShare: Double,
    ): Double {
        if (weight == null || weight.mode == LibraryWeightMode.EXCLUDED || maxWeightShare <= 0.0) {
            return 0.0
        }
        val normalized = (weight.effectiveShare / maxWeightShare).coerceIn(0.0, 1.0)
        return round4(normalized * MAX_LIBRARY_BOOST)
    }

    /**
     * Deduplicates items across libraries using primary-wins precedence:
     * excluded libraries are dropped, primary entries beat `dedup_only` mirrors on key collision,
     * and unique items in `dedup_only` libraries are preserved.
     */
    fun <T> deduplicatePrimaryWins(
        items: List<T>,
        keySelector: (T) -> String,
        libraryKeySelector: (T) -> String?,
        weights: Map<String, LibraryWeightResult>,
    ): List<T> {
        val chosen = linkedMapOf<String, Pair<LibraryWeightMode, T>>()
        for (item in items) {
            val libKey = libraryKeySelector(item)?.trim().orEmpty()
            val mode = weights[libKey]?.mode
                ?: weights.values.firstOrNull { it.name.equals(libKey, ignoreCase = true) }?.mode
                ?: LibraryWeightMode.PRIMARY
            if (mode == LibraryWeightMode.EXCLUDED) continue

            val itemKey = keySelector(item).trim().lowercase()
            if (itemKey.isEmpty()) continue
            val existing = chosen[itemKey]
            if (existing == null ||
                (existing.first == LibraryWeightMode.DEDUP_ONLY && mode == LibraryWeightMode.PRIMARY)
            ) {
                chosen[itemKey] = mode to item
            }
        }
        return chosen.values.map { it.second }
    }

    private fun round4(value: Double): Double = round(value * 10_000.0) / 10_000.0
}
