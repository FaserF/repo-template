// SPDX-License-Identifier: MIT
package de.faserf.mediacore.resolvers

import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.Locale

enum class MusicService { SPOTIFY, YOUTUBE_MUSIC, YOUTUBE, APPLE_MUSIC, DEEZER, TIDAL, UNKNOWN }

enum class MediaEntityKind { TRACK, ALBUM, ARTIST, PLAYLIST, VIDEO, UNKNOWN }

enum class CrossServiceLookupBackend { ISRC_INDEX, DEEZER_API, ITUNES_SEARCH, LISTEN_BRAINZ }

data class ParsedServiceLink(
    val service: MusicService,
    val kind: MediaEntityKind,
    val entityId: String,
    val canonicalUrl: String,
    val strippedTrackingParams: Set<String> = emptySet(),
    val secondaryId: String? = null,
    val storefront: String? = null,
    val startSeconds: Long? = null,
)

data class CrossServiceTrackMeta(
    val title: String,
    val artist: String,
    val album: String = "",
    val durationMs: Long = 0L,
    val isrc: String = "",
    val sourceService: MusicService = MusicService.UNKNOWN,
    val sourceEntityId: String = "",
    val canonicalUrl: String = "",
)

data class CrossServiceMatch(
    val service: MusicService,
    val entityId: String,
    val canonicalUrl: String,
    val title: String,
    val artist: String,
    val isrc: String = "",
    val confidence: Double = 1.0,
    val matchedVia: CrossServiceLookupBackend,
)

data class CrossServiceResolution(
    val input: ParsedServiceLink,
    val metadata: CrossServiceTrackMeta?,
    val matches: List<CrossServiceMatch>,
)

/** Pluggable HTTP GET abstraction so callers can wire OkHttp or deterministic test stubs. */
fun interface CrossServiceHttpFetcher {
    suspend fun get(url: String): String?
}

/**
 * Clean-room cross-service music link parser, tracking parameter stripper,
 * and ISRC / iTunes / Deezer / ListenBrainz equivalence resolver.
 */
object CrossServiceLinkResolver {
    private val TRACKING_PARAMS = setOf(
        "si", "feature", "pp", "fbclid", "gclid", "igshid", "igsh", "nd", "pt",
        "context", "ls", "app", "at", "ct", "itscg", "itsct", "ref", "source",
    )
    private val SPOTIFY_URI_RE = Regex("""^spotify:(track|album|artist|playlist):([A-Za-z0-9]{10,40})$""", RegexOption.IGNORE_CASE)
    private val LANG_SEGMENT_RE = Regex("""^(?:intl-[a-z]{2}|[a-z]{2}(?:-[a-z]{2})?)$""", RegexOption.IGNORE_CASE)
    private val YOUTUBE_ID_RE = Regex("""^[A-Za-z0-9_-]{11}$""")
    private val YT_TIME_RE = Regex("""^(?:(\d+)h)?(?:(\d+)m)?(?:(\d+)s)?$""")

    fun isTrackingParam(name: String): Boolean {
        val low = name.trim().lowercase(Locale.ROOT)
        return low.startsWith("utm_") || low in TRACKING_PARAMS
    }

    fun sanitizeQuery(rawQuery: String?): Pair<Map<String, String>, Set<String>> {
        if (rawQuery.isNullOrBlank()) return emptyMap<String, String>() to emptySet()
        val kept = LinkedHashMap<String, String>()
        val stripped = LinkedHashSet<String>()
        rawQuery.split("&").forEach { part ->
            if (part.isBlank()) return@forEach
            val idx = part.indexOf('=')
            val key = decodePart(if (idx >= 0) part.substring(0, idx) else part).trim()
            val value = if (idx >= 0) decodePart(part.substring(idx + 1)).trim() else ""
            if (key.isEmpty()) return@forEach
            if (isTrackingParam(key)) stripped += key else kept[key] = value
        }
        return kept to stripped
    }

