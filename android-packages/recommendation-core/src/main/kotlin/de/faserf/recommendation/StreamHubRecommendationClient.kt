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
            val endpoint = buildEndpoint(baseUrl, "/StreamHub/Recommendations/EveningFeed")
            val url = endpoint.newBuilder()
                .addQueryParameter("userId", userId.trim())
                .addQueryParameter("preset", presetId.trim().ifEmpty { "all" })
                .addQueryParameter("count", count.coerceIn(1, 50).toString())
                .build()

            val body = executeForBody(applyToken(Request.Builder().url(url).get(), apiToken).build(), "evening feed")
            parseEveningFeed(body, fallbackPresetId = presetId)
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
        return parseCandidateArray(root.optJSONArray("items"))
    }

    internal fun parseEveningFeed(jsonBody: String, fallbackPresetId: String = "all"): EveningFeedPayload {
        if (jsonBody.isBlank()) {
            return EveningFeedPayload(presetId = fallbackPresetId, items = emptyList())
        }
        val root = JSONObject(jsonBody)
        return EveningFeedPayload(
            presetId = root.optString("presetId", fallbackPresetId).ifBlank { fallbackPresetId },
            items = parseCandidateArray(root.optJSONArray("items")),
            continuingItems = parseCandidateArray(root.optJSONArray("continuingItems")),
            signature = root.optString("signature", ""),
            generatedAtIso = root.optString("generatedAtIso").takeIf { it.isNotBlank() },
            stale = root.optBoolean("stale", false),
        )
    }

    internal fun parseWeeklyDigest(jsonBody: String): WeeklyDigestPayload {
        if (jsonBody.isBlank()) {
            return WeeklyDigestPayload(title = "", summary = "")
        }
        val root = JSONObject(jsonBody)
        return WeeklyDigestPayload(
            title = root.optString("title", ""),
            summary = root.optString("summary", ""),
            items = parseCandidateArray(root.optJSONArray("items")),
            generatedAtIso = root.optString("generatedAtIso").takeIf { it.isNotBlank() },
            periodStartIso = root.optString("periodStartIso").takeIf { it.isNotBlank() },
            periodEndIso = root.optString("periodEndIso").takeIf { it.isNotBlank() },
        )
    }

    private fun parseCandidateArray(items: JSONArray?): List<RecommendationCandidate> {
        if (items == null) return emptyList()
        val result = mutableListOf<RecommendationCandidate>()
        for (i in 0 until items.length()) {
            val obj = items.optJSONObject(i) ?: continue
            val title = obj.optString("title").trim()
            if (title.isEmpty()) continue
            val tmdbId = if (obj.has("tmdbId") && !obj.isNull("tmdbId")) obj.optInt("tmdbId") else null
            val slug = obj.optString("slug").trim()
            val id = slug.ifEmpty { tmdbId?.toString() ?: RecommendationGenreHelpers.normalizeTitleKey(title) }
            result.add(
                RecommendationCandidate(
                    id = id,
                    title = title,
                    mediaType = obj.optString("mediaType", "series").ifBlank { "series" },
                    genres = parseStringList(obj.optJSONArray("genres")),
                    tags = parseStringList(obj.optJSONArray("tags")),
                    tmdbId = tmdbId,
                    year = if (obj.has("year") && !obj.isNull("year")) obj.optInt("year") else null,
                    rating = if (obj.has("rating") && !obj.isNull("rating")) obj.optDouble("rating") else null,
                    voteCount = if (obj.has("voteCount") && !obj.isNull("voteCount")) obj.optInt("voteCount") else null,
                    episodeCount = if (obj.has("episodeCount") && !obj.isNull("episodeCount")) obj.optInt("episodeCount") else null,
                    overview = obj.optString("overview").takeIf { it.isNotBlank() },
                    posterUrl = obj.optString("posterUrl").takeIf { it.isNotBlank() },
                    originalLanguage = obj.optString("originalLanguage").takeIf { it.isNotBlank() },
                    isAnime = obj.optBoolean("isAnime", false),
                    isLocalLibrary = obj.optString("metadataSource").equals("local", ignoreCase = true),
                    reason = obj.optString("reason"),
                    metadataSource = obj.optString("metadataSource", "streamhub").ifBlank { "streamhub" },
                    slug = slug,
                    libraryId = obj.optString("libraryId").takeIf { it.isNotBlank() },
                    libraryName = obj.optString("libraryName").takeIf { it.isNotBlank() },
                    libraryCollectionType = obj.optString("libraryCollectionType").takeIf { it.isNotBlank() },
                    episodeRuntimeMin = if (obj.has("episodeRuntimeMin") && !obj.isNull("episodeRuntimeMin")) {
                        obj.optInt("episodeRuntimeMin")
                    } else {
                        null
                    },
                    newRegularEpisodeCount = obj.optInt("newRegularEpisodeCount", 0),
                    hasNewEpisodesWithin30d = obj.optBoolean("hasNewEpisodesWithin30d", false),
                    matchPercent = if (obj.has("matchPercent") && !obj.isNull("matchPercent")) obj.optInt("matchPercent") else null,
                    streamingProviders = parseStringList(obj.optJSONArray("streamingProviders")),
                    people = parseStringList(obj.optJSONArray("people")),
                    latestSeason = if (obj.has("latestSeason") && !obj.isNull("latestSeason")) obj.optInt("latestSeason") else null,
                    latestEpisode = if (obj.has("latestEpisode") && !obj.isNull("latestEpisode")) obj.optInt("latestEpisode") else null,
                    latestAddedUtc = obj.optString("latestAddedUtc").takeIf { it.isNotBlank() },
                ),
            )
        }
        return result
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
