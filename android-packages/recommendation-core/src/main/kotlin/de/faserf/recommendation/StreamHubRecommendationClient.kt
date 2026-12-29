// SPDX-License-Identifier: MIT
package de.faserf.recommendation

import de.faserf.network.FaserfHttpPool
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

/**
 * OkHttp client calling Jellyfin StreamHub recommendation endpoints:
 * Generate, Evening feed, Weekly digest, Dismiss (POST/DELETE), and Request (POST).
 */
class StreamHubRecommendationClient(
    private val httpClient: OkHttpClient = FaserfHttpPool.baseClient,
) {
    suspend fun generate(
        baseUrl: String,
        userId: String,
        count: Int,
        config: RecommendationProfileConfig = RecommendationProfileConfig(),
        apiToken: String? = null,
    ): Result<List<RecommendationCandidate>> = withContext(Dispatchers.IO) {
        runCatching {
            val endpoint = buildEndpoint(baseUrl, "/StreamHub/Recommendations/Generate")
            val url = endpoint.newBuilder()
                .addQueryParameter("userId", userId.trim())
                .addQueryParameter("count", count.coerceIn(1, 50).toString())
                .addQueryParameter("seriesRatioPct", config.seriesRatioPct.toString())
                .addQueryParameter("animeRatioPct", config.animeRatioPct.toString())
                .addQueryParameter("excludedTags", config.excludedTags.joinToString(","))
                .addQueryParameter("excludeInProgress", config.excludeInProgress.toString())
                .addQueryParameter("minRating", config.minRating.toString())
                .addQueryParameter("minEpisodes", config.minEpisodes.toString())
                .addQueryParameter("minYear", config.minYear.toString())
                .addQueryParameter("maxYear", config.maxYear.toString())
                .addQueryParameter("excludedGenres", config.excludedGenres.joinToString(","))
                .addQueryParameter("excludedLanguages", config.excludedLanguages.joinToString(","))
                .addQueryParameter("source", config.sourceMode.wireValue)
                .build()

            val body = executeForBody(applyToken(Request.Builder().url(url).get(), apiToken).build(), "recommendation")
            parseResponse(body)
        }
    }

    suspend fun fetchEveningFeed(
        baseUrl: String,
        userId: String,
        presetId: String = "all",
        count: Int = 20,
        apiToken: String? = null,
    ): Result<EveningFeedPayload> = withContext(Dispatchers.IO) {
        runCatching {
            val normalizedPreset = EveningPresetSelector.normalizePresetId(presetId)
            val endpoint = buildEndpoint(baseUrl, "/StreamHub/Recommendations/EveningFeed")
            val url = endpoint.newBuilder()
                .addQueryParameter("userId", userId.trim())
                .addQueryParameter("preset", normalizedPreset)
                .addQueryParameter("count", count.coerceIn(1, 50).toString())
                .build()

            val body = executeForBody(applyToken(Request.Builder().url(url).get(), apiToken).build(), "evening feed")
            parseEveningFeed(body, fallbackPresetId = normalizedPreset)
        }
    }

    suspend fun fetchWeeklyDigest(
        baseUrl: String,
        userId: String,
        apiToken: String? = null,
    ): Result<WeeklyDigestPayload> = withContext(Dispatchers.IO) {
        runCatching {
            val endpoint = buildEndpoint(baseUrl, "/StreamHub/Newsletter/Digest")
            val url = endpoint.newBuilder()
                .addQueryParameter("userId", userId.trim())
                .build()

            val body = executeForBody(applyToken(Request.Builder().url(url).get(), apiToken).build(), "weekly digest")
            parseWeeklyDigest(body)
        }
    }

    suspend fun submitDismiss(
        baseUrl: String,
        userId: String,
        itemKey: String,
        reason: String? = null,
        apiToken: String? = null,
    ): Result<Boolean> = withContext(Dispatchers.IO) {
        runCatching {
            val endpoint = buildEndpoint(baseUrl, "/StreamHub/Recommendations/Dismiss")
            val payload = JSONObject()
                .put("userId", userId.trim())
                .put("itemKey", itemKey.trim())
                .apply {
                    if (!reason.isNullOrBlank()) put("reason", reason.trim())
                }
            val request = applyToken(
                Request.Builder()
                    .url(endpoint)
                    .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE)),
                apiToken,
            ).build()
            executeSuccess(request, "dismiss")
        }
    }

    suspend fun removeDismiss(
        baseUrl: String,
        userId: String,
        itemKey: String,
        apiToken: String? = null,
    ): Result<Boolean> = withContext(Dispatchers.IO) {
        runCatching {
            val endpoint = buildEndpoint(baseUrl, "/StreamHub/Recommendations/Dismiss")
            val url = endpoint.newBuilder()
                .addQueryParameter("userId", userId.trim())
                .addQueryParameter("itemKey", itemKey.trim())
                .build()
            val request = applyToken(Request.Builder().url(url).delete(), apiToken).build()
            executeSuccess(request, "remove dismiss")
        }
    }

    suspend fun submitRequest(
        baseUrl: String,
        userId: String,
        tmdbId: Int,
        mediaType: String,
        title: String? = null,
        apiToken: String? = null,
    ): Result<Boolean> = withContext(Dispatchers.IO) {
        runCatching {
            val endpoint = buildEndpoint(baseUrl, "/StreamHub/Recommendations/Request")
            val payload = JSONObject()
                .put("userId", userId.trim())
                .put("tmdbId", tmdbId)
                .put("mediaType", mediaType.trim())
                .apply {
                    if (!title.isNullOrBlank()) put("title", title.trim())
                }
            val request = applyToken(
                Request.Builder()
                    .url(endpoint)
                    .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE)),
                apiToken,
            ).build()
            executeSuccess(request, "request")
        }
    }

    internal fun parseResponse(jsonBody: String): List<RecommendationCandidate> {
        if (jsonBody.isBlank()) return emptyList()
        val root = JSONObject(jsonBody)
        return parseCandidateArray(optJsonArrayAny(root, "items", "Items"))
    }

    internal fun parseEveningFeed(jsonBody: String, fallbackPresetId: String = "all"): EveningFeedPayload {
        if (jsonBody.isBlank()) {
            return EveningFeedPayload(
                presetId = EveningPresetSelector.normalizePresetId(fallbackPresetId),
                items = emptyList(),
            )
        }
        val root = JSONObject(jsonBody)
        val rawPreset = optStringAny(root, "presetId", "PresetId", "activePreset", "ActivePreset")
            ?: fallbackPresetId
        val itemsArr = optJsonArrayAny(root, "items", "Items")
        val combinedItems = if (itemsArr != null) {
            parseCandidateArray(itemsArr)
        } else {
            val local = parseCandidateArray(
                optJsonArrayAny(root, "localLibraryPicks", "LocalLibraryPicks"),
                defaultIsLocal = true,
            )
            val seerr = parseCandidateArray(
                optJsonArrayAny(root, "seerrDiscoveryPicks", "SeerrDiscoveryPicks"),
                defaultIsLocal = false,
            )
            local + seerr
        }
        val continuingArr = optJsonArrayAny(
            root,
            "continuingItems",
            "ContinuingItems",
            "catchUpNewEpisodes",
            "CatchUpNewEpisodes",
        )
        val continuing = parseCatchUpOrCandidateArray(continuingArr)
        return EveningFeedPayload(
            presetId = EveningPresetSelector.normalizePresetId(rawPreset),
            items = combinedItems,
            continuingItems = continuing,
            signature = optStringAny(root, "signature", "Signature").orEmpty(),
            generatedAtIso = optStringAny(root, "generatedAtIso", "GeneratedAtIso", "generatedAtUtc", "GeneratedAtUtc"),
            stale = optBoolAny(root, "stale", "Stale") ?: false,
        )
    }

    internal fun parseWeeklyDigest(jsonBody: String): WeeklyDigestPayload {
        if (jsonBody.isBlank()) {
            return WeeklyDigestPayload(title = "", summary = "")
        }
        val root = JSONObject(jsonBody)
        val itemsArr = optJsonArrayAny(root, "items", "Items")
        val digestItems = if (itemsArr != null) {
            parseCandidateArray(itemsArr)
        } else {
            val local = parseCandidateArray(
                optJsonArrayAny(root, "newInJellyfinForYou", "NewInJellyfinForYou"),
                defaultIsLocal = true,
            )
            val seerr = parseCandidateArray(
                optJsonArrayAny(root, "weekendGemsAndSeerr", "WeekendGemsAndSeerr"),
                defaultIsLocal = false,
            )
            val catchUp = parseCatchUpOrCandidateArray(
                optJsonArrayAny(root, "newEpisodesForYou", "NewEpisodesForYou"),
            )
            local + seerr + catchUp
        }
        return WeeklyDigestPayload(
            title = optStringAny(root, "title", "Title", "headline", "Headline").orEmpty(),
            summary = optStringAny(root, "summary", "Summary").orEmpty(),
            items = digestItems,
            generatedAtIso = optStringAny(root, "generatedAtIso", "GeneratedAtIso", "generatedAtUtc", "GeneratedAtUtc"),
            periodStartIso = optStringAny(root, "periodStartIso", "PeriodStartIso", "periodStartUtc", "PeriodStartUtc"),
            periodEndIso = optStringAny(root, "periodEndIso", "PeriodEndIso", "periodEndUtc", "PeriodEndUtc"),
        )
    }

    private fun parseCatchUpOrCandidateArray(items: JSONArray?): List<RecommendationCandidate> {
        if (items == null) return emptyList()
        val first = items.optJSONObject(0) ?: return emptyList()
        val isCatchUp = optStringAny(first, "seriesTitle", "SeriesTitle", "seriesId", "SeriesId") != null
        return if (isCatchUp) parseCatchUpArray(items) else parseCandidateArray(items, defaultIsLocal = true)
    }

    private fun parseCatchUpArray(items: JSONArray): List<RecommendationCandidate> {
        val result = mutableListOf<RecommendationCandidate>()
        for (i in 0 until items.length()) {
            val obj = items.optJSONObject(i) ?: continue
            val title = optStringAny(obj, "seriesTitle", "SeriesTitle", "title", "Title") ?: continue
            val id = optStringAny(obj, "seriesId", "SeriesId", "id", "Id")
                ?: RecommendationGenreHelpers.normalizeTitleKey(title)
            val newEpCount = optIntAny(obj, "newEpisodeCount", "NewEpisodeCount", "newRegularEpisodeCount") ?: 0
            result.add(
                RecommendationCandidate(
                    id = id,
                    title = title,
                    mediaType = "series",
                    genres = parseStringList(optJsonArrayAny(obj, "genres", "Genres")),
                    tmdbId = optIntAny(obj, "tmdbId", "TmdbId"),
                    year = optIntAny(obj, "year", "Year"),
                    rating = optDoubleAny(obj, "rating", "Rating"),
                    posterUrl = optStringAny(obj, "posterUrl", "PosterUrl"),
                    isAnime = optBoolAny(obj, "isAnime", "IsAnime") ?: false,
                    isLocalLibrary = true,
                    reason = optStringAny(obj, "reason", "Reason").orEmpty(),
                    metadataSource = "local",
                    libraryName = optStringAny(obj, "libraryName", "LibraryName"),
                    episodeRuntimeMin = optIntAny(obj, "runtimeMinutes", "RuntimeMinutes", "episodeRuntimeMin", "EpisodeRuntimeMinutes"),
                    newRegularEpisodeCount = newEpCount,
                    hasNewEpisodesWithin30d = true,
                    latestSeason = optIntAny(obj, "latestSeason", "LatestSeason"),
                    latestEpisode = optIntAny(obj, "latestEpisode", "LatestEpisode"),
                    latestAddedUtc = optStringAny(obj, "latestAddedUtc", "LatestAddedUtc", "latestEpisodeUtc", "LatestEpisodeUtc"),
                ),
            )
        }
        return result
    }

    private fun parseCandidateArray(items: JSONArray?, defaultIsLocal: Boolean? = null): List<RecommendationCandidate> {
        if (items == null) return emptyList()
        val result = mutableListOf<RecommendationCandidate>()
        for (i in 0 until items.length()) {
            val obj = items.optJSONObject(i) ?: continue
            val title = optStringAny(obj, "title", "Title") ?: continue
            val tmdbId = optIntAny(obj, "tmdbId", "TmdbId")
            val slug = optStringAny(obj, "slug", "Slug").orEmpty()
            val itemId = optStringAny(obj, "itemId", "ItemId", "id", "Id")
            val id = itemId ?: slug.ifEmpty { tmdbId?.toString() ?: RecommendationGenreHelpers.normalizeTitleKey(title) }
            val metadataSource = optStringAny(obj, "metadataSource", "MetadataSource") ?: "streamhub"
            val isLocal = optBoolAny(obj, "isLocalLibrary", "IsLocalLibrary")
                ?: defaultIsLocal
                ?: metadataSource.equals("local", ignoreCase = true)
            result.add(
                RecommendationCandidate(
                    id = id,
                    title = title,
                    mediaType = optStringAny(obj, "mediaType", "MediaType") ?: "series",
                    genres = parseStringList(optJsonArrayAny(obj, "genres", "Genres")),
                    tags = parseStringList(optJsonArrayAny(obj, "tags", "Tags")),
                    tmdbId = tmdbId,
                    year = optIntAny(obj, "year", "Year"),
                    rating = optDoubleAny(obj, "rating", "Rating"),
                    voteCount = optIntAny(obj, "voteCount", "VoteCount"),
                    episodeCount = optIntAny(obj, "episodeCount", "EpisodeCount"),
                    overview = optStringAny(obj, "overview", "Overview"),
                    posterUrl = optStringAny(obj, "posterUrl", "PosterUrl"),
                    originalLanguage = optStringAny(obj, "originalLanguage", "OriginalLanguage"),
                    isAnime = optBoolAny(obj, "isAnime", "IsAnime") ?: false,
                    isLocalLibrary = isLocal,
                    reason = optStringAny(obj, "reason", "Reason").orEmpty(),
                    metadataSource = metadataSource,
                    slug = slug,
                    libraryId = optStringAny(obj, "libraryId", "LibraryId"),
                    libraryName = optStringAny(obj, "libraryName", "LibraryName"),
                    libraryCollectionType = optStringAny(obj, "libraryCollectionType", "LibraryCollectionType"),
                    episodeRuntimeMin = optIntAny(
                        obj,
                        "episodeRuntimeMin",
                        "episodeRuntimeMinutes",
                        "EpisodeRuntimeMinutes",
                        "runtimeMinutes",
                        "RuntimeMinutes",
                    ),
                    newRegularEpisodeCount = optIntAny(
                        obj,
                        "newRegularEpisodeCount",
                        "newEpisodeCount",
                        "NewEpisodeCount",
                    ) ?: 0,
                    hasNewEpisodesWithin30d = optBoolAny(
                        obj,
                        "hasNewEpisodesWithin30d",
                        "isContinuingNewEpisodes",
                        "IsContinuingNewEpisodes",
                    ) ?: false,
                    matchPercent = optIntAny(obj, "matchPercent", "MatchPercent"),
                    streamingProviders = parseStringList(optJsonArrayAny(obj, "streamingProviders", "StreamingProviders")),
                    people = parseStringList(optJsonArrayAny(obj, "people", "People")),
                    latestSeason = optIntAny(obj, "latestSeason", "LatestSeason"),
                    latestEpisode = optIntAny(obj, "latestEpisode", "LatestEpisode"),
                    latestAddedUtc = optStringAny(obj, "latestAddedUtc", "LatestAddedUtc"),
                ),
            )
        }
        return result
    }

    private fun optJsonArrayAny(obj: JSONObject, vararg keys: String): JSONArray? {
        for (key in keys) {
            if (obj.has(key) && !obj.isNull(key)) {
                obj.optJSONArray(key)?.let { return it }
            }
        }
        return null
    }

    private fun optStringAny(obj: JSONObject, vararg keys: String): String? {
        for (key in keys) {
            if (obj.has(key) && !obj.isNull(key)) {
                val value = obj.optString(key).trim()
                if (value.isNotEmpty() && !value.equals("null", ignoreCase = true)) return value
            }
        }
        return null
    }

    private fun optIntAny(obj: JSONObject, vararg keys: String): Int? {
        for (key in keys) {
            if (obj.has(key) && !obj.isNull(key)) {
                val value = obj.opt(key)
                when (value) {
                    is Number -> return value.toInt()
                    is String -> value.trim().toIntOrNull()?.let { return it }
                }
            }
        }
        return null
    }

    private fun optDoubleAny(obj: JSONObject, vararg keys: String): Double? {
        for (key in keys) {
            if (obj.has(key) && !obj.isNull(key)) {
                val value = obj.opt(key)
                when (value) {
                    is Number -> return value.toDouble()
                    is String -> value.trim().toDoubleOrNull()?.let { return it }
                }
            }
        }
        return null
    }

    private fun optBoolAny(obj: JSONObject, vararg keys: String): Boolean? {
        for (key in keys) {
            if (obj.has(key) && !obj.isNull(key)) {
                val value = obj.opt(key)
                when (value) {
                    is Boolean -> return value
                    is String -> return value.trim().toBooleanStrictOrNull() ?: continue
                }
            }
        }
        return null
    }

    private fun buildEndpoint(baseUrl: String, path: String) =
        "${baseUrl.trim().trimEnd('/')}$path".toHttpUrlOrNull()
            ?: throw IllegalArgumentException("Invalid StreamHub base URL")

    private fun applyToken(builder: Request.Builder, apiToken: String?): Request.Builder {
        val clean = apiToken?.trim().orEmpty()
        if (clean.isNotEmpty()) {
            builder.header("X-Emby-Token", clean)
            builder.header(
                "Authorization",
                "MediaBrowser Client=\"Cevlon\", Device=\"Cevlon\", DeviceId=\"cevlon-streamhub\", Version=\"1.0\", Token=\"$clean\"",
            )
        }
        return builder
    }

    private fun executeForBody(request: Request, label: String): String =
        httpClient.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw IOException("StreamHub $label request failed with HTTP ${response.code}")
            }
            body
        }

    private fun executeSuccess(request: Request, label: String): Boolean =
        httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("StreamHub $label request failed with HTTP ${response.code}")
            }
            true
        }

    private fun parseStringList(array: JSONArray?): List<String> {
        if (array == null) return emptyList()
        val list = mutableListOf<String>()
        for (i in 0 until array.length()) {
            val value = array.optString(i).trim()
            if (value.isNotEmpty()) list.add(value)
        }
        return list
    }

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}
