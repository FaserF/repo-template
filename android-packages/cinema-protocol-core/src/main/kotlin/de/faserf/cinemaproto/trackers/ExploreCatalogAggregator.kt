// SPDX-License-Identifier: MIT
package de.faserf.cinemaproto.trackers

import de.faserf.cinemaproto.api.MediaItem
import de.faserf.cinemaproto.common.CinemaHttpException
import de.faserf.cinemaproto.common.normalizeBaseUrl
import de.faserf.cinemaproto.common.optDoubleOrNull
import de.faserf.cinemaproto.common.optIntOrNull
import de.faserf.cinemaproto.common.optNonBlankString
import de.faserf.cinemaproto.common.toObjectList
import de.faserf.network.FaserfHttpPool
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

/**
 * Source service feeding the unified multi-source Explore catalog shelf.
 */
enum class ExploreSource(val wireName: String, val label: String) {
    SEERR("seerr", "Seerr"),
    TRAKT("trakt", "Trakt"),
    ANILIST("anilist", "AniList"),
    MYANIMELIST("myanimelist", "MyAnimeList"),
    SIMKL("simkl", "Simkl"),
    MDBLIST("mdblist", "MDBList"),
}

/**
 * Unified discovery row item carrying cross-provider IDs and optional matched local Jellyfin/Emby copy.
 */
data class ExploreCatalogItem(
    val id: String,
    val source: ExploreSource,
    val rowTitle: String,
    val mediaKind: TrackerMediaKind,
    val title: String,
    val year: Int? = null,
    val rating: Double? = null,
    val posterUrl: String? = null,
    val overview: String? = null,
    val ids: TrackerExternalIds = TrackerExternalIds(),
    val matchedLocalItemId: String? = null,
    val matchedServerId: String? = null,
) {
    val isAvailableLocally: Boolean get() = !matchedLocalItemId.isNullOrBlank()
}

data class ExploreShelf(
    val id: String,
    val source: ExploreSource,
    val title: String,
    val items: List<ExploreCatalogItem>,
)

data class ExploreCatalogConfig(
    val seerrBaseUrl: String? = null,
    val seerrApiKey: String? = null,
    val traktClientId: String? = null,
    val traktAccessToken: String? = null,
    val traktBaseUrl: String = "https://api.trakt.tv",
    val anilistGraphqlUrl: String = "https://graphql.anilist.co",
    val malClientId: String? = null,
    val malAccessToken: String? = null,
    val malBaseUrl: String = "https://api.myanimelist.net/v2",
    val simklClientId: String? = null,
    val simklBaseUrl: String = "https://api.simkl.com",
    val mdblistApiKey: String? = null,
    val mdblistBaseUrl: String = "https://api.mdblist.com",
)

/**
 * Aggregates trending & watchlist discovery shelves across Trakt, AniList, MyAnimeList,
 * Simkl, MDBList, and Seerr, and reconciles each entry against local Jellyfin/Emby items by external ID.
 */
