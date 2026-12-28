// SPDX-License-Identifier: MIT
package de.faserf.search

import java.net.URLEncoder
import java.util.Locale

/**
 * Pure-JVM Media & Jellyfin/Seerr search intelligence shared across Phone, TV, and Desktop.
 * - Ranks Movies/Series/Collections above single Episodes when title matches a generic query
 * - Deduplicates provider/badge prefixes in subtitles (no more `[Cinema] Cinema · ...`)
 * - Resolves poster artwork priority (Episodes prefer series poster!) and appends `api_key`
 */
object MediaSearchIntelligence {
    fun rankMediaHitScore(
        query: String,
        title: String,
        subtitle: String = "",
        mediaType: String = "",
        seriesName: String = "",
        isExplicitCommand: Boolean = false,
        index: Int = 0,
    ): Double {
        val q = query.trim().lowercase(Locale.ROOT)
        val typeLower = mediaType.trim().lowercase(Locale.ROOT)
        val seriesLower = seriesName.trim().lowercase(Locale.ROOT)
        val baseText = CusmSearchScorer.scoreNormalized(
            query = query,
            label = title,
            keywords = "$seriesName $mediaType",
            description = subtitle,
        )
        val effectiveText = if (baseText > 0.0) baseText else (54.0 - index * 2.0).coerceAtLeast(30.0)

        val typePrior = when {
            typeLower == "movie" -> 18.0
            typeLower == "series" -> 18.0
            typeLower == "boxset" || typeLower == "collection" -> 14.0
            typeLower == "tvchannel" || typeLower == "livetvchannel" || typeLower == "live_tv" -> 12.0
            typeLower == "musicalbum" || typeLower == "musicartist" -> 12.0
            typeLower == "audio" || typeLower == "music" -> 10.0
            typeLower == "episode" -> {
                val matchesSeries = seriesLower.isNotBlank() && q.isNotBlank() && seriesLower.contains(q)
                if (matchesSeries) -4.0 else -16.0
            }
            else -> 0.0
        }
        val explicitLift = if (isExplicitCommand) 10.0 else -12.0
        val orderPenalty = (index * 1.2).coerceAtMost(12.0)
        return (effectiveText + typePrior + explicitLift - orderPenalty).coerceIn(10.0, 128.0)
    }

    /** Formats a clean subtitle without repeating the provider label or badge. */
    fun formatCleanMediaSubtitle(
        providerLabel: String,
        badge: String?,
        seriesName: String? = null,
        mediaType: String? = null,
        year: Int? = null,
        rawSubtitle: String = "",
        german: Boolean = true,
    ): String {
        val skip = buildSet {
            add(providerLabel.trim().lowercase(Locale.ROOT))
            badge?.trim()?.lowercase(Locale.ROOT)?.let(::add)
            add("cinema")
        }
        val typeLabel = localizedTypeLabel(mediaType, german)
        val structured = buildList {
            seriesName?.trim()?.takeIf { it.isNotBlank() && it.lowercase(Locale.ROOT) !in skip }?.let(::add)
            typeLabel?.takeIf { it.lowercase(Locale.ROOT) !in skip }?.let(::add)
            year?.takeIf { it > 1880 }?.toString()?.let(::add)
        }
        if (structured.isNotEmpty()) return structured.distinct().joinToString(" · ")

        return rawSubtitle
            .split("·", "•")
            .map { it.trim() }
            .filter { part -> part.isNotBlank() && part.lowercase(Locale.ROOT) !in skip }
            .distinct()
            .joinToString(" · ")
    }

    /** Concise single-word badge for media cards (never repeats subtitle). */
    fun mediaBadge(mediaType: String?, isSeerr: Boolean, isLiveTv: Boolean, german: Boolean = true): String {
        if (isSeerr) return if (german) "ANFRAGE" else "REQUEST"
        if (isLiveTv) return "LIVE TV"
        return when (mediaType?.trim()?.lowercase(Locale.ROOT)) {
            "movie" -> if (german) "FILM" else "MOVIE"
            "series" -> if (german) "SERIE" else "SERIES"
            "episode" -> "EPISODE"
            "boxset", "collection" -> if (german) "KOLLEKTION" else "COLLECTION"
            "audio", "music", "musicalbum" -> if (german) "MUSIK" else "MUSIC"
            else -> if (german) "MEDIUM" else "MEDIA"
        }
    }

    /** Resolves best poster artwork URL (Episodes prefer series poster!) and appends `api_key` if needed. */
    fun resolveAuthenticatedImageUrl(
        primaryUrl: String?,
        seriesPrimaryUrl: String? = null,
        parentThumbUrl: String? = null,
        thumbUrl: String? = null,
        backdropUrl: String? = null,
        mediaType: String = "",
        apiKey: String? = null,
    ): String? {
        val isEpisode = mediaType.equals("Episode", ignoreCase = true)
        val candidates = if (isEpisode) {
            listOf(seriesPrimaryUrl, primaryUrl, parentThumbUrl, thumbUrl, backdropUrl)
        } else {
            listOf(primaryUrl, seriesPrimaryUrl, thumbUrl, parentThumbUrl, backdropUrl)
        }
        val chosen = candidates.firstOrNull { !it.isNullOrBlank() }?.trim() ?: return null
        val key = apiKey?.trim().orEmpty()
        if (key.isEmpty() || chosen.contains("api_key=", ignoreCase = true)) return chosen
        val sep = if (chosen.contains('?')) '&' else '?'
        return "$chosen${sep}api_key=${URLEncoder.encode(key, Charsets.UTF_8.name())}"
    }

    private fun localizedTypeLabel(mediaType: String?, german: Boolean): String? =
        when (mediaType?.trim()?.lowercase(Locale.ROOT)) {
            "movie" -> if (german) "Film" else "Movie"
            "series" -> if (german) "Serie" else "Series"
            "episode" -> "Episode"
            "boxset", "collection" -> if (german) "Sammlung" else "Collection"
            "tvchannel", "livetvchannel", "live_tv" -> "Live TV"
            "audio", "music" -> if (german) "Musik" else "Music"
            else -> mediaType?.trim()?.takeIf { it.isNotBlank() }
        }
}
