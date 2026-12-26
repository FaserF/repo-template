// SPDX-License-Identifier: MIT
package de.faserf.cinemaproto.continuity

import de.faserf.cinemaproto.api.MediaItem
import java.util.Locale

enum class ContinuityMilestone {
    NONE,
    FEW_LEFT_IN_SEASON,
    SEASON_FINALE,
    NEXT_IS_NEW_SEASON,
    SERIES_FINALE,
}

data class EpisodeContinuityInfo(
    val milestone: ContinuityMilestone,
    val currentSeason: Int,
    val currentEpisode: Int,
    val episodesRemainingInSeason: Int,
    val nextSeason: Int? = null,
    val nextEpisodeNumber: Int? = null,
    val nextEpisodeTitle: String? = null,
    val isLastAvailableInSeries: Boolean = false,
    val badgeLabel: String = "",
    val playerBannerHint: String = "",
)

/**
 * Pure, platform-agnostic engine computing season/series finale, next-season transition,
 * and remaining-episode intelligence for Continue Watching banners and Cinema Player OSD.
 */
object EpisodeContinuityEngine {
    fun analyze(
        current: MediaItem,
        orderedSeriesEpisodes: List<MediaItem>,
        seriesEnded: Boolean = false,
    ): EpisodeContinuityInfo? {
        val season = current.parentIndexNumber ?: return null
        val episode = current.indexNumber ?: return null
        if (season <= 0 || episode <= 0) return null

        val regularEpisodes = orderedSeriesEpisodes
            .filter { (it.parentIndexNumber ?: 0) > 0 && (it.indexNumber ?: 0) > 0 }
            .sortedWith(compareBy<MediaItem>({ it.parentIndexNumber ?: 0 }, { it.indexNumber ?: 0 }))

        if (regularEpisodes.isEmpty()) return null

        val idx = regularEpisodes.indexOfFirst { it.id == current.id }
            .takeIf { it >= 0 }
            ?: regularEpisodes.indexOfFirst { it.parentIndexNumber == season && it.indexNumber == episode }
        if (idx < 0) return null

        val sameSeasonRemaining = regularEpisodes.drop(idx + 1).count { it.parentIndexNumber == season }
        val next = regularEpisodes.getOrNull(idx + 1)
        val nextSeason = next?.parentIndexNumber
        val nextEpNum = next?.indexNumber
        val nextTitle = next?.name?.takeIf { it.isNotBlank() }

        return when {
            next == null -> EpisodeContinuityInfo(
                milestone = ContinuityMilestone.SERIES_FINALE,
                currentSeason = season,
                currentEpisode = episode,
                episodesRemainingInSeason = 0,
                isLastAvailableInSeries = true,
                badgeLabel = if (seriesEnded) "Series Finale" else "Last Episode",
                playerBannerHint = if (seriesEnded) "Final episode of the series" else "Last available episode in library",
            )

            sameSeasonRemaining == 0 && nextSeason != null && nextSeason != season -> {
                val nextCode = if (nextEpNum != null) {
                    String.format(Locale.US, "S%02dE%02d", nextSeason, nextEpNum)
                } else {
                    "Season $nextSeason"
                }
                EpisodeContinuityInfo(
                    milestone = ContinuityMilestone.NEXT_IS_NEW_SEASON,
                    currentSeason = season,
                    currentEpisode = episode,
                    episodesRemainingInSeason = 0,
                    nextSeason = nextSeason,
                    nextEpisodeNumber = nextEpNum,
                    nextEpisodeTitle = nextTitle,
                    badgeLabel = "Season Finale · Next S$nextSeason",
                    playerBannerHint = "Season $season finale · Up next: Season $nextSeason ($nextCode)",
                )
            }

            sameSeasonRemaining == 0 -> EpisodeContinuityInfo(
                milestone = ContinuityMilestone.SEASON_FINALE,
                currentSeason = season,
                currentEpisode = episode,
                episodesRemainingInSeason = 0,
                nextSeason = nextSeason,
                nextEpisodeNumber = nextEpNum,
                nextEpisodeTitle = nextTitle,
                badgeLabel = "Season Finale",
                playerBannerHint = "Final episode of Season $season",
            )

            sameSeasonRemaining in 1..2 -> {
                val word = if (sameSeasonRemaining == 1) "episode" else "episodes"
                EpisodeContinuityInfo(
                    milestone = ContinuityMilestone.FEW_LEFT_IN_SEASON,
                    currentSeason = season,
                    currentEpisode = episode,
                    episodesRemainingInSeason = sameSeasonRemaining,
                    nextSeason = nextSeason,
                    nextEpisodeNumber = nextEpNum,
                    nextEpisodeTitle = nextTitle,
                    badgeLabel = "$sameSeasonRemaining left in S$season",
                    playerBannerHint = "$sameSeasonRemaining $word left in Season $season",
                )
            }

            else -> EpisodeContinuityInfo(
                milestone = ContinuityMilestone.NONE,
                currentSeason = season,
                currentEpisode = episode,
                episodesRemainingInSeason = sameSeasonRemaining,
                nextSeason = nextSeason,
                nextEpisodeNumber = nextEpNum,
                nextEpisodeTitle = nextTitle,
            )
        }
    }

    fun resolveNextEpisodeWithContinuity(
        current: MediaItem,
        orderedSeriesEpisodes: List<MediaItem>,
        seriesEnded: Boolean = false,
    ): Pair<MediaItem?, EpisodeContinuityInfo?> {
        val info = analyze(current, orderedSeriesEpisodes, seriesEnded)
        val regularEpisodes = orderedSeriesEpisodes
            .filter { (it.parentIndexNumber ?: 0) > 0 && (it.indexNumber ?: 0) > 0 }
            .sortedWith(compareBy<MediaItem>({ it.parentIndexNumber ?: 0 }, { it.indexNumber ?: 0 }))
        val idx = regularEpisodes.indexOfFirst { it.id == current.id }
            .takeIf { it >= 0 }
            ?: regularEpisodes.indexOfFirst {
                it.parentIndexNumber == current.parentIndexNumber && it.indexNumber == current.indexNumber
            }
        val next = if (idx >= 0) regularEpisodes.getOrNull(idx + 1) else null
        return next to info
    }
}