class ExploreCatalogAggregator(
    private val config: ExploreCatalogConfig,
    private val idMapper: ExternalIdMapper = ExternalIdMapper(),
    private val httpClient: OkHttpClient = FaserfHttpPool.baseClient,
) {
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    suspend fun loadShelves(
        localLibrary: List<MediaItem> = emptyList(),
        sources: Set<ExploreSource> = ExploreSource.entries.toSet(),
    ): List<ExploreShelf> {
        val shelves = mutableListOf<ExploreShelf>()
        if (ExploreSource.SEERR in sources && !config.seerrBaseUrl.isNullOrBlank() && !config.seerrApiKey.isNullOrBlank()) {
            runCatching { fetchSeerrTrending() }.getOrNull()?.let { if (it.isNotEmpty()) shelves.add(ExploreShelf("seerr-trending", ExploreSource.SEERR, "Trending on Seerr", it)) }
        }
        if (ExploreSource.TRAKT in sources && !config.traktClientId.isNullOrBlank()) {
            runCatching { fetchTraktTrending() }.getOrNull()?.let { if (it.isNotEmpty()) shelves.add(ExploreShelf("trakt-trending", ExploreSource.TRAKT, "Trending on Trakt", it)) }
        }
        if (ExploreSource.ANILIST in sources) {
            runCatching { fetchAniListTrending() }.getOrNull()?.let { if (it.isNotEmpty()) shelves.add(ExploreShelf("anilist-trending", ExploreSource.ANILIST, "Trending Anime (AniList)", it)) }
        }
        if (ExploreSource.MYANIMELIST in sources && (!config.malClientId.isNullOrBlank() || !config.malAccessToken.isNullOrBlank())) {
            runCatching { fetchMalRanking() }.getOrNull()?.let { if (it.isNotEmpty()) shelves.add(ExploreShelf("mal-top", ExploreSource.MYANIMELIST, "Top Airing (MAL)", it)) }
        }
        if (ExploreSource.SIMKL in sources && !config.simklClientId.isNullOrBlank()) {
            runCatching { fetchSimklTrending() }.getOrNull()?.let { if (it.isNotEmpty()) shelves.add(ExploreShelf("simkl-trending", ExploreSource.SIMKL, "Trending on Simkl", it)) }
        }
        if (ExploreSource.MDBLIST in sources && !config.mdblistApiKey.isNullOrBlank()) {
            runCatching { fetchMdblistTop() }.getOrNull()?.let { if (it.isNotEmpty()) shelves.add(ExploreShelf("mdblist-top", ExploreSource.MDBLIST, "Top Rated (MDBList)", it)) }
        }
        if (localLibrary.isEmpty()) return shelves
        return shelves.map { shelf ->
            shelf.copy(items = attachLocalMatches(shelf.items, localLibrary))
        }
    }

    /**
     * Links Explore catalog items back to matching Jellyfin/Emby library copies via external IDs.
     */
    fun attachLocalMatches(items: List<ExploreCatalogItem>, localLibrary: List<MediaItem>): List<ExploreCatalogItem> {
        val byImdb = HashMap<String, MediaItem>()
        val byTmdb = HashMap<String, MediaItem>()
        val byTvdb = HashMap<String, MediaItem>()
        for (local in localLibrary) {
            local.externalIds.imdbId?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }?.let { byImdb.putIfAbsent(it, local) }
            local.externalIds.tmdbId?.trim()?.takeIf { it.isNotEmpty() }?.let { byTmdb.putIfAbsent(it, local) }
            local.externalIds.tvdbId?.trim()?.takeIf { it.isNotEmpty() }?.let { byTvdb.putIfAbsent(it, local) }
        }
        return items.map { item ->
            val enriched = idMapper.enrich(item.ids)
            val matched = enriched.imdbId?.lowercase()?.let(byImdb::get)
                ?: enriched.tmdbId?.let(byTmdb::get)
                ?: enriched.tvdbId?.let(byTvdb::get)
            item.copy(
                ids = enriched,
                matchedLocalItemId = matched?.id,
                matchedServerId = matched?.serverId,
            )
        }
    }

    private suspend fun fetchSeerrTrending(): List<ExploreCatalogItem> = withContext(Dispatchers.IO) {
        val base = normalizeBaseUrl(requireNotNull(config.seerrBaseUrl))
        val key = requireNotNull(config.seerrApiKey)
        val req = Request.Builder().url("$base/api/v1/discover/trending").header("X-Api-Key", key).get().build()
        val root = JSONObject(executeChecked(req))
        root.optJSONArray("results").toObjectList().mapNotNull { obj ->
            val tmdb = obj.optIntOrNull("id")?.toString() ?: return@mapNotNull null
            val mediaType = obj.optNonBlankString("mediaType") ?: "movie"
            val title = obj.optNonBlankString("title") ?: obj.optNonBlankString("name") ?: return@mapNotNull null
            val poster = obj.optNonBlankString("posterPath")?.let { "https://image.tmdb.org/t/p/w342$it" }
            ExploreCatalogItem(
                id = "seerr:$mediaType:$tmdb",
                source = ExploreSource.SEERR,
                rowTitle = "Trending on Seerr",
                mediaKind = if (mediaType.equals("tv", true)) TrackerMediaKind.SHOW else TrackerMediaKind.MOVIE,
                title = title,
                year = (obj.optNonBlankString("releaseDate") ?: obj.optNonBlankString("firstAirDate"))?.take(4)?.toIntOrNull(),
                rating = obj.optDoubleOrNull("voteAverage"),
                posterUrl = poster,
                overview = obj.optNonBlankString("overview"),
                ids = idMapper.register(TrackerExternalIds(tmdbId = tmdb)),
            )
        }
    }

    private suspend fun fetchTraktTrending(): List<ExploreCatalogItem> = withContext(Dispatchers.IO) {
        val clientId = requireNotNull(config.traktClientId)
        val builder = Request.Builder()
            .url("${normalizeBaseUrl(config.traktBaseUrl)}/movies/trending?limit=20")
            .header("trakt-api-version", "2")
            .header("trakt-api-key", clientId)
            .get()
        config.traktAccessToken?.takeIf { it.isNotBlank() }?.let { builder.header("Authorization", "Bearer $it") }
        JSONArray(executeChecked(builder.build())).toObjectList().mapNotNull { row ->
            val movie = row.optJSONObject("movie") ?: return@mapNotNull null
            val title = movie.optNonBlankString("title") ?: return@mapNotNull null
            val ids = idMapper.register(TrackerExternalIds.fromJson(movie.optJSONObject("ids")))
            ExploreCatalogItem(
                id = "trakt:movie:${ids.traktId ?: ids.tmdbId ?: title}",
                source = ExploreSource.TRAKT,
                rowTitle = "Trending on Trakt",
                mediaKind = TrackerMediaKind.MOVIE,
                title = title,
                year = movie.optIntOrNull("year"),
                ids = ids,
            )
        }
    }

    private suspend fun fetchAniListTrending(): List<ExploreCatalogItem> = withContext(Dispatchers.IO) {
        val query = "query { Page(perPage: 20) { media(type: ANIME, sort: TRENDING_DESC) { id idMal title { romaji english } seasonYear averageScore description(asHtml: false) coverImage { large } } } }"
        val req = Request.Builder()
            .url(config.anilistGraphqlUrl)
            .post(JSONObject().put("query", query).toString().toRequestBody(jsonMediaType))
            .build()
        val root = JSONObject(executeChecked(req))
        root.optJSONObject("data")?.optJSONObject("Page")?.optJSONArray("media").toObjectList().mapNotNull { m ->
            val id = m.optIntOrNull("id") ?: return@mapNotNull null
            val t = m.optJSONObject("title")
            val title = t?.optNonBlankString("english") ?: t?.optNonBlankString("romaji") ?: return@mapNotNull null
            val ids = idMapper.register(TrackerExternalIds(anilistId = id, malId = m.optIntOrNull("idMal")))
            ExploreCatalogItem(
                id = "anilist:$id",
                source = ExploreSource.ANILIST,
                rowTitle = "Trending Anime (AniList)",
                mediaKind = TrackerMediaKind.ANIME,
                title = title,
                year = m.optIntOrNull("seasonYear"),
                rating = m.optDoubleOrNull("averageScore")?.div(10.0),
                posterUrl = m.optJSONObject("coverImage")?.optNonBlankString("large"),
                overview = m.optNonBlankString("description"),
                ids = ids,
            )
        }
    }

    private suspend fun fetchMalRanking(): List<ExploreCatalogItem> = withContext(Dispatchers.IO) {
        val builder = Request.Builder()
            .url("${normalizeBaseUrl(config.malBaseUrl)}/anime/ranking?ranking_type=airing&limit=20&fields=mean,start_date,main_picture")
            .get()
        config.malAccessToken?.takeIf { it.isNotBlank() }?.let { builder.header("Authorization", "Bearer $it") }
        config.malClientId?.takeIf { it.isNotBlank() }?.let { builder.header("X-MAL-CLIENT-ID", it) }
        JSONObject(executeChecked(builder.build())).optJSONArray("data").toObjectList().mapNotNull { row ->
            val node = row.optJSONObject("node") ?: return@mapNotNull null
            val id = node.optIntOrNull("id") ?: return@mapNotNull null
            val title = node.optNonBlankString("title") ?: return@mapNotNull null
            ExploreCatalogItem(
                id = "mal:$id",
                source = ExploreSource.MYANIMELIST,
                rowTitle = "Top Airing (MAL)",
                mediaKind = TrackerMediaKind.ANIME,
                title = title,
                year = node.optNonBlankString("start_date")?.take(4)?.toIntOrNull(),
                rating = node.optDoubleOrNull("mean"),
                posterUrl = node.optJSONObject("main_picture")?.optNonBlankString("medium"),
                ids = idMapper.register(TrackerExternalIds(malId = id)),
            )
        }
    }

    private suspend fun fetchSimklTrending(): List<ExploreCatalogItem> = withContext(Dispatchers.IO) {
        val clientId = requireNotNull(config.simklClientId)
        val req = Request.Builder()
            .url("${normalizeBaseUrl(config.simklBaseUrl)}/movies/trending?client_id=$clientId")
            .header("simkl-api-key", clientId)
            .get()
            .build()
        JSONArray(executeChecked(req)).toObjectList().mapNotNull { obj ->
            val title = obj.optNonBlankString("title") ?: return@mapNotNull null
            val ids = idMapper.register(TrackerExternalIds.fromJson(obj.optJSONObject("ids")))
            ExploreCatalogItem(
                id = "simkl:${ids.simklId ?: ids.imdbId ?: title}",
                source = ExploreSource.SIMKL,
                rowTitle = "Trending on Simkl",
                mediaKind = TrackerMediaKind.MOVIE,
                title = title,
                year = obj.optIntOrNull("year"),
                rating = obj.optJSONObject("ratings")?.optJSONObject("simkl")?.optDoubleOrNull("rating"),
                ids = ids,
            )
        }
    }

    private suspend fun fetchMdblistTop(): List<ExploreCatalogItem> = withContext(Dispatchers.IO) {
        val apiKey = requireNotNull(config.mdblistApiKey)
        val req = Request.Builder()
            .url("${normalizeBaseUrl(config.mdblistBaseUrl)}/lists/top?apikey=$apiKey")
            .get()
            .build()
        val arr = JSONArray(executeChecked(req))
        arr.toObjectList().mapNotNull { obj ->
            val title = obj.optNonBlankString("name") ?: obj.optNonBlankString("title") ?: return@mapNotNull null
            val ids = idMapper.register(TrackerExternalIds(imdbId = obj.optNonBlankString("imdb_id"), tmdbId = obj.optIntOrNull("tmdb_id")?.toString()))
            ExploreCatalogItem(
                id = "mdblist:${obj.optIntOrNull("id") ?: title}",
                source = ExploreSource.MDBLIST,
                rowTitle = "Top Rated (MDBList)",
                mediaKind = if (obj.optNonBlankString("mediatype").equals("show", true)) TrackerMediaKind.SHOW else TrackerMediaKind.MOVIE,
                title = title,
                year = obj.optIntOrNull("year"),
                rating = obj.optDoubleOrNull("score"),
                ids = ids,
            )
        }
    }

    private fun executeChecked(request: Request): String {
        httpClient.newCall(request).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw CinemaHttpException(statusCode = resp.code, url = request.url.toString(), responseBody = body)
            }
            return body
        }
    }
}
