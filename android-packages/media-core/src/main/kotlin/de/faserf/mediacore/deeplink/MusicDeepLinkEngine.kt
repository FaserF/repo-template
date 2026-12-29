// SPDX-License-Identifier: MIT
package de.faserf.mediacore.deeplink

import de.faserf.ecosystem.http.FaserfHttpPool
import de.faserf.mediacore.resolvers.InnerTubeAudioClient
import de.faserf.mediacore.sync.PlaybackTrack
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder

enum class MusicDeepLinkKind {
    TRACK,
    EPISODE,
    ALBUM,
    PLAYLIST,
    ARTIST,
    SHOW,
    CHANNEL,
    BROWSE,
    JAM,
    SOCIAL_SESSION,
    BLEND,
    SHORT_LINK,
}

data class MusicDeepLinkRequest(
    val provider: String, // "spotify" | "youtube_music"
    val kind: MusicDeepLinkKind,
    val id: String,
    val rawUrl: String,
    val playlistId: String = "",
    val collabTokenPt: String = "",
)

data class MusicDeepLinkPreview(
    val request: MusicDeepLinkRequest,
    val title: String,
    val artist: String = "",
    val artworkUrl: String = "",
    val canonicalUrl: String = "",
    val tracks: List<PlaybackTrack> = emptyList(),
    val isSessionInvite: Boolean = false,
    val error: String = "",
)

/**
 * Pure JVM-testable parser supporting all Spotify (`spotify:`, `open.spotify.com`, `/intl-xx/`,
 * `spotify.link`, `spoti.fi`, `spotify.app.link`, `link.tospotify.com`, `/jam/`, `/socialsession/`,
 * `/blend/`, `?pt=`) and YouTube Music (`music.youtube.com/watch`, `/playlist`, `/browse`,
 * `/channel`, `/podcast`, and music-radio `youtu.be` links) URLs.
 */
object MusicDeepLinkParser {
    private val SHORT_HOSTS = setOf("spotify.link", "spoti.fi", "spotify.app.link", "link.tospotify.com")
    private val SPOTIFY_HOSTS = setOf("open.spotify.com", "play.spotify.com", "spotify.com")
    private val YT_ID_REGEX = Regex("""^[A-Za-z0-9_-]{11}$""")
    private val INTL_PREFIX_REGEX = Regex("""^intl-[a-z]{2}$""", RegexOption.IGNORE_CASE)

    fun isSupportedMusicUrl(raw: String): Boolean = parse(raw) != null

    fun parse(rawInput: String): MusicDeepLinkRequest? {
        val clean = rawInput.trim()
        if (clean.isEmpty()) return null
        if (clean.startsWith("spotify:", ignoreCase = true)) return parseSpotifyUri(clean)
        val uri = runCatching { URI(clean) }.getOrNull() ?: return null
        val host = uri.host.orEmpty().lowercase().removePrefix("www.")
        val segs = uri.path.orEmpty().split('/').filter { it.isNotBlank() }
        val qs = parseQuery(uri.rawQuery.orEmpty())

        if (host in SHORT_HOSTS) {
            return MusicDeepLinkRequest("spotify", MusicDeepLinkKind.SHORT_LINK, segs.firstOrNull().orEmpty(), clean)
        }
        if (host in SPOTIFY_HOSTS) return parseSpotifyWeb(segs, qs, clean)
        if (host == "music.youtube.com") return parseYoutubeMusic(segs, qs, clean)
        if (host == "youtu.be") {
            val id = segs.firstOrNull().orEmpty()
            val list = qs["list"].orEmpty()
            if (YT_ID_REGEX.matches(id) && (list.startsWith("RDAMVM") || list.startsWith("OLAK5uy_") || list.startsWith("RD"))) {
                return MusicDeepLinkRequest("youtube_music", MusicDeepLinkKind.TRACK, id, clean, playlistId = list)
            }
        }
        return null
    }

