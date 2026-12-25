// SPDX-License-Identifier: MIT
package de.faserf.cinemaproto.trackers

import de.faserf.cinemaproto.api.ExternalIds
import de.faserf.cinemaproto.common.optIntOrNull
import de.faserf.cinemaproto.common.optNonBlankString
import org.json.JSONObject
import java.util.UUID

/**
 * Supported external watch-history & watchlist tracker providers.
 */
enum class TrackerProvider(val wireName: String) {
    TRAKT("trakt"),
    ANILIST("anilist"),
    MYANIMELIST("myanimelist"),
    SIMKL("simkl"),
    ;

    companion object {
        fun fromWire(value: String?): TrackerProvider? =
            entries.firstOrNull { it.wireName.equals(value?.trim(), ignoreCase = true) }
    }
}

enum class ScrobbleAction(val wireName: String) {
    START("start"),
    PAUSE("pause"),
    STOP("stop"),
}

enum class TrackerMediaKind(val wireName: String) {
    MOVIE("movie"),
    SHOW("show"),
    EPISODE("episode"),
    ANIME("anime"),
}

/**
 * Unified cross-provider external ID bundle (`imdb`, `tmdb`, `tvdb`, `mal`, `anilist`, `trakt`, `simkl`).
 */
data class TrackerExternalIds(
    val imdbId: String? = null,
    val tmdbId: String? = null,
    val tvdbId: String? = null,
    val malId: Int? = null,
    val anilistId: Int? = null,
    val traktId: Int? = null,
    val simklId: Int? = null,
) {
    fun merge(other: TrackerExternalIds): TrackerExternalIds = TrackerExternalIds(
        imdbId = imdbId ?: other.imdbId,
        tmdbId = tmdbId ?: other.tmdbId,
        tvdbId = tvdbId ?: other.tvdbId,
        malId = malId ?: other.malId,
        anilistId = anilistId ?: other.anilistId,
        traktId = traktId ?: other.traktId,
        simklId = simklId ?: other.simklId,
    )

    fun toJson(): JSONObject = JSONObject().apply {
        imdbId?.let { put("imdb", it) }
        tmdbId?.let { put("tmdb", it.toIntOrNull() ?: it) }
        tvdbId?.let { put("tvdb", it.toIntOrNull() ?: it) }
        malId?.let { put("mal", it) }
        anilistId?.let { put("anilist", it) }
        traktId?.let { put("trakt", it) }
        simklId?.let { put("simkl", it) }
    }

    companion object {
        fun fromMediaExternalIds(ids: ExternalIds): TrackerExternalIds = TrackerExternalIds(
            imdbId = ids.imdbId,
            tmdbId = ids.tmdbId,
            tvdbId = ids.tvdbId,
        )

        fun fromJson(obj: JSONObject?): TrackerExternalIds {
            if (obj == null) return TrackerExternalIds()
            return TrackerExternalIds(
                imdbId = obj.optNonBlankString("imdb") ?: obj.optNonBlankString("imdbId"),
                tmdbId = obj.optNonBlankString("tmdb") ?: obj.optIntOrNull("tmdb")?.toString(),
                tvdbId = obj.optNonBlankString("tvdb") ?: obj.optIntOrNull("tvdb")?.toString(),
                malId = obj.optIntOrNull("mal") ?: obj.optIntOrNull("malId"),
                anilistId = obj.optIntOrNull("anilist") ?: obj.optIntOrNull("anilistId"),
                traktId = obj.optIntOrNull("trakt"),
                simklId = obj.optIntOrNull("simkl"),
            )
        }
    }
}

/**
 * Bidirectional in-memory external ID crosswalk across `imdb`, `tmdb`, `tvdb`, `mal`, and `anilist`.
 */
class ExternalIdMapper {
    private val lock = Any()
    private val byImdb = HashMap<String, TrackerExternalIds>()
    private val byTmdb = HashMap<String, TrackerExternalIds>()
    private val byTvdb = HashMap<String, TrackerExternalIds>()
    private val byMal = HashMap<Int, TrackerExternalIds>()
    private val byAnilist = HashMap<Int, TrackerExternalIds>()

