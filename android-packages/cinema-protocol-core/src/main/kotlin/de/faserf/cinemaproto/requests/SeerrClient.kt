// SPDX-License-Identifier: MIT
package de.faserf.cinemaproto.requests

import de.faserf.network.FaserfHttpPool

import de.faserf.cinemaproto.api.MediaItem
import de.faserf.cinemaproto.api.PagedResult
import de.faserf.cinemaproto.common.CinemaHttpException
import de.faserf.cinemaproto.common.encodeQueryParam
import de.faserf.cinemaproto.common.normalizeBaseUrl
import de.faserf.cinemaproto.common.optBoolOrNull
import de.faserf.cinemaproto.common.optDoubleOrNull
import de.faserf.cinemaproto.common.optIntOrNull
import de.faserf.cinemaproto.common.optNonBlankString
import de.faserf.cinemaproto.common.toIntJsonArray
import de.faserf.cinemaproto.common.toObjectList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

/**
 * Clean-room Seerr API v1 client covering trending, discover, popular, watchlist,
 * search, details, 1-click & advanced 4K/per-season requests, and external-ID
 * matching back to connected Jellyfin/Emby items.
 */
class SeerrClient(
    baseUrl: String,
    private val apiKey: String? = null,
    private val sessionCookie: String? = null,
    private val httpClient: OkHttpClient = FaserfHttpPool.baseClient,
) {
    private val cleanBase = normalizeBaseUrl(baseUrl)
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    suspend fun getTrending(page: Int = 1): PagedResult<SeerrItem> =
        fetchPaged("/api/v1/discover/trending?page=$page", page)

    suspend fun discoverMovies(page: Int = 1, sortBy: String? = null, genreId: Int? = null): PagedResult<SeerrItem> {
        val params = buildList {
            add("page=$page")
            if (!sortBy.isNullOrBlank()) add("sortBy=${encodeQueryParam(sortBy)}")
            if (genreId != null) add("genre=$genreId")
        }
        return fetchPaged("/api/v1/discover/movies?${params.joinToString("&")}", page, SeerrMediaType.MOVIE)
    }

    suspend fun discoverTv(page: Int = 1, sortBy: String? = null, genreId: Int? = null): PagedResult<SeerrItem> {
        val params = buildList {
            add("page=$page")
            if (!sortBy.isNullOrBlank()) add("sortBy=${encodeQueryParam(sortBy)}")
            if (genreId != null) add("genre=$genreId")
        }
        return fetchPaged("/api/v1/discover/tv?${params.joinToString("&")}", page, SeerrMediaType.TV)
    }

    suspend fun getPopularMovies(page: Int = 1): PagedResult<SeerrItem> =
        discoverMovies(page = page, sortBy = "popularity.desc")

    suspend fun getPopularTv(page: Int = 1): PagedResult<SeerrItem> =
        discoverTv(page = page, sortBy = "popularity.desc")

    suspend fun getWatchlist(userId: Int, page: Int = 1): PagedResult<SeerrItem> =
        fetchPaged("/api/v1/user/$userId/watchlist?page=$page", page)

    suspend fun search(query: String, page: Int = 1): PagedResult<SeerrItem> =
        fetchPaged("/api/v1/search?query=${encodeQueryParam(query.trim())}&page=$page", page)

    suspend fun getMovieDetails(tmdbId: Int): SeerrMediaDetails {
        val json = getJsonObject("/api/v1/movie/$tmdbId")
        val item = parseItem(json, SeerrMediaType.MOVIE)
            ?: throw IllegalStateException("Failed to parse Seerr movie $tmdbId")
        val genres = json.optJSONArray("genres").toObjectList().mapNotNull { it.optNonBlankString("name") }
        return SeerrMediaDetails(
            item = item,
            runtimeMinutes = json.optIntOrNull("runtime"),
            genres = genres,
        )
    }

    suspend fun getTvDetails(tmdbId: Int): SeerrMediaDetails {
        val json = getJsonObject("/api/v1/tv/$tmdbId")
        val item = parseItem(json, SeerrMediaType.TV)
            ?: throw IllegalStateException("Failed to parse Seerr TV show $tmdbId")
        val genres = json.optJSONArray("genres").toObjectList().mapNotNull { it.optNonBlankString("name") }
        val mediaInfo = json.optJSONObject("mediaInfo")
        val seasonStatuses = mediaInfo?.optJSONArray("seasons").toObjectList().associateBy {
            it.optIntOrNull("seasonNumber") ?: -1
        }
        val seasons = json.optJSONArray("seasons").toObjectList().mapNotNull { s ->
            val num = s.optIntOrNull("seasonNumber") ?: return@mapNotNull null
            val st = seasonStatuses[num]
            SeerrSeasonInfo(
                seasonNumber = num,
                name = s.optNonBlankString("name") ?: "Season $num",
                episodeCount = s.optIntOrNull("episodeCount") ?: 0,
                airDate = s.optNonBlankString("airDate"),
                status = SeerrMediaStatus.fromCode(st?.optIntOrNull("status")),
                status4k = SeerrMediaStatus.fromCode(st?.optIntOrNull("status4k")),
            )
        }
        val runtime = json.optJSONArray("episodeRunTime")?.let { arr ->
            if (arr.length() > 0) arr.optInt(0).takeIf { it > 0 } else null
        }
        return SeerrMediaDetails(
            item = item,
            runtimeMinutes = runtime,
            genres = genres,
            seasons = seasons,
        )
    }

    suspend fun listRadarrServers(): List<SeerrServiceServer> =
        listServiceServers("/api/v1/service/radarr")

    suspend fun listSonarrServers(): List<SeerrServiceServer> =
        listServiceServers("/api/v1/service/sonarr")

    suspend fun submitRequest(payload: SeerrRequestPayload): SeerrRequestResult = withContext(Dispatchers.IO) {
        val jsonBody = JSONObject().apply {
            put("mediaType", payload.mediaType.wireName)
            put("mediaId", payload.mediaId)
            put("is4k", payload.is4k)
            if (payload.seasons != null && payload.mediaType == SeerrMediaType.TV) {
                put("seasons", payload.seasons.toIntJsonArray())
            }
            payload.serverId?.let { put("serverId", it) }
            payload.profileId?.let { put("profileId", it) }
            payload.rootFolder?.takeIf { it.isNotBlank() }?.let { put("rootFolder", it) }
        }
        val req = requestBuilder("/api/v1/request")
            .post(jsonBody.toString().toRequestBody(jsonMediaType))
            .build()
        val body = executeForBody(req)
        val res = JSONObject(body)
        val requestedSeasons = res.optJSONArray("seasons").toObjectList().mapNotNull {
            it.optIntOrNull("seasonNumber")
        }
        SeerrRequestResult(
            requestId = res.optIntOrNull("id") ?: 0,
            mediaType = SeerrMediaType.fromWire(res.optNonBlankString("type")).takeIf { it != SeerrMediaType.UNKNOWN }
                ?: payload.mediaType,
            mediaId = res.optJSONObject("media")?.optIntOrNull("tmdbId") ?: payload.mediaId,
            status = SeerrMediaStatus.fromCode(res.optIntOrNull("status")),
            is4k = res.optBoolOrNull("is4k") ?: payload.is4k,
            requestedSeasons = if (requestedSeasons.isNotEmpty()) requestedSeasons else payload.seasons.orEmpty(),
        )
    }

    suspend fun requestMovieOneClick(tmdbId: Int, is4k: Boolean = false): SeerrRequestResult =
        submitRequest(SeerrRequestPayload(SeerrMediaType.MOVIE, tmdbId, is4k = is4k))

    suspend fun requestTvSeasons(
        tmdbId: Int,
        seasons: List<Int>,
        is4k: Boolean = false,
        serverId: Int? = null,
        profileId: Int? = null,
        rootFolder: String? = null,
    ): SeerrRequestResult = submitRequest(
        SeerrRequestPayload(
            mediaType = SeerrMediaType.TV,
            mediaId = tmdbId,
            is4k = is4k,
            seasons = seasons,
            serverId = serverId,
            profileId = profileId,
            rootFolder = rootFolder,
        ),
    )

    private suspend fun listServiceServers(path: String): List<SeerrServiceServer> = withContext(Dispatchers.IO) {
        val req = requestBuilder(path).get().build()
        val arr = JSONArray(executeForBody(req))
        arr.toObjectList().mapNotNull { obj ->
            val id = obj.optIntOrNull("id") ?: return@mapNotNull null
            SeerrServiceServer(
                id = id,
                name = obj.optNonBlankString("name") ?: "Server $id",
                is4k = obj.optBoolOrNull("is4k") ?: false,
                isDefault = obj.optBoolOrNull("isDefault") ?: false,
                activeProfileId = obj.optIntOrNull("activeProfileId"),
                activeDirectory = obj.optNonBlankString("activeDirectory"),
            )
        }
    }

    private suspend fun fetchPaged(
        path: String,
        page: Int,
        defaultType: SeerrMediaType? = null,
    ): PagedResult<SeerrItem> {
        val json = getJsonObject(path)
        val items = json.optJSONArray("results").toObjectList().mapNotNull { parseItem(it, defaultType) }
        val total = json.optIntOrNull("totalResults") ?: items.size
        return PagedResult(items = items, totalRecordCount = total, startIndex = (page - 1).coerceAtLeast(0))
    }

    private suspend fun getJsonObject(path: String): JSONObject = withContext(Dispatchers.IO) {
        val req = requestBuilder(path).get().build()
        JSONObject(executeForBody(req))
    }

    private fun requestBuilder(path: String): Request.Builder {
        val cleanPath = if (path.startsWith("/")) path else "/$path"
        val builder = Request.Builder().url("$cleanBase$cleanPath")
        if (!apiKey.isNullOrBlank()) builder.header("X-Api-Key", apiKey)
        if (!sessionCookie.isNullOrBlank()) builder.header("Cookie", sessionCookie)
        return builder
    }

    private fun executeForBody(request: Request): String {
        httpClient.newCall(request).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw CinemaHttpException(statusCode = resp.code, url = request.url.toString(), responseBody = body)
            }
            return body
        }
    }

    private fun parseItem(obj: JSONObject, defaultType: SeerrMediaType?): SeerrItem? {
        val id = obj.optIntOrNull("id") ?: return null
        val type = obj.optNonBlankString("mediaType")?.let(SeerrMediaType::fromWire)
            ?: defaultType
            ?: if (obj.has("firstAirDate") || obj.has("name")) SeerrMediaType.TV else SeerrMediaType.MOVIE
        val title = obj.optNonBlankString("title") ?: obj.optNonBlankString("name") ?: id.toString()
        val release = obj.optNonBlankString("releaseDate") ?: obj.optNonBlankString("firstAirDate")
        val mediaInfo = obj.optJSONObject("mediaInfo")
        val extIds = obj.optJSONObject("externalIds")
        val posterPath = obj.optNonBlankString("posterPath")
        val backdropPath = obj.optNonBlankString("backdropPath")
        return SeerrItem(
            id = id,
            mediaType = type,
            title = title,
            overview = obj.optNonBlankString("overview"),
            releaseDate = release,
            year = release?.take(4)?.toIntOrNull(),
            voteAverage = obj.optDoubleOrNull("voteAverage"),
            posterUrl = posterPath?.let { "$TMDB_IMAGE_BASE/w500$it" },
            backdropUrl = backdropPath?.let { "$TMDB_IMAGE_BASE/w1280$it" },
            status = SeerrMediaStatus.fromCode(mediaInfo?.optIntOrNull("status")),
            status4k = SeerrMediaStatus.fromCode(mediaInfo?.optIntOrNull("status4k")),
            tmdbId = mediaInfo?.optIntOrNull("tmdbId") ?: id,
            tvdbId = mediaInfo?.optIntOrNull("tvdbId") ?: extIds?.optIntOrNull("tvdbId"),
            imdbId = obj.optNonBlankString("imdbId") ?: extIds?.optNonBlankString("imdbId"),
        )
    }

    companion object {
        const val TMDB_IMAGE_BASE = "https://image.tmdb.org/t/p"

        /**
         * Matches Seerr items back to connected Jellyfin/Emby library items via tmdbId, tvdbId, or imdbId.
         */
        fun matchLibraryAvailability(
            seerrItems: List<SeerrItem>,
            libraryItems: List<MediaItem>,
        ): List<SeerrAvailabilityMatch> {
            val byTmdb = HashMap<String, MutableList<MediaItem>>()
            val byTvdb = HashMap<String, MutableList<MediaItem>>()
            val byImdb = HashMap<String, MutableList<MediaItem>>()
            for (lib in libraryItems) {
                lib.externalIds.tmdbId?.let { byTmdb.getOrPut(it) { mutableListOf() }.add(lib) }
                lib.externalIds.tvdbId?.let { byTvdb.getOrPut(it) { mutableListOf() }.add(lib) }
                lib.externalIds.imdbId?.lowercase()?.let { byImdb.getOrPut(it) { mutableListOf() }.add(lib) }
            }
            return seerrItems.map { item ->
                val tmdbMatches = item.tmdbId?.toString()?.let { byTmdb[it] }.orEmpty()
                val tvdbMatches = item.tvdbId?.toString()?.let { byTvdb[it] }.orEmpty()
                val imdbMatches = item.imdbId?.lowercase()?.let { byImdb[it] }.orEmpty()
                val matchedBy = when {
                    tmdbMatches.isNotEmpty() -> "tmdbId"
                    tvdbMatches.isNotEmpty() -> "tvdbId"
                    imdbMatches.isNotEmpty() -> "imdbId"
                    else -> null
                }
                val combined = (tmdbMatches + tvdbMatches + imdbMatches).distinctBy { "${it.serverId}:${it.id}" }
                SeerrAvailabilityMatch(seerrItem = item, matchedLibraryItems = combined, matchedBy = matchedBy)
            }
        }
    }
}