    private fun parseSpotifyWeb(segs: List<String>, qs: Map<String, String>, raw: String): MusicDeepLinkRequest? {
        val effective = if (segs.firstOrNull()?.matches(INTL_PREFIX_REGEX) == true) segs.drop(1) else segs
        val head = effective.firstOrNull()?.lowercase().orEmpty()
        val collabPt = qs["pt"].orEmpty()
        return when (head) {
            "track" -> effective.getOrNull(1)?.let { MusicDeepLinkRequest("spotify", MusicDeepLinkKind.TRACK, it, raw, collabTokenPt = collabPt) }
            "episode" -> effective.getOrNull(1)?.let { MusicDeepLinkRequest("spotify", MusicDeepLinkKind.EPISODE, it, raw) }
            "album" -> effective.getOrNull(1)?.let { MusicDeepLinkRequest("spotify", MusicDeepLinkKind.ALBUM, it, raw) }
            "playlist" -> effective.getOrNull(1)?.let { MusicDeepLinkRequest("spotify", MusicDeepLinkKind.PLAYLIST, it, raw, collabTokenPt = collabPt) }
            "artist" -> effective.getOrNull(1)?.let { MusicDeepLinkRequest("spotify", MusicDeepLinkKind.ARTIST, it, raw) }
            "show" -> effective.getOrNull(1)?.let { MusicDeepLinkRequest("spotify", MusicDeepLinkKind.SHOW, it, raw) }
            "user" -> {
                val plIdx = effective.indexOfFirst { it.equals("playlist", true) }
                if (plIdx >= 0) effective.getOrNull(plIdx + 1)?.let {
                    MusicDeepLinkRequest("spotify", MusicDeepLinkKind.PLAYLIST, it, raw, collabTokenPt = collabPt)
                } else null
            }
            "jam" -> effective.getOrNull(1)?.let { MusicDeepLinkRequest("spotify", MusicDeepLinkKind.JAM, it, raw) }
            "socialsession" -> effective.getOrNull(1)?.let { MusicDeepLinkRequest("spotify", MusicDeepLinkKind.SOCIAL_SESSION, it, raw) }
            "blend" -> (effective.getOrNull(2) ?: effective.getOrNull(1))?.let {
                MusicDeepLinkRequest("spotify", MusicDeepLinkKind.BLEND, it, raw)
            }
            else -> null
        }
    }

    private fun parseYoutubeMusic(segs: List<String>, qs: Map<String, String>, raw: String): MusicDeepLinkRequest? {
        val head = segs.firstOrNull()?.lowercase().orEmpty()
        val v = qs["v"].orEmpty()
        val list = qs["list"].orEmpty()
        return when {
            head == "playlist" && list.isNotBlank() ->
                MusicDeepLinkRequest("youtube_music", MusicDeepLinkKind.PLAYLIST, list, raw, playlistId = list)
            head == "browse" && segs.size > 1 ->
                MusicDeepLinkRequest("youtube_music", MusicDeepLinkKind.BROWSE, segs[1], raw)
            head == "channel" && segs.size > 1 ->
                MusicDeepLinkRequest("youtube_music", MusicDeepLinkKind.CHANNEL, segs[1], raw)
            head == "podcast" && segs.size > 1 ->
                MusicDeepLinkRequest("youtube_music", MusicDeepLinkKind.SHOW, segs[1], raw)
            YT_ID_REGEX.matches(v) ->
                MusicDeepLinkRequest("youtube_music", MusicDeepLinkKind.TRACK, v, raw, playlistId = list)
            list.isNotBlank() ->
                MusicDeepLinkRequest("youtube_music", MusicDeepLinkKind.PLAYLIST, list, raw, playlistId = list)
            else -> null
        }
    }

    private fun parseSpotifyUri(raw: String): MusicDeepLinkRequest? {
        val parts = raw.removePrefix("spotify:").removePrefix("SPOTIFY:").split(':').filter { it.isNotBlank() }
        if (parts.size < 2) return null
        val head = parts[0].lowercase()
        val id = when {
            head == "user" && parts.size >= 4 && parts[2].equals("playlist", true) -> parts[3]
            head == "blend" && parts.size >= 3 -> parts.last()
            else -> parts.getOrNull(1).orEmpty()
        }
        if (id.isBlank()) return null
        val kind = when (head) {
            "track" -> MusicDeepLinkKind.TRACK
            "episode" -> MusicDeepLinkKind.EPISODE
            "album" -> MusicDeepLinkKind.ALBUM
            "playlist", "user" -> MusicDeepLinkKind.PLAYLIST
            "artist" -> MusicDeepLinkKind.ARTIST
            "show" -> MusicDeepLinkKind.SHOW
            "jam" -> MusicDeepLinkKind.JAM
            "socialsession" -> MusicDeepLinkKind.SOCIAL_SESSION
            "blend" -> MusicDeepLinkKind.BLEND
            else -> return null
        }
        return MusicDeepLinkRequest("spotify", kind, id, raw)
    }

