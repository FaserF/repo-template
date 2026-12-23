package de.faserf.mediacore.sync

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

data class ApiResult(val code: Int, val ok: Boolean, val body: String)

/**
 * Shared typed REST client for FaserF Media Hub v1 API endpoints.
 */
class MediaHubApi(
    private val baseUrlProvider: () -> String,
    private val tokenProvider: () -> String,
    val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build(),
) {
    private val jsonMedia = "application/json".toMediaType()
    private fun base(): String = baseUrlProvider().trim().trimEnd('/')

    private fun req(path: String): Request.Builder {
        val b = Request.Builder().url("${base()}$path")
        val token = tokenProvider().trim()
        if (token.isNotBlank()) b.header("Authorization", "Bearer $token")
        return b
    }

    suspend fun get(path: String): ApiResult = withContext(Dispatchers.IO) {
        if (base().isBlank()) return@withContext ApiResult(0, false, "")
        runCatching {
            http.newCall(req(path).get().build()).execute().use { r ->
                ApiResult(r.code, r.isSuccessful, r.body?.string().orEmpty())
            }
        }.getOrElse { ApiResult(0, false, it.message.orEmpty()) }
    }

    suspend fun post(path: String, json: JSONObject = JSONObject()): ApiResult = withContext(Dispatchers.IO) {
        if (base().isBlank()) return@withContext ApiResult(0, false, "")
        runCatching {
            http.newCall(req(path).post(json.toString().toRequestBody(jsonMedia)).build()).execute().use { r ->
                ApiResult(r.code, r.isSuccessful, r.body?.string().orEmpty())
            }
        }.getOrElse { ApiResult(0, false, it.message.orEmpty()) }
    }

    suspend fun put(path: String, json: JSONObject): ApiResult = withContext(Dispatchers.IO) {
        if (base().isBlank()) return@withContext ApiResult(0, false, "")
        runCatching {
            http.newCall(req(path).put(json.toString().toRequestBody(jsonMedia)).build()).execute().use { r ->
                ApiResult(r.code, r.isSuccessful, r.body?.string().orEmpty())
            }
        }.getOrElse { ApiResult(0, false, it.message.orEmpty()) }
    }

    suspend fun home(): ApiResult = get("/api/v1/home")
    suspend fun library(): ApiResult = get("/api/v1/library")
    suspend fun search(query: String): ApiResult = get("/api/v1/search?q=${URLEncoder.encode(query, "UTF-8")}")
    suspend fun playbackState(): ApiResult = get("/api/v1/playback/state")
    suspend fun playbackCommand(cmd: JSONObject): ApiResult = post("/api/v1/playback/command", cmd)
    suspend fun updateQueue(queue: JSONObject): ApiResult = post("/api/v1/user/queue", queue)
    suspend fun resolveLyrics(track: JSONObject): ApiResult = post("/api/v1/resolve/lyrics", track)
    suspend fun resolveStream(track: JSONObject): ApiResult = post("/api/v1/resolve/stream", track)
    suspend fun settings(): ApiResult = get("/api/v1/settings")
    suspend fun updateSettings(payload: JSONObject): ApiResult = put("/api/v1/settings", payload)
    suspend fun castDevices(): ApiResult = get("/api/v1/cast/devices")
    suspend fun castPlay(payload: JSONObject): ApiResult = post("/api/v1/cast/play", payload)
    suspend fun castHaPlay(payload: JSONObject): ApiResult = post("/api/v1/cast/ha-play", payload)
    suspend fun syncOutbox(payload: JSONObject): ApiResult = post("/api/v1/sync/outbox", payload)
    suspend fun extensions(): ApiResult = get("/api/v1/extensions")
    suspend fun toggleExtension(extId: String, enabled: Boolean): ApiResult =
        post("/api/v1/extensions/${URLEncoder.encode(extId, "UTF-8")}/toggle", JSONObject().put("enabled", enabled))
    suspend fun updateAllExtensions(): ApiResult = post("/api/v1/extensions/update-all")
    suspend fun extensionBundleManifest(): ApiResult = get("/api/v1/extensions/bundle-manifest")
    suspend fun togetherRooms(): ApiResult = get("/api/v1/together/rooms")
    suspend fun createTogetherRoom(name: String): ApiResult =
        post("/api/v1/together/rooms", JSONObject().put("name", name))
    suspend fun joinTogetherRoom(roomId: String): ApiResult =
        post("/api/v1/together/rooms/${URLEncoder.encode(roomId, "UTF-8")}/join")
    suspend fun toggleLike(trackId: String, liked: Boolean): ApiResult =
        post("/api/v1/user/like", JSONObject().put("track_id", trackId).put("liked", liked))
    fun baseUrl(): String = base()

    fun authHeaders(): Map<String, String> {
        val token = tokenProvider().trim()
        return if (token.isNotBlank()) mapOf("Authorization" to "Bearer $token") else emptyMap()
    }

    fun audioStreamUrl(trackId: String): String =
        "${base()}/api/v1/audio/stream?track_id=${URLEncoder.encode(trackId, "UTF-8").replace("+", "%20")}"

    fun playbackStreamUrl(trackId: String, source: String = "", qualityKbps: Int = 320): String {
        val params = mutableListOf(
            "track_id=${URLEncoder.encode(trackId, "UTF-8").replace("+", "%20")}",
            "quality_kbps=${qualityKbps.coerceIn(64, 1411)}",
        )
        val cleanSource = source.trim().lowercase()
        if (cleanSource.isNotEmpty() && cleanSource != "all") {
            params += "source=${URLEncoder.encode(cleanSource, "UTF-8")}"
        }
        return "${base()}/api/v1/playback/stream?${params.joinToString("&")}"
    }

    fun proxyStreamUrl(upstreamUrl: String): String =
        "${base()}/api/v1/stream/proxy?url=${URLEncoder.encode(upstreamUrl, "UTF-8")}"
    suspend fun ecosystemBootstrap(): ApiResult = get("/api/v1/ecosystem/bootstrap")
    suspend fun jellyfinContinueWatching(): ApiResult = get("/api/v1/ecosystem/jellyfin/continue-watching")
    suspend fun iptvChannels(): ApiResult = get("/api/v1/ecosystem/iptv/channels")
    suspend fun seerrDiscover(kind: String = "trending"): ApiResult =
        get("/api/v1/ecosystem/seerr/discover?kind=${URLEncoder.encode(kind, "UTF-8")}")
    suspend fun seerrRequest(mediaType: String, mediaId: Int): ApiResult =
        post("/api/v1/ecosystem/seerr/request", JSONObject().put("media_type", mediaType).put("media_id", mediaId))
}
