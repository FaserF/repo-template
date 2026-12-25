// SPDX-License-Identifier: MIT
package de.faserf.shorts

import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

/** Result of a companion server `/api/v1/shorts/resolve` request. */
data class CompanionShortResolveResult(
    val playbackMode: ShortPlaybackMode,
    val streamUrl: String = "",
    val headers: Map<String, String> = emptyMap(),
    val title: String = "",
    val creatorName: String = "",
    val creatorId: String = "",
    val thumbnailUrl: String = "",
    val durationSec: Int = 0,
    val audioTrackTitle: String = "",
    val hashtags: List<String> = emptyList(),
    val reason: String = "",
)

/** Response from the PG18 `pgvector` ranking endpoint. */
data class RemoteVectorRankResponse(
    val scoresByItemKey: Map<String, Float> = emptyMap(),
    val suggestedSeeds: List<String> = emptyList(),
)

/**
 * Optional client connecting the Shorts app to:
 * 1. Self-hosted PG18 `pgvector` personalization & wellbeing sync endpoints on Hermes Hub.
 * 2. Companion yt-dlp resolver endpoints on Media Hub / HA add-on.
 * Falls back cleanly to 100% on-device operation when unconfigured or unreachable.
 */
class ShortsRemoteVectorClient(
    private val httpClient: OkHttpClient = defaultHttpClient,
) {
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    suspend fun sendSignal(
        hubBaseUrl: String,
        token: String,
        profileId: String,
        event: ShortEngagementEvent,
        deltaWeight: Float,
    ): Boolean = withContext(Dispatchers.IO) {
        val base = cleanBase(hubBaseUrl) ?: return@withContext false
        val body = JSONObject().apply {
            put("profile_id", profileId)
            put("item_key", event.item.itemKey)
            put("provider", event.item.provider.id)
            put("creator_id", event.item.creatorId)
            put("creator_name", event.item.creatorName)
            put("title", event.item.title)
            put("description", event.item.description.take(240))
            put("hashtags", JSONArray(event.item.hashtags))
            put("signal_weight", deltaWeight.toDouble())
            put("blocked_topic", event.blockedTopic ?: "")
            put("blocked_creator", event.blockedCreator)
            put("watch_duration_ms", event.watchDurationMs)
        }.toString()
        postJson("$base/api/v1/shorts/vector/signal", token, body) != null
    }

    suspend fun rankCandidates(
        hubBaseUrl: String,
        token: String,
        profileId: String,
        items: List<ShortItem>,
    ): RemoteVectorRankResponse? = withContext(Dispatchers.IO) {
        val base = cleanBase(hubBaseUrl) ?: return@withContext null
        if (items.isEmpty()) return@withContext RemoteVectorRankResponse()
        val arr = JSONArray().apply {
            items.take(60).forEach { item ->
                put(JSONObject().apply {
                    put("item_key", item.itemKey)
                    put("provider", item.provider.id)
                    put("creator_id", item.creatorId)
                    put("title", item.title)
                    put("hashtags", JSONArray(item.hashtags))
                })
            }
        }
        val body = JSONObject().apply {
            put("profile_id", profileId)
            put("candidates", arr)
        }.toString()
        val resp = postJson("$base/api/v1/shorts/vector/rank", token, body) ?: return@withContext null
        val scoresObj = resp.optJSONObject("scores") ?: JSONObject()
        val scores = buildMap {
            val keys = scoresObj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                put(k, scoresObj.optDouble(k, 0.0).toFloat())
            }
        }
        val seedsArr = resp.optJSONArray("suggested_seeds") ?: JSONArray()
        val seeds = (0 until seedsArr.length()).mapNotNull { seedsArr.optString(it).takeIf { s -> s.isNotBlank() } }
        RemoteVectorRankResponse(scoresByItemKey = scores, suggestedSeeds = seeds)
    }

    suspend fun syncWellbeingState(
        hubBaseUrl: String,
        token: String,
        profileId: String,
        policyJson: String,
        usageJson: String,
    ): JSONObject? = withContext(Dispatchers.IO) {
        val base = cleanBase(hubBaseUrl) ?: return@withContext null
        val body = JSONObject().apply {
            put("profile_id", profileId)
            put("policy", runCatching { JSONObject(policyJson) }.getOrElse { JSONObject() })
            put("usage", runCatching { JSONObject(usageJson) }.getOrElse { JSONObject() })
        }.toString()
        postJson("$base/api/v1/shorts/wellbeing/sync", token, body)
    }

    suspend fun resolveViaCompanion(
        mediaHubBaseUrl: String,
        token: String,
        url: String,
        cookieHeader: String = "",
    ): CompanionShortResolveResult? = withContext(Dispatchers.IO) {
        val base = cleanBase(mediaHubBaseUrl) ?: return@withContext null
        val body = JSONObject().apply {
            put("url", url)
            if (cookieHeader.isNotBlank()) put("cookie_header", cookieHeader)
        }.toString()
        val resp = postJson("$base/api/v1/shorts/resolve", token, body) ?: return@withContext null
        val mode = when (resp.optString("playback_mode").lowercase()) {
            "native_media3" -> ShortPlaybackMode.NATIVE_MEDIA3
            "auth_required" -> ShortPlaybackMode.AUTH_REQUIRED
            else -> ShortPlaybackMode.EMBEDDED_WEBVIEW
        }
        val headersObj = resp.optJSONObject("headers") ?: JSONObject()
        val headers = buildMap {
            val keys = headersObj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                put(k, headersObj.optString(k))
            }
        }
        val tagsArr = resp.optJSONArray("hashtags") ?: JSONArray()
        val tags = (0 until tagsArr.length()).mapNotNull { tagsArr.optString(it).takeIf { s -> s.isNotBlank() } }
        CompanionShortResolveResult(
            playbackMode = mode,
            streamUrl = resp.optString("stream_url"),
            headers = headers,
            title = resp.optString("title"),
            creatorName = resp.optString("creator_name"),
            creatorId = resp.optString("creator_id"),
            thumbnailUrl = resp.optString("thumbnail_url"),
            durationSec = resp.optInt("duration_sec", 0),
            audioTrackTitle = resp.optString("audio_track_title"),
            hashtags = tags,
            reason = resp.optString("reason"),
        )
    }

    private fun postJson(url: String, token: String, body: String): JSONObject? = runCatching {
        val req = Request.Builder()
            .url(url)
            .apply { if (token.isNotBlank()) header("Authorization", "Bearer $token") }
            .post(body.toRequestBody(jsonMediaType))
            .build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@use null
            JSONObject(resp.body?.string().orEmpty())
        }
    }.getOrNull()

    private fun cleanBase(raw: String): String? =
        raw.trim().trimEnd('/').takeIf { it.startsWith("http://") || it.startsWith("https://") }

    companion object {
        val defaultHttpClient: OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(2000, TimeUnit.MILLISECONDS)
            .readTimeout(6000, TimeUnit.MILLISECONDS)
            .writeTimeout(2500, TimeUnit.MILLISECONDS)
            .build()
    }
}