    private fun parseQuery(raw: String): Map<String, String> =
        raw.split('&').mapNotNull { part ->
            val eq = part.indexOf('=')
            if (eq <= 0) null
            else runCatching {
                URLDecoder.decode(part.substring(0, eq), "UTF-8") to URLDecoder.decode(part.substring(eq + 1), "UTF-8")
            }.getOrNull()
        }.toMap()
}

/** Resolves deep-link metadata via Media Hub first, then on-device Spotify oEmbed / InnerTube fallback. */
object MusicDeepLinkResolver {
    private val defaultHttp: OkHttpClient = FaserfHttpPool.client(connectTimeoutMs = 6_000, readTimeoutMs = 10_000)
        .newBuilder().followRedirects(false).build()
    private val htmlUrlRe = Regex(
        """https?://open\.spotify\.com/(?:intl-[a-z]{2}/)?(?:track|album|playlist|artist|show|episode|jam|socialsession|blend/[a-z-]+)/[A-Za-z0-9_-]+[^\s"'<>\\]*""",
        RegexOption.IGNORE_CASE,
    )
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()

    suspend fun resolvePreview(
        rawUrl: String,
        mediaHubUrl: String = "",
        mediaHubToken: String = "",
        innerTube: InnerTubeAudioClient = InnerTubeAudioClient(),
        httpClient: OkHttpClient = defaultHttp,
    ): MusicDeepLinkPreview = withContext(Dispatchers.IO) {
        val baseReq = MusicDeepLinkParser.parse(rawUrl)
            ?: return@withContext MusicDeepLinkPreview(
                request = MusicDeepLinkRequest("spotify", MusicDeepLinkKind.SHORT_LINK, "", rawUrl),
                title = "Unsupported Link",
                error = "Could not parse Spotify or YouTube Music URL.",
            )

        if (mediaHubUrl.isNotBlank()) {
            resolveViaMediaHub(baseReq, mediaHubUrl.trimEnd('/'), mediaHubToken, httpClient)?.let { return@withContext it }
        }

        val effectiveReq = if (baseReq.kind == MusicDeepLinkKind.SHORT_LINK) {
            val unshortened = unshortenLocally(baseReq.rawUrl, httpClient)
            MusicDeepLinkParser.parse(unshortened)?.takeIf { it.kind != MusicDeepLinkKind.SHORT_LINK }
                ?: return@withContext MusicDeepLinkPreview(
                    request = baseReq,
                    title = "Could not resolve short link",
                    canonicalUrl = baseReq.rawUrl,
                    error = "Failed to expand Spotify short link.",
                )
        } else baseReq

        if (effectiveReq.kind in setOf(MusicDeepLinkKind.JAM, MusicDeepLinkKind.SOCIAL_SESSION, MusicDeepLinkKind.BLEND)) {
            val label = when (effectiveReq.kind) {
                MusicDeepLinkKind.JAM -> "Spotify Jam Invite"
                MusicDeepLinkKind.SOCIAL_SESSION -> "Spotify Social Session"
                else -> "Spotify Blend Invite"
            }
            return@withContext MusicDeepLinkPreview(
                request = effectiveReq,
                title = "$label (${effectiveReq.id.take(8)})",
                artist = "Hybrid Spotify Bridge + Cevlon Together",
                canonicalUrl = effectiveReq.rawUrl,
                isSessionInvite = true,
            )
        }
        if (effectiveReq.provider == "spotify") return@withContext resolveSpotifyFallback(effectiveReq, httpClient)
        resolveYoutubeFallback(effectiveReq, innerTube, httpClient)
    }

    private val embedNextDataRe = Regex("""<script id="__NEXT_DATA__" type="application/json">(.*?)</script>""", RegexOption.DOT_MATCHES_ALL)