    fun register(ids: TrackerExternalIds): TrackerExternalIds = synchronized(lock) {
        val existing = lookupUnlocked(ids.imdbId, ids.tmdbId, ids.tvdbId, ids.malId, ids.anilistId)
        val merged = if (existing != null) existing.merge(ids) else ids
        merged.imdbId?.lowercase()?.let { byImdb[it] = merged }
        merged.tmdbId?.trim()?.let { byTmdb[it] = merged }
        merged.tvdbId?.trim()?.let { byTvdb[it] = merged }
        merged.malId?.let { byMal[it] = merged }
        merged.anilistId?.let { byAnilist[it] = merged }
        merged
    }

    fun registerBatch(entries: Iterable<TrackerExternalIds>) {
        for (entry in entries) register(entry)
    }

    fun resolve(
        imdbId: String? = null,
        tmdbId: String? = null,
        tvdbId: String? = null,
        malId: Int? = null,
        anilistId: Int? = null,
    ): TrackerExternalIds? = synchronized(lock) {
        lookupUnlocked(imdbId, tmdbId, tvdbId, malId, anilistId)
    }

    fun enrich(ids: TrackerExternalIds): TrackerExternalIds {
        val found = resolve(ids.imdbId, ids.tmdbId, ids.tvdbId, ids.malId, ids.anilistId)
        return if (found != null) ids.merge(found) else ids
    }

    private fun lookupUnlocked(
        imdbId: String?,
        tmdbId: String?,
        tvdbId: String?,
        malId: Int?,
        anilistId: Int?,
    ): TrackerExternalIds? {
        imdbId?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }?.let { byImdb[it] }?.let { return it }
        tmdbId?.trim()?.takeIf { it.isNotEmpty() }?.let { byTmdb[it] }?.let { return it }
        tvdbId?.trim()?.takeIf { it.isNotEmpty() }?.let { byTvdb[it] }?.let { return it }
        malId?.let { byMal[it] }?.let { return it }
        anilistId?.let { byAnilist[it] }?.let { return it }
        return null
    }
}

/**
 * Per-provider credentials and endpoint overrides (useful for tests or proxies).
 */
data class TrackerAuthConfig(
    val traktClientId: String? = null,
    val traktAccessToken: String? = null,
    val traktBaseUrl: String = "https://api.trakt.tv",
    val anilistAccessToken: String? = null,
    val anilistGraphqlUrl: String = "https://graphql.anilist.co",
    val malAccessToken: String? = null,
    val malClientId: String? = null,
    val malBaseUrl: String = "https://api.myanimelist.net/v2",
    val simklClientId: String? = null,
    val simklAccessToken: String? = null,
    val simklBaseUrl: String = "https://api.simkl.com",
) {
    fun configuredProviders(): Set<TrackerProvider> = buildSet {
        if (!traktClientId.isNullOrBlank() && !traktAccessToken.isNullOrBlank()) add(TrackerProvider.TRAKT)
        if (!anilistAccessToken.isNullOrBlank()) add(TrackerProvider.ANILIST)
        if (!malAccessToken.isNullOrBlank()) add(TrackerProvider.MYANIMELIST)
        if (!simklClientId.isNullOrBlank() && !simklAccessToken.isNullOrBlank()) add(TrackerProvider.SIMKL)
    }
}

data class ScrobbleEvent(
    val id: String = UUID.randomUUID().toString(),
    val action: ScrobbleAction,
    val mediaKind: TrackerMediaKind,
    val title: String,
    val ids: TrackerExternalIds,
    val progressPercent: Double,
    val seasonNumber: Int? = null,
    val episodeNumber: Int? = null,
    val createdAtEpochMs: Long = System.currentTimeMillis(),
    val attempts: Int = 0,
)

data class ScrobbleDispatchResult(
    val provider: TrackerProvider,
    val eventId: String,
    val success: Boolean,
    val statusCode: Int? = null,
    val error: String? = null,
)

data class WatchlistEntry(
    val provider: TrackerProvider,
    val mediaKind: TrackerMediaKind,
    val title: String,
    val ids: TrackerExternalIds,
    val status: String,
    val progressEpisodes: Int? = null,
    val score: Double? = null,
)
