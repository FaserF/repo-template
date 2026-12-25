// SPDX-License-Identifier: MIT
package de.faserf.cinemaproto.trackers

import de.faserf.network.FaserfHttpPool

import de.faserf.cinemaproto.common.CinemaHttpException
import de.faserf.cinemaproto.common.normalizeBaseUrl
import de.faserf.cinemaproto.common.optDoubleOrNull
import de.faserf.cinemaproto.common.optIntOrNull
import de.faserf.cinemaproto.common.optNonBlankString
import de.faserf.cinemaproto.common.toObjectList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

/**
 * Clean-room Trakt, AniList, MyAnimeList, and Simkl scrobbling queue,
 * watchlist sync, and cross-provider external ID resolution client.
 */
class ExternalTrackersClient(
    val config: TrackerAuthConfig,
    val idMapper: ExternalIdMapper = ExternalIdMapper(),
    private val httpClient: OkHttpClient = FaserfHttpPool.baseClient,
    private val maxRetries: Int = 5,
) {
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()
    private val queueLock = Any()
    private val pendingQueue = ArrayDeque<ScrobbleEvent>()

    fun enqueueScrobble(event: ScrobbleEvent): ScrobbleEvent {
        val enriched = event.copy(ids = idMapper.enrich(event.ids))
        synchronized(queueLock) {
            pendingQueue.addLast(enriched)
        }
        return enriched
    }

    fun pendingScrobbles(): List<ScrobbleEvent> = synchronized(queueLock) { pendingQueue.toList() }

    fun clearQueue() = synchronized(queueLock) { pendingQueue.clear() }

    /**
     * Drains queued scrobble events to all targeted configured providers.
     * Events failing on any provider are re-queued up to [maxRetries] attempts.
     */
    suspend fun flushScrobbleQueue(
        providers: Set<TrackerProvider> = config.configuredProviders(),
    ): List<ScrobbleDispatchResult> {
        val snapshot = synchronized(queueLock) {
            val copy = pendingQueue.toList()
            pendingQueue.clear()
            copy
        }
        if (snapshot.isEmpty() || providers.isEmpty()) {
            if (snapshot.isNotEmpty()) {
                synchronized(queueLock) { snapshot.forEach(pendingQueue::addLast) }
            }
            return emptyList()
        }

        val results = mutableListOf<ScrobbleDispatchResult>()
        val retryLater = mutableListOf<ScrobbleEvent>()
        for (rawEvent in snapshot) {
            val event = rawEvent.copy(ids = idMapper.enrich(rawEvent.ids))
            var anyFailed = false
            for (provider in providers) {
                val res = dispatchSingleScrobble(provider, event)
                results.add(res)
                if (!res.success) anyFailed = true
            }
            if (anyFailed && event.attempts + 1 < maxRetries) {
                retryLater.add(event.copy(attempts = event.attempts + 1))
            }
        }
        if (retryLater.isNotEmpty()) {
            synchronized(queueLock) { retryLater.forEach(pendingQueue::addLast) }
        }
        return results
    }

    /**
     * Pulls watchlist items across configured providers and enriches their external IDs via [idMapper].
     */
    suspend fun syncWatchlist(
        providers: Set<TrackerProvider> = config.configuredProviders(),
    ): List<WatchlistEntry> {
        val entries = mutableListOf<WatchlistEntry>()
        for (provider in providers) {
            val fetched = when (provider) {
                TrackerProvider.TRAKT -> fetchTraktWatchlist()
                TrackerProvider.ANILIST -> fetchAniListWatchlist()
                TrackerProvider.MYANIMELIST -> fetchMalWatchlist()
                TrackerProvider.SIMKL -> fetchSimklWatchlist()
            }
            entries.addAll(fetched.map { it.copy(ids = idMapper.register(it.ids)) })
        }
        return entries
    }

    /**
     * Pushes a planning/watchlist entry to the selected trackers.
     */
    suspend fun addToWatchlist(
        entry: WatchlistEntry,
        providers: Set<TrackerProvider> = config.configuredProviders(),
    ): List<ScrobbleDispatchResult> {
        val enriched = entry.copy(ids = idMapper.enrich(entry.ids))
        return providers.map { provider ->
            try {
                when (provider) {
                    TrackerProvider.TRAKT -> pushTraktWatchlist(enriched)
                    TrackerProvider.ANILIST -> pushAniListStatus(enriched.ids, status = "PLANNING", progress = null)
                    TrackerProvider.MYANIMELIST -> pushMalStatus(enriched.ids, status = "plan_to_watch", episodes = null)
                    TrackerProvider.SIMKL -> pushSimklWatchlist(enriched)
                }
                ScrobbleDispatchResult(provider, enriched.title, success = true, statusCode = 200)
            } catch (ex: CinemaHttpException) {
                ScrobbleDispatchResult(provider, enriched.title, success = false, statusCode = ex.statusCode, error = ex.message)
            } catch (ex: Exception) {
                ScrobbleDispatchResult(provider, enriched.title, success = false, error = ex.message)
            }
        }
    }

    private suspend fun dispatchSingleScrobble(
        provider: TrackerProvider,
        event: ScrobbleEvent,
    ): ScrobbleDispatchResult = try {
        when (provider) {
            TrackerProvider.TRAKT -> scrobbleTrakt(event)
            TrackerProvider.ANILIST -> scrobbleAniList(event)
            TrackerProvider.MYANIMELIST -> scrobbleMal(event)
            TrackerProvider.SIMKL -> scrobbleSimkl(event)
        }
        ScrobbleDispatchResult(provider, event.id, success = true, statusCode = 200)
    } catch (ex: CinemaHttpException) {
        ScrobbleDispatchResult(provider, event.id, success = false, statusCode = ex.statusCode, error = ex.message)
    } catch (ex: IOException) {
        ScrobbleDispatchResult(provider, event.id, success = false, error = ex.message)
    } catch (ex: IllegalArgumentException) {
        ScrobbleDispatchResult(provider, event.id, success = false, error = ex.message)
    }

    private suspend fun scrobbleTrakt(event: ScrobbleEvent) = withContext(Dispatchers.IO) {
        val clientId = requireNotNull(config.traktClientId) { "Missing Trakt clientId" }
        val token = requireNotNull(config.traktAccessToken) { "Missing Trakt accessToken" }
        val payload = JSONObject().apply {
            put("progress", event.progressPercent.coerceIn(0.0, 100.0))
            if (event.mediaKind == TrackerMediaKind.MOVIE) {
                put("movie", JSONObject().put("title", event.title).put("ids", event.ids.toJson()))
            } else {
                put("show", JSONObject().put("title", event.title).put("ids", event.ids.toJson()))
                put(
                    "episode",
                    JSONObject().apply {
                        event.seasonNumber?.let { put("season", it) }
                        event.episodeNumber?.let { put("number", it) }
                    },
                )
            }
        }
        val req = Request.Builder()
            .url("${normalizeBaseUrl(config.traktBaseUrl)}/scrobble/${event.action.wireName}")
            .header("Content-Type", "application/json")
            .header("trakt-api-version", "2")
            .header("trakt-api-key", clientId)
            .header("Authorization", "Bearer $token")
            .post(payload.toString().toRequestBody(jsonMediaType))
            .build()
        executeChecked(req)
    }

    private suspend fun scrobbleAniList(event: ScrobbleEvent) {
        val status = if (event.action == ScrobbleAction.STOP && event.progressPercent >= 80.0) "COMPLETED" else "CURRENT"
        pushAniListStatus(event.ids, status = status, progress = event.episodeNumber)
    }

    private suspend fun pushAniListStatus(
        ids: TrackerExternalIds,
        status: String,
        progress: Int?,
    ) = withContext(Dispatchers.IO) {
        val token = requireNotNull(config.anilistAccessToken) { "Missing AniList accessToken" }
        val mediaId = requireNotNull(ids.anilistId) { "Missing anilistId for AniList mutation" }
        val mutation =
            "mutation (\$mediaId: Int, \$status: MediaListStatus, \$progress: Int) { SaveMediaListEntry(mediaId: \$mediaId, status: \$status, progress: \$progress) { id status progress } }"
        val vars = JSONObject().apply {
            put("mediaId", mediaId)
            put("status", status)
            progress?.let { put("progress", it) }
        }
        val body = JSONObject().put("query", mutation).put("variables", vars)
        val req = Request.Builder()
            .url(config.anilistGraphqlUrl)
            .header("Authorization", "Bearer $token")
            .post(body.toString().toRequestBody(jsonMediaType))
            .build()
        executeChecked(req)
    }

    private suspend fun scrobbleMal(event: ScrobbleEvent) {
        val status = if (event.action == ScrobbleAction.STOP && event.progressPercent >= 80.0) "completed" else "watching"
        pushMalStatus(event.ids, status = status, episodes = event.episodeNumber)
    }

    private suspend fun pushMalStatus(
        ids: TrackerExternalIds,
        status: String,
        episodes: Int?,
    ) = withContext(Dispatchers.IO) {
        val token = requireNotNull(config.malAccessToken) { "Missing MyAnimeList accessToken" }
        val malId = requireNotNull(ids.malId) { "Missing malId for MyAnimeList update" }
        val form = FormBody.Builder().add("status", status).apply {
            episodes?.let { add("num_watched_episodes", it.toString()) }
        }.build()
        val builder = Request.Builder()
            .url("${normalizeBaseUrl(config.malBaseUrl)}/anime/$malId/my_list_status")
            .header("Authorization", "Bearer $token")
            .patch(form)
        config.malClientId?.takeIf { it.isNotBlank() }?.let { builder.header("X-MAL-CLIENT-ID", it) }
        executeChecked(builder.build())
    }

    private suspend fun scrobbleSimkl(event: ScrobbleEvent) = withContext(Dispatchers.IO) {
        val clientId = requireNotNull(config.simklClientId) { "Missing Simkl clientId" }
        val token = requireNotNull(config.simklAccessToken) { "Missing Simkl accessToken" }
        val payload = JSONObject().apply {
            put("progress", event.progressPercent.coerceIn(0.0, 100.0))
            if (event.mediaKind == TrackerMediaKind.MOVIE) {
                put("movie", JSONObject().put("title", event.title).put("ids", event.ids.toJson()))
            } else {
                put("show", JSONObject().put("title", event.title).put("ids", event.ids.toJson()))
                put(
                    "episode",
                    JSONObject().apply {
                        event.seasonNumber?.let { put("season", it) }
                        event.episodeNumber?.let { put("number", it) }
                    },
                )
            }
        }
        val req = Request.Builder()
            .url("${normalizeBaseUrl(config.simklBaseUrl)}/scrobble/${event.action.wireName}")
            .header("simkl-api-key", clientId)
            .header("Authorization", "Bearer $token")
            .post(payload.toString().toRequestBody(jsonMediaType))
            .build()
        executeChecked(req)
    }

    private suspend fun fetchTraktWatchlist(): List<WatchlistEntry> = withContext(Dispatchers.IO) {
        val clientId = config.traktClientId ?: return@withContext emptyList()
        val token = config.traktAccessToken ?: return@withContext emptyList()
        val req = Request.Builder()
            .url("${normalizeBaseUrl(config.traktBaseUrl)}/sync/watchlist")
            .header("trakt-api-version", "2")
            .header("trakt-api-key", clientId)
            .header("Authorization", "Bearer $token")
            .get()
            .build()
        val arr = JSONArray(executeChecked(req))
        arr.toObjectList().mapNotNull { obj ->
            val type = obj.optNonBlankString("type") ?: "movie"
            val mediaObj = obj.optJSONObject(type) ?: return@mapNotNull null
            val kind = if (type.equals("movie", ignoreCase = true)) TrackerMediaKind.MOVIE else TrackerMediaKind.SHOW
            WatchlistEntry(
                provider = TrackerProvider.TRAKT,
                mediaKind = kind,
                title = mediaObj.optNonBlankString("title") ?: "",
                ids = TrackerExternalIds.fromJson(mediaObj.optJSONObject("ids")),
                status = "PLANNING",
            )
        }
    }

    private suspend fun fetchAniListWatchlist(): List<WatchlistEntry> = withContext(Dispatchers.IO) {
        val token = config.anilistAccessToken ?: return@withContext emptyList()
        val query = "query { MediaListCollection(type: ANIME, status: PLANNING) { lists { entries { progress score media { id idMal title { romaji english } } } } } }"
        val req = Request.Builder()
            .url(config.anilistGraphqlUrl)
            .header("Authorization", "Bearer $token")
            .post(JSONObject().put("query", query).toString().toRequestBody(jsonMediaType))
            .build()
        val root = JSONObject(executeChecked(req))
        val lists = root.optJSONObject("data")?.optJSONObject("MediaListCollection")?.optJSONArray("lists").toObjectList()
        buildList {
            for (listObj in lists) {
                for (entry in listObj.optJSONArray("entries").toObjectList()) {
                    val media = entry.optJSONObject("media") ?: continue
                    val titleObj = media.optJSONObject("title")
                    val title = titleObj?.optNonBlankString("english") ?: titleObj?.optNonBlankString("romaji") ?: ""
                    add(
                        WatchlistEntry(
                            provider = TrackerProvider.ANILIST,
                            mediaKind = TrackerMediaKind.ANIME,
                            title = title,
                            ids = TrackerExternalIds(
                                anilistId = media.optIntOrNull("id"),
                                malId = media.optIntOrNull("idMal"),
                            ),
                            status = "PLANNING",
                            progressEpisodes = entry.optIntOrNull("progress"),
                            score = entry.optDoubleOrNull("score"),
                        ),
                    )
                }
            }
        }
    }

    private suspend fun fetchMalWatchlist(): List<WatchlistEntry> = withContext(Dispatchers.IO) {
        val token = config.malAccessToken ?: return@withContext emptyList()
        val builder = Request.Builder()
            .url("${normalizeBaseUrl(config.malBaseUrl)}/users/@me/animelist?status=plan_to_watch&fields=list_status")
            .header("Authorization", "Bearer $token")
            .get()
        config.malClientId?.takeIf { it.isNotBlank() }?.let { builder.header("X-MAL-CLIENT-ID", it) }
        val root = JSONObject(executeChecked(builder.build()))
        root.optJSONArray("data").toObjectList().mapNotNull { row ->
            val node = row.optJSONObject("node") ?: return@mapNotNull null
            val listStatus = row.optJSONObject("list_status")
            WatchlistEntry(
                provider = TrackerProvider.MYANIMELIST,
                mediaKind = TrackerMediaKind.ANIME,
                title = node.optNonBlankString("title") ?: "",
                ids = TrackerExternalIds(malId = node.optIntOrNull("id")),
                status = listStatus?.optNonBlankString("status") ?: "plan_to_watch",
                progressEpisodes = listStatus?.optIntOrNull("num_episodes_watched"),
                score = listStatus?.optDoubleOrNull("score"),
            )
        }
    }

    private suspend fun fetchSimklWatchlist(): List<WatchlistEntry> = withContext(Dispatchers.IO) {
        val clientId = config.simklClientId ?: return@withContext emptyList()
        val token = config.simklAccessToken ?: return@withContext emptyList()
        val req = Request.Builder()
            .url("${normalizeBaseUrl(config.simklBaseUrl)}/sync/all-items/shows/plantowatch")
            .header("simkl-api-key", clientId)
            .header("Authorization", "Bearer $token")
            .get()
            .build()
        val root = JSONObject(executeChecked(req))
        root.optJSONArray("shows").toObjectList().mapNotNull { row ->
            val show = row.optJSONObject("show") ?: return@mapNotNull null
            WatchlistEntry(
                provider = TrackerProvider.SIMKL,
                mediaKind = TrackerMediaKind.SHOW,
                title = show.optNonBlankString("title") ?: "",
                ids = TrackerExternalIds.fromJson(show.optJSONObject("ids")),
                status = row.optNonBlankString("status") ?: "plantowatch",
            )
        }
    }

    private suspend fun pushTraktWatchlist(entry: WatchlistEntry) = withContext(Dispatchers.IO) {
        val clientId = requireNotNull(config.traktClientId) { "Missing Trakt clientId" }
        val token = requireNotNull(config.traktAccessToken) { "Missing Trakt accessToken" }
        val key = if (entry.mediaKind == TrackerMediaKind.MOVIE) "movies" else "shows"
        val body = JSONObject().put(key, JSONArray().put(JSONObject().put("ids", entry.ids.toJson())))
        val req = Request.Builder()
            .url("${normalizeBaseUrl(config.traktBaseUrl)}/sync/watchlist")
            .header("trakt-api-version", "2")
            .header("trakt-api-key", clientId)
            .header("Authorization", "Bearer $token")
            .post(body.toString().toRequestBody(jsonMediaType))
            .build()
        executeChecked(req)
    }

    private suspend fun pushSimklWatchlist(entry: WatchlistEntry) = withContext(Dispatchers.IO) {
        val clientId = requireNotNull(config.simklClientId) { "Missing Simkl clientId" }
        val token = requireNotNull(config.simklAccessToken) { "Missing Simkl accessToken" }
        val key = if (entry.mediaKind == TrackerMediaKind.MOVIE) "movies" else "shows"
        val item = JSONObject().put("to", "plantowatch").put("ids", entry.ids.toJson())
        val body = JSONObject().put(key, JSONArray().put(item))
        val req = Request.Builder()
            .url("${normalizeBaseUrl(config.simklBaseUrl)}/sync/add-to-list")
            .header("simkl-api-key", clientId)
            .header("Authorization", "Bearer $token")
            .post(body.toString().toRequestBody(jsonMediaType))
            .build()
        executeChecked(req)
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
