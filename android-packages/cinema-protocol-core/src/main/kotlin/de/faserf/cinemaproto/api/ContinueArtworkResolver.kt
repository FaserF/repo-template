// SPDX-License-Identifier: MIT
package de.faserf.cinemaproto.api

/**
 * Resolved artwork pair for Continue Watching cards across TV & Phone launchers.
 *
 * Priority order:
 * 1. Official Episode cover (`thumbImageUrl` on Episode items)
 * 2. Official Series / Movie cover (`parentThumb` / `parentBackdrop` / `seriesPrimary` for Episodes;
 *    `thumb` / `backdrop` / `primary` for Movies & Series)
 * 3. Episode image/frame fallback (`primaryImageUrl` on Episode items)
 */
data class ResolvedContinueArtwork(
    val landscapeUrl: String,
    val posterUrl: String,
    val fallbackUrl: String = "",
)

object ContinueArtworkResolver {
    fun resolve(item: MediaItem): ResolvedContinueArtwork {
        val isEpisode = item.type.equals("Episode", ignoreCase = true) ||
            !item.seriesId.isNullOrBlank() ||
            !item.seriesName.isNullOrBlank()

        val landscapeCandidates = if (isEpisode) {
            listOf(
                item.thumbImageUrl,          // Prio 1: official episode cover (landscape)
                item.parentThumbImageUrl,    // Prio 2a: official series landscape cover
                item.parentBackdropImageUrl, // Prio 2b: official series backdrop
                item.backdropImageUrl,       // Prio 2c: inherited/item backdrop
                item.seriesPrimaryImageUrl,  // Prio 2d: official series poster
                item.primaryImageUrl,        // Prio 3: episode frame/still fallback
            )
        } else {
            listOf(
                item.thumbImageUrl,
                item.backdropImageUrl,
                item.primaryImageUrl,
            )
        }.cleanDistinct()

        val posterCandidates = if (isEpisode) {
            listOf(
                item.seriesPrimaryImageUrl,  // Prio 2a: official 2:3 series poster
                item.parentThumbImageUrl,    // Prio 2b: official series cover
                item.thumbImageUrl,          // Prio 1: official episode cover
                item.parentBackdropImageUrl,
                item.backdropImageUrl,
                item.primaryImageUrl,        // Prio 3: episode frame fallback
            )
        } else {
            listOf(
                item.primaryImageUrl,
                item.thumbImageUrl,
                item.backdropImageUrl,
            )
        }.cleanDistinct()

        val landscape = landscapeCandidates.firstOrNull().orEmpty()
        val poster = posterCandidates.firstOrNull().orEmpty()
        val fallback = (landscapeCandidates.drop(1) + posterCandidates)
            .firstOrNull { it != landscape }
            .orEmpty()

        return ResolvedContinueArtwork(
            landscapeUrl = landscape,
            posterUrl = poster,
            fallbackUrl = fallback,
        )
    }

    /**
     * Picks the best artwork URL for a preview channel / Continue Watching entry when only
     * `(posterUrl, landscapeUrl)` are available (e.g., Android `TvContract` rows).
     */
    fun pickForAspectRatio(
        posterUrl: String?,
        landscapeUrl: String?,
        preferPoster: Boolean,
    ): Pair<String?, String?> {
        val poster = posterUrl?.takeIf { it.isNotBlank() }
        val landscape = landscapeUrl?.takeIf { it.isNotBlank() }
        return if (preferPoster) {
            (poster ?: landscape) to (landscape?.takeIf { it != poster })
        } else {
            (landscape ?: poster) to (poster?.takeIf { it != landscape })
        }
    }

    private fun List<String?>.cleanDistinct(): List<String> =
        mapNotNull { it?.trim()?.takeIf(String::isNotEmpty) }.distinct()
}
