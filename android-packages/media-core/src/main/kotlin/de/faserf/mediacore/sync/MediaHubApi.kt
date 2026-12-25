// SPDX-License-Identifier: MIT
package de.faserf.mediacore.sync

import de.faserf.ecosystem.http.FaserfHttpPool
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

data class ApiResult(val code: Int, val ok: Boolean, val body: String)

/**
 * Shared typed REST client for FaserF Media Hub v1 API endpoints.
 */
class MediaHubApi(
    private val baseUrlProvider: () -> String,
    private val tokenProvider: () -> String,
    val http: OkHttpClient = FaserfHttpPool.client(connectTimeoutMs = 8_000, readTimeoutMs = 15_000),
) {
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()
    private fun base(): String = baseUrlProvider().trim().trimEnd('/')

    private fun encodeQuery(value: String): String =
        URLEncoder.encode(value, "UTF-8").replace("+", "%20")

    private fun req(path: String): Request.Builder = authorizedRequestBuilder("${base()}$path")

    private suspend fun execute(request: Request): ApiResult = withContext(Dispatchers.IO) {
        if (base().isBlank()) return@withContext ApiResult(0, false, "")
        runCatching {
            http.newCall(request).execute().use { r ->
                ApiResult(r.code, r.isSuccessful, r.body?.string().orEmpty())
            }
        }.getOrElse { ApiResult(0, false, it.message.orEmpty()) }
    }

    fun authHeaderValue(): String? = tokenProvider().trim().takeIf { it.isNotEmpty() }?.let { "Bearer $it" }

    fun authHeaders(extra: Map<String, String> = emptyMap()): Map<String, String> {
        val out = LinkedHashMap<String, String>(extra.size + 1)
        out.putAll(extra)
        authHeaderValue()?.let { out["Authorization"] = it }
        return out
    }

    fun isOwnOrigin(url: String): Boolean {
        val baseUrl = base().toHttpUrlOrNull() ?: return false
        val target = url.trim().toHttpUrlOrNull() ?: return false
        return baseUrl.scheme.equals(target.scheme, ignoreCase = true) &&
            baseUrl.host.equals(target.host, ignoreCase = true) &&
            baseUrl.port == target.port
    }

    fun headersForStreamUrl(url: String, extra: Map<String, String> = emptyMap()): Map<String, String> =
        if (isOwnOrigin(url)) authHeaders(extra) else extra.toMap()

    fun authorizedRequestBuilder(url: String, extraHeaders: Map<String, String> = emptyMap()): Request.Builder {
        val b = Request.Builder().url(url)
        extraHeaders.forEach { (k, v) -> b.header(k, v) }
        authHeaderValue()?.let { b.header("Authorization", it) }
        return b
    }

    suspend fun get(path: String): ApiResult =
        if (base().isBlank()) ApiResult(0, false, "") else execute(req(path).get().build())

    suspend fun post(path: String, json: JSONObject = JSONObject()): ApiResult =
        if (base().isBlank()) ApiResult(0, false, "")
        else execute(req(path).post(json.toString().toRequestBody(jsonMedia)).build())

    suspend fun post(path: String, jsonArray: JSONArray): ApiResult =
        if (base().isBlank()) ApiResult(0, false, "")
        else execute(req(path).post(jsonArray.toString().toRequestBody(jsonMedia)).build())

    suspend fun put(path: String, json: JSONObject): ApiResult =
        if (base().isBlank()) ApiResult(0, false, "")
        else execute(req(path).put(json.toString().toRequestBody(jsonMedia)).build())

    suspend fun delete(path: String): ApiResult =
        if (base().isBlank()) ApiResult(0, false, "") else execute(req(path).delete().build())

    suspend fun home(): ApiResult = get("/api/v1/home")
    suspend fun library(): ApiResult = get("/api/v1/library")
    suspend fun search(query: String): ApiResult = get("/api/v1/search?q=${encodeQuery(query)}")
    suspend fun playbackState(): ApiResult = get("/api/v1/playback/state")
    suspend fun playbackCommand(cmd: JSONObject): ApiResult = post("/api/v1/playback/command", cmd)

    /** Replace the user's server-side playback queue with a top-level JSON array of track objects. */
    suspend fun updateQueue(items: JSONArray): ApiResult = post("/api/v1/user/queue", items)

    suspend fun updateQueue(items: List<JSONObject>): ApiResult =
        updateQueue(JSONArray().apply { items.forEach(::put) })

    suspend fun resolveLyrics(track: JSONObject): ApiResult = post("/api/v1/resolve/lyrics", track)
    suspend fun resolveStream(track: JSONObject): ApiResult = post("/api/v1/resolve/stream", track)
    suspend fun resolveDownload(track: JSONObject): ApiResult = post("/api/v1/resolve/download", track)
    suspend fun settings(): ApiResult = get("/api/v1/settings")
    suspend fun updateSettings(payload: JSONObject): ApiResult = put("/api/v1/settings", payload)
    suspend fun castDevices(): ApiResult = get("/api/v1/cast/devices")
    suspend fun castPlay(payload: JSONObject): ApiResult = post("/api/v1/cast/play", payload)
    suspend fun castHaPlay(payload: JSONObject): ApiResult = post("/api/v1/cast/ha-play", payload)
    suspend fun syncOutbox(payload: JSONObject): ApiResult = post("/api/v1/sync/outbox", payload)
    suspend fun extensions(): ApiResult = get("/api/v1/extensions")
    suspend fun toggleExtension(extId: String, enabled: Boolean): ApiResult =
        post("/api/v1/extensions/${encodeQuery(extId)}/toggle", JSONObject().put("enabled", enabled))
    suspend fun updateAllExtensions(): ApiResult = post("/api/v1/extensions/update-all")
    suspend fun extensionBundleManifest(): ApiResult = get("/api/v1/extensions/bundle-manifest")
    suspend fun togetherRooms(): ApiResult = get("/api/v1/together/rooms")
    suspend fun createTogetherRoom(name: String): ApiResult =
        post("/api/v1/together/rooms", JSONObject().put("name", name))
    suspend fun joinTogetherRoom(roomId: String): ApiResult =
        post("/api/v1/together/rooms/${encodeQuery(roomId)}/join")

    /**
     * Toggle like state for a track payload via `/api/v1/user/like?liked=<bool>`.
     */
    suspend fun toggleLike(track: JSONObject, liked: Boolean = true): ApiResult =
        post("/api/v1/user/like?liked=$liked", track)

    suspend fun toggleLike(
        trackId: String,
        liked: Boolean = true,
        title: String = "",
        artist: String = "",
        artworkUrl: String = "",
        durationSec: Double = 0.0,
        isrc: String = "",
    ): ApiResult {
        val body = JSONObject()
            .put("id", trackId.trim())
            .put("track_id", trackId.trim())
        if (title.isNotBlank()) body.put("title", title.trim())
        if (artist.isNotBlank()) body.put("artist", artist.trim())
        if (artworkUrl.isNotBlank()) body.put("artwork", artworkUrl.trim())
        if (durationSec > 0.0) body.put("duration_s", durationSec)
        if (isrc.isNotBlank()) body.put("isrc", isrc.trim())
        return toggleLike(body, liked)
    }

    suspend fun removeLike(trackId: String = "", title: String = "", artist: String = ""): ApiResult {
        val params = mutableListOf<String>()
        if (trackId.isNotBlank()) params += "track_id=${encodeQuery(trackId.trim())}"
        if (title.isNotBlank()) params += "title=${encodeQuery(title.trim())}"
        if (artist.isNotBlank()) params += "artist=${encodeQuery(artist.trim())}"
        val suffix = if (params.isEmpty()) "" else "?${params.joinToString("&")}"
        return delete("/api/v1/user/like$suffix")
    }

    /** Convenience wrapper merging arbitrary track metadata with `id`, `track_id`, and `liked`. */
    suspend fun likeTrack(
        trackId: String,
        liked: Boolean = true,
        trackMeta: JSONObject = JSONObject(),
    ): ApiResult {
        val body = JSONObject(trackMeta.toString())
            .put("id", trackId.trim())
            .put("track_id", trackId.trim())
            .put("liked", liked)
        return toggleLike(body, liked)
    }

    suspend fun likedTracks(): ApiResult = get("/api/v1/user/likes")

    suspend fun translateLyrics(lines: List<String>, targetLang: String): ApiResult =
        post(
            "/api/v1/lyrics/translate",
            JSONObject()
                .put("lines", JSONArray(lines))
                .put("target_lang", targetLang.trim()),
        )

    suspend fun songMeaning(title: String, artist: String): ApiResult =
        get("/api/v1/lyrics/meaning?title=${encodeQuery(title.trim())}&artist=${encodeQuery(artist.trim())}")

    suspend fun listenBrainzScrobble(payload: JSONObject): ApiResult =
        post("/api/v1/scrobble/listenbrainz", payload)

    suspend fun aiDjIntro(payload: JSONObject): ApiResult =
        post("/api/v1/ai-dj/intro", payload)

    fun baseUrl(): String = base()

    fun audioStreamUrl(trackId: String, format: String = ""): String {
        val params = mutableListOf("track_id=${encodeQuery(trackId.trim())}")
        val cleanFmt = format.trim().lowercase()
        if (cleanFmt.isNotEmpty()) params += "fmt=${encodeQuery(cleanFmt)}"
        return "${base()}/api/v1/audio/stream?${params.joinToString("&")}"
    }

    fun playbackStreamUrl(trackId: String, provider: String = "", bitrate: Int = 320): String {
        val params = mutableListOf("track_id=${encodeQuery(trackId.trim())}")
        val cleanProvider = provider.trim().lowercase()
        if (cleanProvider.isNotEmpty() && cleanProvider != "all") {
            params += "provider=${encodeQuery(cleanProvider)}"
        }
        params += "bitrate=${bitrate.coerceIn(64, 1411)}"
        return "${base()}/api/v1/playback/stream?${params.joinToString("&")}"
    }

    /** Convenience alias building a playback stream URL from a track JSON object. */
    fun playbackStreamUrl(track: JSONObject, provider: String = "", bitrate: Int = 320): String {
        val id = track.optString("id").ifBlank { track.optString("track_id") }
        val resolvedProvider = provider.ifBlank { track.optString("provider").ifBlank { track.optString("source") } }
        return playbackStreamUrl(id, resolvedProvider, bitrate)
    }

    fun proxyStreamUrl(upstreamUrl: String): String =
        "${base()}/api/v1/stream/proxy?url=${encodeQuery(upstreamUrl)}"

    suspend fun ecosystemBootstrap(): ApiResult = get("/api/v1/ecosystem/bootstrap")
    suspend fun jellyfinContinueWatching(): ApiResult = get("/api/v1/ecosystem/jellyfin/continue-watching")
    suspend fun iptvChannels(): ApiResult = get("/api/v1/ecosystem/iptv/channels")
    suspend fun seerrDiscover(kind: String = "trending"): ApiResult =
        get("/api/v1/ecosystem/seerr/discover?kind=${encodeQuery(kind)}")
    suspend fun seerrRequest(mediaType: String, mediaId: Int): ApiResult =
        post("/api/v1/ecosystem/seerr/request", JSONObject().put("media_type", mediaType).put("media_id", mediaId))
}