    private fun resolveSpotifyFallback(req: MusicDeepLinkRequest, http: OkHttpClient): MusicDeepLinkPreview {
        val kindSlug = req.kind.name.lowercase()
        val canonical = "https://open.spotify.com/$kindSlug/${req.id}"
        val oembed = fetchJson("https://open.spotify.com/oembed?url=${URLEncoder.encode(canonical, "UTF-8")}", http)
        var title = oembed?.optString("title").orEmpty()
        var artist = oembed?.optString("author_name").orEmpty()
        val art = oembed?.optString("thumbnail_url").orEmpty()
        val tracks = mutableListOf<PlaybackTrack>()
        if (artist.isBlank() || req.kind in setOf(MusicDeepLinkKind.ALBUM, MusicDeepLinkKind.PLAYLIST, MusicDeepLinkKind.ARTIST)) {
            runCatching {
                val ereq = Request.Builder().url("https://open.spotify.com/embed/$kindSlug/${req.id}")
                    .header("User-Agent", "Mozilla/5.0").get().build()
                http.newCall(ereq).execute().use { resp ->
                    if (!resp.isSuccessful) return@use
                    val html = resp.body?.string().orEmpty()
                    val m = embedNextDataRe.find(html) ?: return@use
                    val entity = JSONObject(m.groupValues[1])
                        .optJSONObject("props")?.optJSONObject("pageProps")?.optJSONObject("state")
                        ?.optJSONObject("data")?.optJSONObject("entity") ?: return@use
                    if (title.isBlank()) title = entity.optString("title").ifBlank { entity.optString("name") }
                    if (artist.isBlank()) {
                        val arr = entity.optJSONArray("artists")
                        artist = if (arr != null && arr.length() > 0) {
                            (0 until arr.length()).mapNotNull { i ->
                                arr.optJSONObject(i)?.optString("name")?.trim()?.takeIf { it.isNotEmpty() }
                            }.joinToString(", ")
                        } else {
                            entity.optString("subtitle").replace('\u00A0', ' ').trim()
                        }
                    }
                    val tl = entity.optJSONArray("trackList")
                    if (tl != null) {
                        val max = minOf(tl.length(), 50)
                        for (i in 0 until max) {
                            val item = tl.optJSONObject(i) ?: continue
                            val tUri = item.optString("uri").trim()
                            val tTitle = item.optString("title").trim()
                            if (tTitle.isBlank()) continue
                            val tArtist = item.optString("subtitle").replace('\u00A0', ' ').trim()
                            tracks.add(
                                PlaybackTrack(
                                    id = tUri.ifBlank { "spotify:track:${req.id}:$i" },
                                    uri = tUri,
                                    title = tTitle,
                                    artist = tArtist,
                                    artworkUrl = art,
                                    durationMs = item.optLong("duration", 0L).coerceAtLeast(0L),
                                    source = "spotify",
                                ),
                            )
                        }
                    }
                }
            }
        }
        val finalTitle = title.ifBlank { "Spotify ${kindSlug.replaceFirstChar { it.uppercase() }}" }
        if (tracks.isEmpty() && (req.kind == MusicDeepLinkKind.TRACK || req.kind == MusicDeepLinkKind.EPISODE)) {
            tracks.add(PlaybackTrack("spotify:$kindSlug:${req.id}", "spotify:$kindSlug:${req.id}", finalTitle, artist, artworkUrl = art, source = "spotify"))
        }
        return MusicDeepLinkPreview(req, finalTitle, artist, art, canonical, tracks)
    }