    /** Parse and normalize URLs/URIs from Spotify, YouTube Music, YouTube, Apple Music, Deezer, or TIDAL. */
    fun parse(rawInput: String): ParsedServiceLink? {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) return null
        SPOTIFY_URI_RE.matchEntire(trimmed)?.let { m ->
            val kind = mapKind(m.groupValues[1])
            val id = m.groupValues[2]
            return ParsedServiceLink(MusicService.SPOTIFY, kind, id, "https://open.spotify.com/${kindPath(kind)}/$id")
        }
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return null
        val host = (uri.host ?: return null).lowercase(Locale.ROOT).removePrefix("www.").removePrefix("m.")
        val segments = (uri.rawPath ?: "").split("/").filter { it.isNotBlank() }.map(::decodePart)
        val (params, stripped) = sanitizeQuery(uri.rawQuery)
        val startSec = parseStartSeconds(params["t"] ?: params["start"])
        return when (host) {
            "open.spotify.com", "play.spotify.com" -> parsePathBased(MusicService.SPOTIFY, "https://open.spotify.com", segments.dropWhile { LANG_SEGMENT_RE.matches(it) }, stripped)
            "music.youtube.com" -> parseYouTube(MusicService.YOUTUBE_MUSIC, false, segments, params, stripped, startSec)
            "youtube.com", "youtu.be" -> parseYouTube(MusicService.YOUTUBE, host == "youtu.be", segments, params, stripped, startSec)
            "music.apple.com", "itunes.apple.com" -> parseAppleMusic(segments, params, stripped)
            "deezer.com" -> parsePathBased(MusicService.DEEZER, "https://www.deezer.com", segments.dropWhile { LANG_SEGMENT_RE.matches(it) }, stripped)
            "tidal.com", "listen.tidal.com" -> parsePathBased(MusicService.TIDAL, "https://tidal.com/browse", segments.dropWhile { it.equals("browse", ignoreCase = true) }, stripped)
            else -> null
        }
    }

    private fun parsePathBased(
        service: MusicService,
        baseUrl: String,
        cleaned: List<String>,
        stripped: Set<String>,
    ): ParsedServiceLink? {
        val kind = mapKind(cleaned.getOrNull(0).orEmpty())
        val id = cleaned.getOrNull(1)?.takeIf { it.isNotBlank() } ?: return null
        if (kind == MediaEntityKind.UNKNOWN) return null
        return ParsedServiceLink(service, kind, id, "$baseUrl/${kindPath(kind)}/$id", stripped)
    }

    private fun parseYouTube(
        service: MusicService,
        isShort: Boolean,
        segments: List<String>,
        params: Map<String, String>,
        stripped: Set<String>,
        startSec: Long?,
    ): ParsedServiceLink? {
        val baseHost = if (service == MusicService.YOUTUBE_MUSIC) "music.youtube.com" else "www.youtube.com"
        val first = segments.firstOrNull()?.lowercase(Locale.ROOT).orEmpty()
        val videoId = when {
            isShort -> segments.firstOrNull()
            first == "watch" -> params["v"]
            first in setOf("shorts", "live", "embed") -> segments.getOrNull(1)
            else -> null
        }?.takeIf { YOUTUBE_ID_RE.matches(it) }

        if (videoId != null) {
            val kind = if (service == MusicService.YOUTUBE_MUSIC) MediaEntityKind.TRACK else MediaEntityKind.VIDEO
            return ParsedServiceLink(service, kind, videoId, "https://$baseHost/watch?v=$videoId", stripped, params["list"], startSeconds = startSec)
        }
        if (first == "playlist" && !params["list"].isNullOrBlank()) {
            val listId = params.getValue("list")
            return ParsedServiceLink(service, MediaEntityKind.PLAYLIST, listId, "https://$baseHost/playlist?list=${encodePart(listId)}", stripped)
        }
        if (first == "channel" && !segments.getOrNull(1).isNullOrBlank()) {
            val chId = segments[1]
            return ParsedServiceLink(service, MediaEntityKind.ARTIST, chId, "https://$baseHost/channel/${encodePart(chId)}", stripped)
        }
        return null
    }

    private fun parseAppleMusic(segments: List<String>, params: Map<String, String>, stripped: Set<String>): ParsedServiceLink? {
        if (segments.size < 2) return null
        val hasStorefront = segments[0].length == 2
        val storefront = if (hasStorefront) segments[0].lowercase(Locale.ROOT) else "us"
        val rest = if (hasStorefront) segments.drop(1) else segments
        val kindToken = rest.firstOrNull()?.lowercase(Locale.ROOT) ?: return null
        val rawId = rest.lastOrNull()?.takeIf { it.isNotBlank() } ?: return null
        val trackParam = params["i"]?.takeIf { it.all(Char::isDigit) }
        return when {
            kindToken == "album" && trackParam != null -> ParsedServiceLink(
                MusicService.APPLE_MUSIC, MediaEntityKind.TRACK, trackParam,
                "https://music.apple.com/$storefront/album/$rawId?i=$trackParam", stripped, rawId, storefront,
            )
            kindToken == "song" -> ParsedServiceLink(
                MusicService.APPLE_MUSIC, MediaEntityKind.TRACK, rawId,
                "https://music.apple.com/$storefront/song/$rawId", stripped, storefront = storefront,
            )
            kindToken in setOf("album", "artist", "playlist") -> ParsedServiceLink(
                MusicService.APPLE_MUSIC, mapKind(kindToken), rawId,
                "https://music.apple.com/$storefront/$kindToken/$rawId", stripped, storefront = storefront,
            )
            else -> null
        }
    }

    fun buildDeezerIsrcUrl(isrc: String): String =
        "https://api.deezer.com/2.0/track/isrc:${encodePart(isrc.trim().uppercase(Locale.ROOT))}"

    fun buildDeezerSearchUrl(title: String, artist: String): String =
        "https://api.deezer.com/search/track?q=${encodePart("artist:\"${artist.trim()}\" track:\"${title.trim()}\"")}&limit=5"

    fun buildItunesSearchUrl(title: String, artist: String, country: String = "US"): String =
        "https://itunes.apple.com/search?term=${encodePart("${artist.trim()} ${title.trim()}")}&entity=song&limit=5&country=${encodePart(country.uppercase(Locale.ROOT))}"

    fun buildListenBrainzLookupUrl(title: String, artist: String): String =
        "https://api.listenbrainz.org/1/metadata/lookup/?recording_name=${encodePart(title.trim())}&artist_name=${encodePart(artist.trim())}"

    fun parseDeezerTrackJson(rawJson: String, via: CrossServiceLookupBackend): CrossServiceMatch? {
        val obj = runCatching { JSONObject(rawJson) }.getOrNull() ?: return null
        if (obj.has("error")) return null
        val id = obj.optString("id", "").ifBlank { obj.optLong("id", 0L).takeIf { it > 0L }?.toString().orEmpty() }
        val title = obj.optString("title", "").trim()
        val artist = obj.optJSONObject("artist")?.optString("name", "").orEmpty().trim()
        if (id.isEmpty() || title.isEmpty()) return null
        return CrossServiceMatch(
            service = MusicService.DEEZER,
            entityId = id,
            canonicalUrl = obj.optString("link", "").ifBlank { "https://www.deezer.com/track/$id" },
            title = title,
            artist = artist,
            isrc = obj.optString("isrc", "").trim().uppercase(Locale.ROOT),
            confidence = if (via == CrossServiceLookupBackend.ISRC_INDEX) 0.99 else 0.85,
            matchedVia = via,
        )
    }

    fun parseDeezerSearchJson(rawJson: String): List<CrossServiceMatch> {
        val data = runCatching { JSONObject(rawJson).optJSONArray("data") }.getOrNull() ?: return emptyList()
        return (0 until data.length()).mapNotNull { i ->
            data.optJSONObject(i)?.let { parseDeezerTrackJson(it.toString(), CrossServiceLookupBackend.DEEZER_API) }
        }
    }

    fun parseItunesSearchJson(rawJson: String): List<CrossServiceMatch> {
        val results = runCatching { JSONObject(rawJson).optJSONArray("results") }.getOrNull() ?: JSONArray()
        return (0 until results.length()).mapNotNull { i ->
            val obj = results.optJSONObject(i) ?: return@mapNotNull null
            val id = obj.optLong("trackId", 0L).takeIf { it > 0L }?.toString() ?: return@mapNotNull null
            val title = obj.optString("trackName", "").trim().ifEmpty { return@mapNotNull null }
            val url = obj.optString("trackViewUrl", "").ifBlank { "https://music.apple.com/us/song/$id" }
            CrossServiceMatch(
                service = MusicService.APPLE_MUSIC,
                entityId = id,
                canonicalUrl = stripTrackingFromUrl(url),
                title = title,
                artist = obj.optString("artistName", "").trim(),
                isrc = obj.optString("isrc", "").trim().uppercase(Locale.ROOT),
                confidence = 0.88,
                matchedVia = CrossServiceLookupBackend.ITUNES_SEARCH,
            )
        }
    }

    fun parseListenBrainzLookupJson(rawJson: String): CrossServiceTrackMeta? {
        val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return null
        val mbid = root.optString("recording_mbid", "").trim()
        val title = root.optString("recording_name", "").trim()
        if (mbid.isEmpty() && title.isEmpty()) return null
        val isrcs = root.optJSONObject("metadata")?.optJSONObject("recording")?.optJSONArray("isrcs")
        return CrossServiceTrackMeta(
            title = title,
            artist = root.optString("artist_credit_name", "").trim(),
            album = root.optString("release_name", "").trim(),
            isrc = isrcs?.optString(0, "").orEmpty().trim().uppercase(Locale.ROOT),
            sourceEntityId = mbid,
        )
    }

    /** Resolve cross-platform equivalents using ISRC, Deezer, iTunes, and ListenBrainz backends. */
    suspend fun resolve(
        rawUrl: String,
        metadata: CrossServiceTrackMeta? = null,
        fetcher: CrossServiceHttpFetcher,
    ): CrossServiceResolution? {
        val parsed = parse(rawUrl) ?: return null
        var enrichedMeta = metadata
        val matches = LinkedHashMap<String, CrossServiceMatch>()
        fun add(m: CrossServiceMatch) {
            val k = "${m.service.name}:${m.entityId}"
            if (matches[k] == null || m.confidence > matches.getValue(k).confidence) matches[k] = m
        }

        if (enrichedMeta != null && enrichedMeta.isrc.isBlank() && enrichedMeta.title.isNotBlank()) {
            fetcher.get(buildListenBrainzLookupUrl(enrichedMeta.title, enrichedMeta.artist))
                ?.let(::parseListenBrainzLookupJson)
                ?.takeIf { it.isrc.isNotBlank() }
                ?.let { enrichedMeta = enrichedMeta.copy(isrc = it.isrc) }
        }
        enrichedMeta?.isrc?.trim()?.takeIf { it.isNotEmpty() }?.let { isrc ->
            fetcher.get(buildDeezerIsrcUrl(isrc))
                ?.let { parseDeezerTrackJson(it, CrossServiceLookupBackend.ISRC_INDEX) }
                ?.let(::add)
        }
        val title = enrichedMeta?.title?.trim().orEmpty()
        val artist = enrichedMeta?.artist?.trim().orEmpty()
        if (title.isNotEmpty()) {
            if (matches.values.none { it.service == MusicService.DEEZER }) {
                fetcher.get(buildDeezerSearchUrl(title, artist))?.let(::parseDeezerSearchJson)?.firstOrNull()?.let(::add)
            }
            fetcher.get(buildItunesSearchUrl(title, artist, parsed.storefront ?: "US"))
                ?.let(::parseItunesSearchJson)?.firstOrNull()?.let(::add)
        }
        return CrossServiceResolution(parsed, enrichedMeta, matches.values.sortedByDescending { it.confidence })
    }

    fun stripTrackingFromUrl(rawUrl: String): String {
        val uri = runCatching { URI(rawUrl.trim()) }.getOrNull() ?: return rawUrl.trim()
        val (kept, _) = sanitizeQuery(uri.rawQuery)
        val cleanQuery = kept.entries.joinToString("&") { (k, v) ->
            if (v.isEmpty()) encodePart(k) else "${encodePart(k)}=${encodePart(v)}"
        }.ifEmpty { null }
        return URI(uri.scheme, uri.userInfo, uri.host, uri.port, uri.path, cleanQuery, null).toASCIIString()
    }

    private fun mapKind(token: String): MediaEntityKind = when (token.lowercase(Locale.ROOT)) {
        "track", "song" -> MediaEntityKind.TRACK
        "album" -> MediaEntityKind.ALBUM
        "artist" -> MediaEntityKind.ARTIST
        "playlist" -> MediaEntityKind.PLAYLIST
        "video" -> MediaEntityKind.VIDEO
        else -> MediaEntityKind.UNKNOWN
    }

    private fun kindPath(kind: MediaEntityKind): String = when (kind) {
        MediaEntityKind.TRACK, MediaEntityKind.UNKNOWN -> "track"
        MediaEntityKind.ALBUM -> "album"
        MediaEntityKind.ARTIST -> "artist"
        MediaEntityKind.PLAYLIST -> "playlist"
        MediaEntityKind.VIDEO -> "video"
    }

    private fun parseStartSeconds(raw: String?): Long? {
        val clean = raw?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() } ?: return null
        clean.removeSuffix("s").toLongOrNull()?.let { return it.coerceAtLeast(0L) }
        val m = YT_TIME_RE.matchEntire(clean) ?: return null
        return (m.groupValues[1].toLongOrNull() ?: 0L) * 3600L +
            (m.groupValues[2].toLongOrNull() ?: 0L) * 60L +
            (m.groupValues[3].toLongOrNull() ?: 0L)
    }

    private fun encodePart(value: String): String = URLEncoder.encode(value, "UTF-8").replace("+", "%20")
    private fun decodePart(value: String): String = runCatching { URLDecoder.decode(value, "UTF-8") }.getOrDefault(value)
}
