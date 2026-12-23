package de.faserf.mediacore.sync

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

/**
 * Multi-provider typed client wrapping [MediaHubApi] for 100% native playback across
 * Spotify, YouTube Music, SoundCloud, Radio, and local/Jellyfin/Emby catalogs.
 * Never launches external third-party music applications.
 */
class MediaHubMultiProviderApi(
    private val api: MediaHubApi,
    private val sponsorBlockBaseUrl: String = DEFAULT_SPONSORBLOCK_BASE_URL,
) {
    suspend fun searchFiltered(
        query: String,
        limit: Int = 20,
        itemType: String = "",
        source: MusicSourceProvider = MusicSourceProvider.ALL,
    ): MediaHubSearchResult {
        val cleanQuery = query.trim()
        if (cleanQuery.isEmpty()) return MediaHubSearchResult(query = query)
        val params = mutableListOf(
            "q=${encode(cleanQuery)}",
            "limit=${limit.coerceIn(1, 100)}",
        )
        val cleanType = itemType.trim().lowercase()
        if (cleanType.isNotEmpty() && cleanType != "all") {
            params += "item_type=${encode(cleanType)}"
        }
        if (source != MusicSourceProvider.ALL) {
            params += "source=${encode(source.apiKey)}"
        }
        val res = api.get("/api/v1/search?${params.joinToString("&")}")
        if (!res.ok || res.body.isBlank()) return MediaHubSearchResult(query = cleanQuery)
        val parsed = MediaHubProviderParsers.parseSearchResult(res.body, fallbackQuery = cleanQuery)
        return if (source == MusicSourceProvider.ALL) {
            parsed
        } else {
            parsed.copy(items = parsed.filterByProvider(source))
        }
    }

    suspend fun fetchHomeShelves(): List<MediaHubShelf> {
        val primary = api.get("/api/v1/home")
        if (primary.ok && primary.body.isNotBlank()) {
            val shelves = MediaHubProviderParsers.parseShelves(primary.body)
            if (shelves.isNotEmpty()) return shelves
        }
        val fallback = api.get("/api/v1/library/home")
        if (!fallback.ok || fallback.body.isBlank()) return emptyList()
        return MediaHubProviderParsers.parseShelves(fallback.body)
    }

    suspend fun fetchLibrarySection(section: MediaHubLibrarySection): List<MediaHubShelf> =
        fetchLibrarySection(section.apiValue)

    suspend fun fetchLibrarySection(section: String = "overview"): List<MediaHubShelf> {
        val clean = section.trim().lowercase().ifEmpty { "overview" }
        val res = api.get("/api/v1/library?section=${encode(clean)}")
        if (!res.ok || res.body.isBlank()) return emptyList()
        return MediaHubProviderParsers.parseShelves(res.body)
    }

    suspend fun fetchRecentHistory(): MediaHubHistoryResult {
        val res = api.get("/api/v1/history/recent")
        if (!res.ok || res.body.isBlank()) return MediaHubHistoryResult()
        return MediaHubProviderParsers.parseHistory(res.body)
    }

    suspend fun fetchAiMoodRecommendations(mood: String = "", limit: Int = 12): List<MediaHubTrack> {
        val params = mutableListOf("limit=${limit.coerceIn(1, 50)}")
        if (mood.isNotBlank()) params += "mood=${encode(mood.trim())}"
        val res = api.get("/api/v1/ecosystem/music/recommendations?${params.joinToString("&")}")
        if (!res.ok || res.body.isBlank()) return emptyList()
        val root = runCatching { JSONObject(res.body) }.getOrNull() ?: return emptyList()
        return MediaHubProviderParsers.parseTrackArray(root.optJSONArray("tracks"))
            .ifEmpty { MediaHubProviderParsers.parseTrackArray(root.optJSONArray("items")) }
    }

    suspend fun generateAiPlaylist(
        mood: String = "",
        prompt: String = "",
        limit: Int = 12,
    ): MediaHubShelf? {
        val body = JSONObject()
            .put("mood", mood.trim())
            .put("prompt", prompt.trim())
            .put("limit", limit.coerceIn(1, 50))
        val res = api.post("/api/v1/ecosystem/music/ai-playlist", body)
        if (!res.ok || res.body.isBlank()) return null
        val root = runCatching { JSONObject(res.body) }.getOrNull() ?: return null
        val tracks = MediaHubProviderParsers.parseTrackArray(root.optJSONArray("tracks"))
            .ifEmpty { MediaHubProviderParsers.parseTrackArray(root.optJSONArray("items")) }
        if (tracks.isEmpty()) return null
        return MediaHubShelf(
            id = root.optString("id", "ai-playlist"),
            title = root.optString("title", "AI Mood Mix"),
            layout = "playlist",
            items = tracks,
        )
    }

    suspend fun resolveStreamUrl(
        trackId: String,
        provider: MusicSourceProvider = MusicSourceProvider.ALL,
        qualityKbps: Int = 320,
        title: String = "",
        artist: String = "",
        album: String = "",
        durationMs: Long = 0L,
        isrc: String = "",
    ): ResolvedStream? {
        val cleanId = trackId.trim()
        if (cleanId.isEmpty() && title.isBlank()) return null
        val payload = JSONObject()
            .put("id", cleanId)
            .put("uri", cleanId)
            .put("provider", provider.apiKey)
            .put("quality_kbps", qualityKbps.coerceIn(64, 1411))
        if (title.isNotBlank()) payload.put("title", title.trim())
        if (artist.isNotBlank()) payload.put("artist", artist.trim())
        if (album.isNotBlank()) payload.put("album", album.trim())
        if (durationMs > 0L) payload.put("duration_s", durationMs / 1000.0)
        if (isrc.isNotBlank()) payload.put("isrc", isrc.trim())

        val resolved = api.resolveStream(payload)
        if (resolved.ok && resolved.body.isNotBlank()) {
            parseResolvedStream(resolved.body, cleanId, provider, qualityKbps)?.let { return it }
        }

        val base = api.baseUrl()
        if (base.isBlank() || cleanId.isEmpty()) return null
        val directUrl = api.playbackStreamUrl(cleanId, source = provider.apiKey, qualityKbps = qualityKbps)
        return ResolvedStream(
            trackId = cleanId,
            provider = provider,
            url = directUrl,
            headers = api.authHeaders(),
            quality = "${qualityKbps.coerceIn(64, 1411)}k",
            bitrateKbps = qualityKbps.coerceIn(64, 1411),
            isProxied = true,
            isHls = false,
            mimeType = "audio/mpeg",
            proxyFallbackUrl = api.audioStreamUrl(cleanId),
        )
    }

    suspend fun fetchLyrics(
        title: String,
        artist: String,
        durationMs: Long = 0L,
        trackId: String = "",
    ): MediaHubLyrics? {
        val cleanTitle = title.trim()
        if (cleanTitle.isEmpty()) return null
        val payload = JSONObject()
            .put("title", cleanTitle)
            .put("artist", artist.trim())
        if (durationMs > 0L) {
            payload.put("duration_ms", durationMs)
            payload.put("duration_s", durationMs / 1000.0)
        }
        if (trackId.isNotBlank()) payload.put("track_id", trackId.trim())
        val res = api.resolveLyrics(payload)
        if (!res.ok || res.body.isBlank()) return null
        return MediaHubProviderParsers.parseLyrics(res.body, trackId = trackId)
    }

    suspend fun fetchLyricOffsetMs(trackId: String): Int {
        val clean = trackId.trim()
        if (clean.isEmpty()) return 0
        val res = api.get("/api/v1/lyrics/offset/${encode(clean)}")
        if (!res.ok || res.body.isBlank()) return 0
        return runCatching { JSONObject(res.body).optInt("offset_ms", 0) }.getOrDefault(0)
    }

    suspend fun saveLyricOffsetMs(trackId: String, offsetMs: Int): Int {
        val clean = trackId.trim()
        val clamped = offsetMs.coerceIn(-10_000, 10_000)
        if (clean.isEmpty()) return clamped
        val res = api.put("/api/v1/lyrics/offset/${encode(clean)}", JSONObject().put("offset_ms", clamped))
        if (!res.ok || res.body.isBlank()) return clamped
        return runCatching { JSONObject(res.body).optInt("offset_ms", clamped) }.getOrDefault(clamped)
    }

    suspend fun fetchSponsorSegments(
        videoId: String,
        categories: List<String> = DEFAULT_SKIP_CATEGORIES,
    ): List<SkipSegment> = withContext(Dispatchers.IO) {
        val cleanId = videoId.trim()
        if (cleanId.isEmpty() || sponsorBlockBaseUrl.isBlank()) return@withContext emptyList()
        val catJson = JSONArray(categories).toString()
        val url = "${sponsorBlockBaseUrl.trimEnd('/')}/api/skipSegments" +
            "?videoID=${encode(cleanId)}&categories=${encode(catJson)}"
        val req = Request.Builder().url(url).get().build()
        runCatching {
            api.http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use emptyList()
                val body = resp.body?.string().orEmpty()
                MediaHubProviderParsers.parseSponsorSegments(body)
            }
        }.getOrDefault(emptyList())
    }

    private fun parseResolvedStream(
        json: String,
        fallbackTrackId: String,
        fallbackProvider: MusicSourceProvider,
        fallbackKbps: Int,
    ): ResolvedStream? {
        val root = runCatching { JSONObject(json) }.getOrNull() ?: return null
        if (root.has("resolved") && !root.optBoolean("resolved", false)) return null
        val sourceObj = root.optJSONObject("source") ?: root
        val resultObj = sourceObj.optJSONObject("result") ?: sourceObj
        val streamUrl = resultObj.optString("url", "").trim()
        if (streamUrl.isEmpty()) return null

        val rawProvider = sourceObj.optString("extension_id", "")
            .ifBlank { resultObj.optString("provider", fallbackProvider.apiKey) }
        val provider = if (fallbackProvider != MusicSourceProvider.ALL) {
            fallbackProvider
        } else {
            MusicSourceProvider.fromRaw(rawProvider)
        }
        val headers = LinkedHashMap<String, String>()
        val base = api.baseUrl()
        val isMediaHubUrl = base.isNotBlank() && (streamUrl.startsWith(base, ignoreCase = true) || streamUrl.startsWith("/"))
        if (isMediaHubUrl) {
            headers.putAll(api.authHeaders())
        }
        headers.putAll(MediaHubProviderParsers.parseStringMap(resultObj.optJSONObject("headers")))
        val normalizedUrl = if (streamUrl.startsWith("/") && base.isNotBlank()) "$base$streamUrl" else streamUrl
        val isHls = normalizedUrl.contains(".m3u8", ignoreCase = true) ||
            normalizedUrl.contains("format=hls", ignoreCase = true)
        val proxyUrl = if (base.isNotBlank()) api.proxyStreamUrl(normalizedUrl) else ""
        val mime = resultObj.optString("mime_type", "").ifBlank {
            if (isHls) "application/x-mpegURL" else "audio/mpeg"
        }
        return ResolvedStream(
            trackId = fallbackTrackId,
            provider = provider,
            url = normalizedUrl,
            headers = headers,
            quality = resultObj.optString("quality", "${fallbackKbps}k").ifBlank { "${fallbackKbps}k" },
            bitrateKbps = resultObj.optInt("bitrate_kbps", fallbackKbps),
            isProxied = isMediaHubUrl && normalizedUrl.contains("/stream/proxy"),
            isHls = isHls,
            mimeType = mime,
            proxyFallbackUrl = proxyUrl,
        )
    }

    private fun encode(value: String): String = URLEncoder.encode(value, "UTF-8")

    companion object {
        const val DEFAULT_SPONSORBLOCK_BASE_URL = "https://sponsor.ajay.app"

        val DEFAULT_SKIP_CATEGORIES: List<String> = listOf(
            "sponsor",
            "selfpromo",
            "interaction",
            "intro",
            "outro",
            "preview",
            "music_offtopic",
            "filler",
        )
    }
}
