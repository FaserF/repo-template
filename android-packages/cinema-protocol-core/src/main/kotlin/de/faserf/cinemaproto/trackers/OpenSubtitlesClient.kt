// SPDX-License-Identifier: MIT
package de.faserf.cinemaproto.trackers

import de.faserf.cinemaproto.common.CinemaHttpException
import de.faserf.cinemaproto.common.encodeQueryParam
import de.faserf.cinemaproto.common.normalizeBaseUrl
import de.faserf.cinemaproto.common.optBoolOrNull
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
import org.json.JSONObject

data class OpenSubtitlesConfig(
    val apiKey: String,
    val baseUrl: String = "https://api.opensubtitles.com/api/v1",
    val userAgent: String = "FaserFCinema v1.0",
    val authToken: String? = null,
)

data class OpenSubtitleResult(
    val subtitleId: String,
    val fileId: Int,
    val fileName: String,
    val language: String,
    val downloadCount: Int = 0,
    val hearingImpaired: Boolean = false,
    val isTrusted: Boolean = false,
    val format: String = "srt",
)

data class OpenSubtitleDownload(
    val link: String,
    val fileName: String,
    val remainingDownloads: Int? = null,
)

/**
 * Clean-room OpenSubtitles REST v1 API client for subtitle search & download URL resolution.
 */
class OpenSubtitlesClient(
    private val config: OpenSubtitlesConfig,
    private val httpClient: OkHttpClient = FaserfHttpPool.baseClient,
) {
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    suspend fun search(
        query: String? = null,
        imdbId: String? = null,
        tmdbId: String? = null,
        languages: List<String> = listOf("en"),
        seasonNumber: Int? = null,
        episodeNumber: Int? = null,
    ): List<OpenSubtitleResult> = withContext(Dispatchers.IO) {
        val params = buildMap<String, String> {
            query?.takeIf { it.isNotBlank() }?.let { put("query", it.trim()) }
            imdbId?.trim()?.removePrefix("tt")?.takeIf { it.isNotEmpty() }?.let { put("imdb_id", it) }
            tmdbId?.trim()?.takeIf { it.isNotEmpty() }?.let { put("tmdb_id", it) }
            if (languages.isNotEmpty()) put("languages", languages.joinToString(",") { it.trim().lowercase() })
            seasonNumber?.let { put("season_number", it.toString()) }
            episodeNumber?.let { put("episode_number", it.toString()) }
        }
        val qs = params.entries.joinToString("&") { "${encodeQueryParam(it.key)}=${encodeQueryParam(it.value)}" }
        val url = "${normalizeBaseUrl(config.baseUrl)}/subtitles${if (qs.isEmpty()) "" else "?$qs"}"
        val req = authorizedBuilder(url).get().build()
        val root = JSONObject(executeChecked(req))
        root.optJSONArray("data").toObjectList().mapNotNull { row ->
            val attrs = row.optJSONObject("attributes") ?: return@mapNotNull null
            val firstFile = attrs.optJSONArray("files").toObjectList().firstOrNull() ?: return@mapNotNull null
            val fileId = firstFile.optIntOrNull("file_id") ?: return@mapNotNull null
            OpenSubtitleResult(
                subtitleId = row.optNonBlankString("id") ?: fileId.toString(),
                fileId = fileId,
                fileName = firstFile.optNonBlankString("file_name") ?: "subtitle.srt",
                language = attrs.optNonBlankString("language") ?: "en",
                downloadCount = attrs.optIntOrNull("download_count") ?: 0,
                hearingImpaired = attrs.optBoolOrNull("hearing_impaired") ?: false,
                isTrusted = attrs.optBoolOrNull("from_trusted") ?: false,
            )
        }
    }

    suspend fun requestDownloadLink(fileId: Int, subFormat: String = "srt"): OpenSubtitleDownload = withContext(Dispatchers.IO) {
        val body = JSONObject().put("file_id", fileId).put("sub_format", subFormat)
        val req = authorizedBuilder("${normalizeBaseUrl(config.baseUrl)}/download")
            .post(body.toString().toRequestBody(jsonMediaType))
            .build()
        val json = JSONObject(executeChecked(req))
        OpenSubtitleDownload(
            link = requireNotNull(json.optNonBlankString("link")) { "OpenSubtitles download response missing link" },
            fileName = json.optNonBlankString("file_name") ?: "subtitle.$subFormat",
            remainingDownloads = json.optIntOrNull("remaining"),
        )
    }

    private fun authorizedBuilder(url: String): Request.Builder = Request.Builder()
        .url(url)
        .header("Api-Key", config.apiKey)
        .header("User-Agent", config.userAgent)
        .header("Accept", "application/json")
        .apply {
            config.authToken?.takeIf { it.isNotBlank() }?.let { header("Authorization", "Bearer $it") }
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
