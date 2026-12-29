// SPDX-License-Identifier: MIT
package de.faserf.mediacore.resolvers

import de.faserf.ecosystem.http.FaserfHttpPool
import de.faserf.mediacore.sync.PlaybackTrack
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

/**
 * Pure-JVM on-device YouTube Music InnerTube & Spotify oEmbed client enabling
 * zero-Spotify-app playback even when Media Hub is unreachable or unconfigured.
 */
class InnerTubeAudioClient(
    private val http: OkHttpClient = FaserfHttpPool.client(connectTimeoutMs = 8_000, readTimeoutMs = 15_000),
) {
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()
    private val spotifyIdRegex = Regex("""(?:spotify:track:|open\.spotify\.com/(?:intl-[a-z]{2}/)?track/)([A-Za-z0-9]{22})""")
    private val ytIdRegex = Regex("""^[A-Za-z0-9_-]{11}$""")

    data class AudioStreamResult(
        val videoId: String,
        val url: String,
        val mimeType: String,
        val bitrateBps: Int,
        val headers: Map<String, String>,
        val title: String = "",
        val artist: String = "",
        val artworkUrl: String = "",
        val durationMs: Long = 0L,
    )

    fun extractSpotifyTrackId(raw: String, allowBare: Boolean = false): String {
        val clean = raw.trim()
        spotifyIdRegex.find(clean)?.groupValues?.getOrNull(1)?.let { return it }
        if (allowBare && clean.matches(Regex("""^[A-Za-z0-9]{22}$"""))) return clean
        return ""
    }

    /** Enriches a Spotify track reference via zero-auth Spotify oEmbed when title/artist are missing. */
    suspend fun normalizeSpotifyTrack(track: PlaybackTrack): PlaybackTrack = withContext(Dispatchers.IO) {
        if (track.title.isNotBlank() && track.artist.isNotBlank()) return@withContext track
        val allowBare = track.source.equals("spotify", ignoreCase = true)
        val spId = extractSpotifyTrackId(track.uri, allowBare)
            .ifBlank { extractSpotifyTrackId(track.id, allowBare) }
        if (spId.isBlank()) return@withContext track
        val encoded = URLEncoder.encode("https://open.spotify.com/track/$spId", "UTF-8")
        val req = Request.Builder()
            .url("https://open.spotify.com/oembed?url=$encoded")
            .header("User-Agent", WEB_UA)
            .get()
            .build()
        runCatching {
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use track
                val obj = JSONObject(resp.body?.string().orEmpty())
                val rawTitle = obj.optString("title").trim()
                var author = obj.optString("author_name").trim()
                val thumb = obj.optString("thumbnail_url").trim()
                if (author.isBlank()) {
                    author = fetchSpotifyEmbedArtist(spId)
                }
                track.copy(
                    title = track.title.ifBlank { rawTitle },
                    artist = track.artist.ifBlank { author },
                    artworkUrl = track.artworkUrl.ifBlank { thumb },
                )
            }
        }.getOrDefault(track)
    }

    private fun fetchSpotifyEmbedArtist(spId: String): String {
        val req = Request.Builder()
            .url("https://open.spotify.com/embed/track/$spId")
            .header("User-Agent", WEB_UA)
            .get()
            .build()
        return runCatching {
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use ""
                val html = resp.body?.string().orEmpty()
                val m = NEXT_DATA_RE.find(html) ?: return@use ""
                val entity = JSONObject(m.groupValues[1])
                    .optJSONObject("props")?.optJSONObject("pageProps")?.optJSONObject("state")
                    ?.optJSONObject("data")?.optJSONObject("entity") ?: return@use ""
                val artists = entity.optJSONArray("artists")
                if (artists != null && artists.length() > 0) {
                    (0 until artists.length()).mapNotNull { i ->
                        artists.optJSONObject(i)?.optString("name")?.trim()?.takeIf { it.isNotEmpty() }
                    }.joinToString(", ")
                } else {
                    entity.optString("subtitle").replace('\u00A0', ' ').trim()
                }
            }
        }.getOrDefault("")
    }

    /** Searches YouTube Music InnerTube (`WEB_REMIX`) for song tracks. */
    suspend fun searchSongs(query: String, limit: Int = 15): List<PlaybackTrack> = withContext(Dispatchers.IO) {
        val clean = query.trim()
        if (clean.isEmpty()) return@withContext emptyList()
        val body = JSONObject().apply {
            put("context", webRemixContext())
            put("query", clean)
            put("params", "EgWKAQIIAWoMEAMQBBAJEAoQBRAREBU=") // Songs filter
        }
        val req = Request.Builder()
            .url("$YTM_BASE/youtubei/v1/search?prettyPrint=false")
            .header("User-Agent", WEB_UA)
            .header("Origin", YTM_BASE)
            .header("Referer", "$YTM_BASE/")
            .post(body.toString().toRequestBody(jsonMedia))
            .build()
        runCatching {
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use emptyList()
                parseSearchSongs(resp.body?.string().orEmpty(), limit)
            }
        }.getOrDefault(emptyList())
    }

    private val cachedVisitorData = java.util.concurrent.ConcurrentHashMap<String, Pair<String, Long>>()

    private fun buildClientObject(clientName: String, clientVersion: String, visitorData: String? = null): JSONObject =
        JSONObject().apply {
            put("clientName", clientName)
            put("clientVersion", clientVersion)
            put("hl", "en")
            put("gl", "US")
            if (!visitorData.isNullOrBlank()) put("visitorData", visitorData)
            when (clientName) {
                "VISIONOS" -> {
                    put("deviceMake", "Apple")
                    put("deviceModel", "RealityDevice17,1")
                    put("osName", "visionOS")
                    put("osVersion", "2.3.1.22N900")
                    put("platform", "MOBILE")
                }
                "ANDROID_VR" -> {
                    put("deviceMake", "Oculus")
                    put("deviceModel", "Quest 3")
                    put("osName", "Android")
                    put("osVersion", "12L")
                    put("platform", "MOBILE")
                    put("androidSdkVersion", 32)
                }
                "IOS" -> {
                    put("deviceMake", "Apple")
                    put("deviceModel", "iPhone16,2")
                    put("osName", "iPhone")
                    put("osVersion", "18.3.1.22D72")
                }
                else -> {
                    put("androidSdkVersion", 34)
                    put("osName", "Android")
                    put("osVersion", "14")
                }
            }
        }

    private fun fetchVisitorData(clientName: String = "VISIONOS", clientVersion: String = "1.02", userAgent: String = VISIONOS_UA): String? {
        val now = System.currentTimeMillis()
        cachedVisitorData[clientName]?.let { (v, exp) -> if (now < exp) return v }
        val payload = JSONObject().put("context", JSONObject().put("client", buildClientObject(clientName, clientVersion)))
        val req = Request.Builder()
            .url("$GOOGLEAPIS_YT_BASE/visitor_id?prettyPrint=false")
            .header("User-Agent", userAgent)
            .header("X-Goog-Api-Format-Version", "2")
            .post(payload.toString().toRequestBody(jsonMedia))
            .build()
        val fetched = runCatching {
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                JSONObject(resp.body?.string().orEmpty())
                    .optJSONObject("responseContext")
                    ?.optString("visitorData")
                    ?.takeIf { it.isNotBlank() }
            }
        }.getOrNull()
        if (fetched != null) cachedVisitorData[clientName] = fetched to (now + 30L * 60_000L)
        return fetched
    }

    private fun randomNonce(length: Int): String {
        val chars = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789"
        return buildString(length) { repeat(length) { append(chars.random()) } }
    }

    private fun stripProviderPrefix(raw: String): String =
        raw.trim().replace(PROVIDER_PREFIX_RE, "")

    /**
     * Resolves a direct audio stream URL for a YouTube videoId (or artist+title query).
     * Uses `youtubei.googleapis.com` with `VISIONOS` 1.02 first (highest unauthenticated reliability),
     * then `ANDROID_VR` 1.60.19, then `IOS`.
     */
    suspend fun resolveAudioStream(
        videoIdOrQuery: String,
        artist: String = "",
        title: String = "",
        targetDurationMs: Long = 0L,
    ): AudioStreamResult? = withContext(Dispatchers.IO) {
        val directId = stripProviderPrefix(videoIdOrQuery).takeIf { ytIdRegex.matches(it) }
        val vid = directId ?: run {
            val q = listOf(artist, title).filter { it.isNotBlank() }.joinToString(" ").ifBlank { stripProviderPrefix(videoIdOrQuery) }
            if (q.isBlank()) return@withContext null
            val candidates = searchSongs(q, limit = 8)
            pickBestCandidate(candidates, title, artist, targetDurationMs)?.id
                ?.takeIf { ytIdRegex.matches(it) } ?: return@withContext null
        }
        val visionVisitor = fetchVisitorData("VISIONOS", "1.02", VISIONOS_UA)
        resolvePlayerStream(vid, clientName = "VISIONOS", clientVersion = "1.02", userAgent = VISIONOS_UA, visitorData = visionVisitor)
            ?: resolvePlayerStream(vid, clientName = "ANDROID_VR", clientVersion = "1.60.19", userAgent = ANDROID_VR_UA, visitorData = fetchVisitorData("ANDROID_VR", "1.60.19", ANDROID_VR_UA))
            ?: resolvePlayerStream(vid, clientName = "IOS", clientVersion = "20.10.4", userAgent = IOS_UA, visitorData = fetchVisitorData("IOS", "20.10.4", IOS_UA))
    }

    internal fun pickBestCandidate(
        candidates: List<PlaybackTrack>,
        targetTitle: String,
        targetArtist: String,
        targetDurationMs: Long,
    ): PlaybackTrack? {
        if (candidates.isEmpty()) return null
        if (targetTitle.isBlank()) return candidates.first()
        val targetSec = targetDurationMs.takeIf { it > 0L }?.let { it / 1000.0 }
        val scored = candidates.mapNotNull { cand ->
            val candSec = cand.durationMs.takeIf { it > 0L }?.let { it / 1000.0 }
            val verdict = FuzzyTitleMatcher.evaluate(
                targetTitle = targetTitle,
                targetArtist = targetArtist,
                targetDurationSec = targetSec,
                candidateTitle = cand.title,
                candidateArtist = cand.artist,
                candidateDurationSec = candSec,
            )
            if (verdict.accepted) cand to (verdict.titleScore + verdict.artistScore) else null
        }
        return scored.maxByOrNull { it.second }?.first ?: candidates.firstOrNull { cand ->
            targetSec == null || cand.durationMs <= 0L || kotlin.math.abs(targetSec - cand.durationMs / 1000.0) <= 15.0
        }
    }

    private fun resolvePlayerStream(
        videoId: String,
        clientName: String,
        clientVersion: String,
        userAgent: String,
        visitorData: String? = null,
        allowRetryOn400: Boolean = true,
    ): AudioStreamResult? {
        val payload = JSONObject().apply {
            put("context", JSONObject().put("client", buildClientObject(clientName, clientVersion, visitorData)))
            put("videoId", videoId)
            put("cpn", randomNonce(16))
            put("contentCheckOk", true)
            put("racyCheckOk", true)
        }
        val reqBuilder = Request.Builder()
            .url("$GOOGLEAPIS_YT_BASE/player?prettyPrint=false&id=$videoId&t=${randomNonce(12)}")
            .header("User-Agent", userAgent)
            .header("X-Goog-Api-Format-Version", "2")
        if (!visitorData.isNullOrBlank()) reqBuilder.header("X-Goog-Visitor-Id", visitorData)
        val req = reqBuilder
            .post(payload.toString().toRequestBody(jsonMedia))
            .build()
        var needsRetry = false
        val result = runCatching {
            http.newCall(req).execute().use { resp ->
                if (resp.code == 400 && allowRetryOn400) {
                    cachedVisitorData.remove(clientName)
                    needsRetry = true
                    return@use null
                }
                if (!resp.isSuccessful) return@use null
                parseBestAudioFormat(videoId, resp.body?.string().orEmpty(), userAgent)
            }
        }.getOrNull()
        if (result == null && needsRetry) {
            val freshVisitor = fetchVisitorData(clientName, clientVersion, userAgent)
            return resolvePlayerStream(
                videoId = videoId,
                clientName = clientName,
                clientVersion = clientVersion,
                userAgent = userAgent,
                visitorData = freshVisitor,
                allowRetryOn400 = false,
            )
        }
        return result
    }

    internal fun parseBestAudioFormat(videoId: String, rawJson: String, userAgent: String): AudioStreamResult? {
        val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return null
        val playStatus = root.optJSONObject("playabilityStatus")?.optString("status").orEmpty()
        if (playStatus.isNotEmpty() && !playStatus.equals("OK", ignoreCase = true)) return null
        val streaming = root.optJSONObject("streamingData") ?: return null
        val adaptive = streaming.optJSONArray("adaptiveFormats") ?: JSONArray()
        var bestUrl = ""
        var bestMime = ""
        var bestBitrate = 0
        var bestScore = -1
        for (i in 0 until adaptive.length()) {
            val f = adaptive.optJSONObject(i) ?: continue
            val mime = f.optString("mimeType")
            if (!mime.startsWith("audio/")) continue
            val url = f.optString("url").takeIf { it.startsWith("https://") } ?: continue
            val br = f.optInt("averageBitrate", f.optInt("bitrate", 0))
            val bonus = if (mime.contains("mp4a")) 5_000 else 0
            if (br + bonus > bestScore) {
                bestScore = br + bonus
                bestBitrate = br
                bestUrl = url
                bestMime = mime.substringBefore(';').trim()
            }
        }
        if (bestUrl.isBlank()) return null
        val details = root.optJSONObject("videoDetails")
        val thumb = details?.optJSONObject("thumbnail")?.optJSONArray("thumbnails")
            ?.let { arr -> if (arr.length() > 0) arr.optJSONObject(arr.length() - 1)?.optString("url").orEmpty() else "" }
            .orEmpty()
        return AudioStreamResult(
            videoId = videoId,
            url = bestUrl,
            mimeType = bestMime.ifBlank { "audio/mp4" },
            bitrateBps = bestBitrate.coerceAtLeast(0),
            headers = mapOf("User-Agent" to userAgent),
            title = details?.optString("title").orEmpty(),
            artist = details?.optString("author").orEmpty(),
            artworkUrl = thumb,
            durationMs = (details?.optLong("lengthSeconds", 0L) ?: 0L) * 1000L,
        )
    }

    internal fun parseSearchSongs(rawJson: String, limit: Int): List<PlaybackTrack> {
        val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return emptyList()
        val found = mutableListOf<PlaybackTrack>()
        collectMusicRenderers(root, found, limit)
        return found.distinctBy { it.id }.take(limit)
    }

    private fun collectMusicRenderers(node: Any?, out: MutableList<PlaybackTrack>, limit: Int) {
        if (out.size >= limit || node == null) return
        when (node) {
            is JSONObject -> {
                node.optJSONObject("musicResponsiveListItemRenderer")?.let { r ->
                    parseResponsiveItem(r)?.let { out.add(it) }
                    return
                }
                val keys = node.keys()
                while (keys.hasNext() && out.size < limit) {
                    collectMusicRenderers(node.opt(keys.next()), out, limit)
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    if (out.size >= limit) break
                    collectMusicRenderers(node.opt(i), out, limit)
                }
            }
        }
    }

    private fun parseResponsiveItem(obj: JSONObject): PlaybackTrack? {
        val vid = obj.optJSONObject("playlistItemData")?.optString("videoId").orEmpty()
            .ifBlank {
                obj.optJSONObject("navigationEndpoint")?.optJSONObject("watchEndpoint")?.optString("videoId").orEmpty()
            }
        if (!ytIdRegex.matches(vid)) return null
        val cols = obj.optJSONArray("flexColumns") ?: return null
        val title = readRunsText(cols.optJSONObject(0)).ifBlank { return null }
        val meta = readRunsText(cols.optJSONObject(1))
        val parts = meta.split(" • ").map { it.trim() }.filter { it.isNotEmpty() }
        val artist = parts.firstOrNull { !it.equals("Song", true) && !it.equals("Video", true) }.orEmpty()
        val album = parts.getOrNull(2)?.takeUnless { it.matches(Regex("""\d+:\d+""")) }.orEmpty()
        val durStr = parts.lastOrNull { it.matches(Regex("""\d+:\d+(?::\d+)?""")) }.orEmpty()
        val thumbs = obj.optJSONObject("thumbnail")?.optJSONObject("musicThumbnailRenderer")
            ?.optJSONObject("thumbnail")?.optJSONArray("thumbnails")
        val art = thumbs?.let { arr -> if (arr.length() > 0) arr.optJSONObject(arr.length() - 1)?.optString("url").orEmpty() else "" }.orEmpty()
        return PlaybackTrack(
            id = vid,
            uri = "https://music.youtube.com/watch?v=$vid",
            title = title,
            artist = artist,
            album = album,
            artworkUrl = art,
            durationMs = parseDurationMs(durStr),
            source = "youtube_music",
        )
    }

    private fun readRunsText(flexCol: JSONObject?): String {
        val runs = flexCol?.optJSONObject("musicResponsiveListItemFlexColumnRenderer")
            ?.optJSONObject("text")?.optJSONArray("runs") ?: return ""
        return buildString {
            for (i in 0 until runs.length()) {
                append(runs.optJSONObject(i)?.optString("text").orEmpty())
            }
        }.trim()
    }

    private fun parseDurationMs(raw: String): Long {
        if (raw.isBlank()) return 0L
        val segs = raw.split(':').mapNotNull { it.toLongOrNull() }
        return when (segs.size) {
            2 -> (segs[0] * 60 + segs[1]) * 1000L
            3 -> (segs[0] * 3600 + segs[1] * 60 + segs[2]) * 1000L
            else -> 0L
        }
    }

    private fun webRemixContext(): JSONObject = JSONObject().put(
        "client",
        JSONObject().put("clientName", "WEB_REMIX").put("clientVersion", "1.20250101.01.00").put("hl", "en").put("gl", "US"),
    )

    companion object {
        private const val YTM_BASE = "https://music.youtube.com"
        private const val GOOGLEAPIS_YT_BASE = "https://youtubei.googleapis.com/youtubei/v1"
        private const val WEB_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/134.0.0.0 Safari/537.36"
        private const val VISIONOS_UA = "Mozilla/5.0 (Macintosh; Intel Mac OS X 15_7_3) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/26.0 Safari/605.1.15"
        private const val ANDROID_VR_UA = "com.google.android.apps.youtube.vr.oculus/1.60.19 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip"
        private const val IOS_UA = "com.google.ios.youtube/20.10.4 (iPhone16,2; U; CPU iOS 18_3_1 like Mac OS X)"
        private val PROVIDER_PREFIX_RE = Regex("""^(?:yt|ytm|youtube|youtube_music):""", RegexOption.IGNORE_CASE)
        private val NEXT_DATA_RE = Regex("""<script id="__NEXT_DATA__" type="application/json">(.*?)</script>""", RegexOption.DOT_MATCHES_ALL)
    }
}
