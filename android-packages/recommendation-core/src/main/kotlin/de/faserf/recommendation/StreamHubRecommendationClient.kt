// SPDX-License-Identifier: MIT
package de.faserf.recommendation

import de.faserf.network.FaserfHttpPool

import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject

/**
 * OkHttp client calling Jellyfin StreamHub's `/StreamHub/Recommendations/Generate` endpoint.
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
            val normalizedBase = baseUrl.trim().trimEnd('/')
            val endpoint = "$normalizedBase/StreamHub/Recommendations/Generate".toHttpUrlOrNull()
                ?: throw IllegalArgumentException("Invalid StreamHub base URL")

            val urlBuilder = endpoint.newBuilder()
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

            val requestBuilder = Request.Builder()
                .url(urlBuilder.build())
                .get()
            if (!apiToken.isNullOrBlank()) {
                requestBuilder.header("X-Emby-Token", apiToken.trim())
            }

            httpClient.newCall(requestBuilder.build()).execute().use { response ->
                val body = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    throw IOException("StreamHub recommendation request failed with HTTP ${response.code}")
                }
                parseResponse(body)
            }
        }
    }

    internal fun parseResponse(jsonBody: String): List<RecommendationCandidate> {
        if (jsonBody.isBlank()) return emptyList()
        val root = JSONObject(jsonBody)
        val items = root.optJSONArray("items") ?: JSONArray()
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
                ),
            )
        }
        return result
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
}
