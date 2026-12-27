// SPDX-License-Identifier: MIT
package de.faserf.recommendation

import de.faserf.network.FaserfHttpPool
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException

/**
 * Per-user Jellyfin StreamHub newsletter preferences synced with `/StreamHub/Newsletter/Me`.
 */
data class NewsletterUserPreferencesDto(
    val enabled: Boolean = true,
    val includeWatchedOrInProgress: Boolean = false,
    val includeAnime: Boolean? = null,
    val contentScope: String = "all",
    val frequency: String = "weekly",
    val language: String? = null,
    val emailOverride: String? = null,
)

/**
 * Pure-JVM OkHttp client for reading and updating per-user StreamHub newsletter preferences.
 */
class StreamHubNewsletterPreferencesClient(
    private val httpClient: OkHttpClient = FaserfHttpPool.baseClient,
) {
    suspend fun getMyPreferences(
        baseUrl: String,
        apiToken: String,
    ): Result<NewsletterUserPreferencesDto> = withContext(Dispatchers.IO) {
        runCatching {
            val endpoint = "${baseUrl.trim().trimEnd('/')}/StreamHub/Newsletter/Me".toHttpUrlOrNull()
                ?: throw IllegalArgumentException("Invalid StreamHub base URL")
            val cleanToken = apiToken.trim()
            val req = Request.Builder()
                .url(endpoint)
                .header("X-Emby-Token", cleanToken)
                .header(
                    "Authorization",
                    "MediaBrowser Client=\"Cevlon\", Device=\"Cevlon\", DeviceId=\"cevlon-streamhub\", Version=\"1.0\", Token=\"$cleanToken\"",
                )
                .get()
                .build()
            httpClient.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw IOException("StreamHub newsletter preferences GET failed with HTTP ${resp.code}")
                }
                parsePreferences(body)
            }
        }
    }

    suspend fun updateMyPreferences(
        baseUrl: String,
        apiToken: String,
        prefs: NewsletterUserPreferencesDto,
    ): Result<NewsletterUserPreferencesDto> = withContext(Dispatchers.IO) {
        runCatching {
            val endpoint = "${baseUrl.trim().trimEnd('/')}/StreamHub/Newsletter/Me".toHttpUrlOrNull()
                ?: throw IllegalArgumentException("Invalid StreamHub base URL")
            val payload = JSONObject().apply {
                put("enabled", prefs.enabled)
                put("includeWatchedOrInProgress", prefs.includeWatchedOrInProgress)
                if (prefs.includeAnime != null) put("includeAnime", prefs.includeAnime) else put("includeAnime", JSONObject.NULL)
                put("contentScope", prefs.contentScope.ifBlank { "all" })
                put("frequency", prefs.frequency.ifBlank { "weekly" })
                if (!prefs.language.isNullOrBlank()) put("language", prefs.language.trim()) else put("language", JSONObject.NULL)
                if (!prefs.emailOverride.isNullOrBlank()) put("emailOverride", prefs.emailOverride.trim()) else put("emailOverride", JSONObject.NULL)
            }
            val cleanToken = apiToken.trim()
            val req = Request.Builder()
                .url(endpoint)
                .header("X-Emby-Token", cleanToken)
                .header(
                    "Authorization",
                    "MediaBrowser Client=\"Cevlon\", Device=\"Cevlon\", DeviceId=\"cevlon-streamhub\", Version=\"1.0\", Token=\"$cleanToken\"",
                )
                .put(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
                .build()
            httpClient.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw IOException("StreamHub newsletter preferences PUT failed with HTTP ${resp.code}")
                }
                if (body.isBlank()) prefs else parsePreferences(body)
            }
        }
    }

    internal fun parsePreferences(json: String): NewsletterUserPreferencesDto {
        val root = JSONObject(json)
        val obj = root.optJSONObject("preferences") ?: root
        val includeAnime = when {
            !obj.has("includeAnime") || obj.isNull("includeAnime") -> null
            else -> obj.optBoolean("includeAnime")
        }
        return NewsletterUserPreferencesDto(
            enabled = obj.optBoolean("enabled", true),
            includeWatchedOrInProgress = obj.optBoolean("includeWatchedOrInProgress", false),
            includeAnime = includeAnime,
            contentScope = obj.optString("contentScope", "all").ifBlank { "all" },
            frequency = obj.optString("frequency", "weekly").ifBlank { "weekly" },
            language = obj.optString("language", "").takeIf { it.isNotBlank() && it != "null" },
            emailOverride = obj.optString("emailOverride", "").takeIf { it.isNotBlank() && it != "null" },
        )
    }

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}