    private suspend fun resolveYoutubeFallback(req: MusicDeepLinkRequest, innerTube: InnerTubeAudioClient, http: OkHttpClient): MusicDeepLinkPreview {
        val ytUrl = if (req.kind == MusicDeepLinkKind.TRACK) "https://www.youtube.com/watch?v=${req.id}" else req.rawUrl
        val oembed = fetchJson("https://www.youtube.com/oembed?format=json&url=${URLEncoder.encode(ytUrl, "UTF-8")}", http)
        val title = oembed?.optString("title").orEmpty().ifBlank {
            if (req.kind == MusicDeepLinkKind.TRACK) req.id else "YouTube Music ${req.kind.name.lowercase().replaceFirstChar { it.uppercase() }}"
        }
        val artist = oembed?.optString("author_name").orEmpty()
        val art = oembed?.optString("thumbnail_url").orEmpty().ifBlank { if (req.kind == MusicDeepLinkKind.TRACK) "https://i.ytimg.com/vi/${req.id}/hqdefault.jpg" else "" }
        val tracks = if (req.kind == MusicDeepLinkKind.TRACK) {
            listOf(PlaybackTrack(req.id, "https://music.youtube.com/watch?v=${req.id}", title, artist, artworkUrl = art, source = "youtube_music"))
        } else {
            runCatching { innerTube.searchSongs(title, limit = 8) }.getOrDefault(emptyList())
        }
        return MusicDeepLinkPreview(req, title, artist, art, req.rawUrl, tracks)
    }

    private fun resolveViaMediaHub(baseReq: MusicDeepLinkRequest, baseUrl: String, token: String, http: OkHttpClient): MusicDeepLinkPreview? {
        val body = JSONObject().put("url", baseReq.rawUrl).toString().toRequestBody(jsonMedia)
        val reqBuilder = Request.Builder().url("$baseUrl/api/v1/resolve/deeplink").post(body)
        if (token.isNotBlank()) reqBuilder.header("Authorization", "Bearer $token")
        return runCatching {
            http.newCall(reqBuilder.build()).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val obj = JSONObject(resp.body?.string().orEmpty())
                if (!obj.optBoolean("ok", false)) return@use null
                val canonical = obj.optString("canonical_url").ifBlank { baseReq.rawUrl }
                val parsed = MusicDeepLinkParser.parse(canonical) ?: baseReq
                val arr = obj.optJSONArray("tracks")
                val tracks = buildList {
                    if (arr != null) for (i in 0 until arr.length()) {
                        val t = arr.optJSONObject(i) ?: continue
                        val durMs = t.optLong("duration_ms", 0L).takeIf { it > 0L }
                            ?: (t.optDouble("duration_s", 0.0) * 1000.0).toLong()
                        add(PlaybackTrack(t.optString("id", t.optString("uri")), t.optString("uri", t.optString("id")), t.optString("title"), t.optString("artist"), t.optString("album"), t.optString("artwork_url", t.optString("artwork")), durMs, obj.optString("provider", parsed.provider)))
                    }
                }
                MusicDeepLinkPreview(parsed, obj.optString("title").ifBlank { baseReq.id }, obj.optString("artist"), obj.optString("artwork_url"), canonical, tracks, obj.optBoolean("is_session_invite", false))
            }
        }.getOrNull()
    }

    private fun unshortenLocally(rawUrl: String, http: OkHttpClient): String {
        var current = rawUrl
        repeat(6) {
            val req = Request.Builder().url(current).header("User-Agent", "Mozilla/5.0").get().build()
            val next = runCatching {
                http.newCall(req).execute().use { resp ->
                    val loc = resp.header("Location")?.trim().orEmpty()
                    if (loc.isNotBlank()) return@use loc
                    val snippet = resp.body?.byteStream()?.use { stream ->
                        val buf = ByteArray(32768)
                        var total = 0
                        while (total < buf.size) {
                            val n = stream.read(buf, total, buf.size - total)
                            if (n <= 0) break
                            total += n
                        }
                        String(buf, 0, total, Charsets.UTF_8)
                    }.orEmpty()
                    htmlUrlRe.find(snippet)?.value.orEmpty()
                }
            }.getOrDefault("")
            if (next.isBlank()) return current
            val nextHost = runCatching { java.net.URI(next).host?.lowercase()?.removePrefix("www.") }.getOrNull()
            if (next.startsWith("spotify:") || nextHost == "open.spotify.com") return next
            current = next
        }
        return current
    }

    private fun fetchJson(url: String, http: OkHttpClient): JSONObject? = runCatching {
        http.newCall(Request.Builder().url(url).get().build()).execute().use { resp ->
            if (!resp.isSuccessful) null else JSONObject(resp.body?.string().orEmpty())
        }
    }.getOrNull()
}
