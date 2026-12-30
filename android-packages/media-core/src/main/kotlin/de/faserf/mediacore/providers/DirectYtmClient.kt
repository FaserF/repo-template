// SPDX-License-Identifier: MIT
package de.faserf.mediacore.providers

import de.faserf.ecosystem.http.FaserfHttpPool
import de.faserf.mediacore.auth.AccountTier
import de.faserf.mediacore.auth.FreeTierContentPolicy
import de.faserf.mediacore.auth.MediaContentCategory
import de.faserf.mediacore.auth.MusicCredentialVault
import de.faserf.mediacore.auth.PolicyProvider
import de.faserf.mediacore.auth.YouTubeSessionData
import de.faserf.mediacore.sync.MediaHubShelf
import de.faserf.mediacore.sync.MediaHubTrack
import de.faserf.mediacore.sync.MusicSourceProvider
import de.faserf.mediacore.sync.PlaybackTrack
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicReference

/**
 * Clean-room on-device YouTube Music InnerTube (`WEB_REMIX`, `hl="en"`) client.
 * Supports anonymous Home/Search browsing, OAuth Bearer or `SAPISIDHASH` cookie auth,
 * automatic `visitorData` refresh on HTTP 400, Free-tier filtering, and playlist/like CRUD.
 */
class DirectYtmClient(
    private val vault: MusicCredentialVault,
    private val http: OkHttpClient = FaserfHttpPool.client(connectTimeoutMs = 8_000, readTimeoutMs = 15_000),
    private val baseUrl: String = YTM_BASE,
) {
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()
    private val visitorRef = AtomicReference<Pair<String, Long>?>(null)

    suspend fun refreshAccountProfile(): YouTubeSessionData? = withContext(Dispatchers.IO) {
        val current = vault.readYouTube() ?: return@withContext null
        val resp = postInnerTube("account/account_menu", JSONObject()) ?: return@withContext null
        val updated = parseAccountProfile(current, resp)
        vault.saveYouTube(updated)
        updated
    }

    suspend fun fetchHomeShelves(): List<MediaHubShelf> = withContext(Dispatchers.IO) {
        val (tier, strict) = currentPolicy()
        val homeRaw = postInnerTube("browse", JSONObject().put("browseId", "FEmusic_home"))
        val homeShelves = if (homeRaw != null) parseHomeShelves(homeRaw, tier, strict) else emptyList()
        if (homeShelves.isNotEmpty()) return@withContext homeShelves

        // Anonymous/EU guest fallback: try Explore browse, then public search shelves.
        val exploreRaw = postInnerTube("browse", JSONObject().put("browseId", "FEmusic_explore"))
        val exploreShelves = if (exploreRaw != null) parseHomeShelves(exploreRaw, tier, strict) else emptyList()
        if (exploreShelves.isNotEmpty()) return@withContext exploreShelves

        buildList {
            val trending = runCatching { search("Top Hits", 15) }.getOrDefault(emptyList())
            if (trending.isNotEmpty()) {
                add(MediaHubShelf(id = "guest_trending", title = "Trending & Top Hits", items = trending.map(::toMediaHubTrack)))
            }
            val chill = runCatching { search("Chill Focus Beats", 12) }.getOrDefault(emptyList())
            if (chill.isNotEmpty()) {
                add(MediaHubShelf(id = "guest_chill", title = "Focus & Chill", items = chill.map(::toMediaHubTrack)))
            }
        }
    }

    suspend fun fetchLibraryTracks(limit: Int = 500): List<PlaybackTrack> = withContext(Dispatchers.IO) {
        val session = vault.readYouTube() ?: return@withContext emptyList()
        if (!session.hasSession) return@withContext emptyList()
        val (tier, strict) = currentPolicy()
        val maxItems = limit.coerceIn(1, 2000)
        val collected = mutableListOf<PlaybackTrack>()
        var continuation: String? = null
        var pages = 0
        while (collected.size < maxItems && pages < 12) {
            val payload = if (continuation == null) {
                JSONObject().put("browseId", "FEmusic_liked_videos")
            } else {
                JSONObject().put("continuation", continuation)
            }
            val raw = postInnerTube("browse", payload) ?: break
            collected += parseTrackList(raw, maxItems - collected.size, tier, strict)
            continuation = Regex(""""continuation"\s*:\s*"([^"]+)"""").find(raw)?.groupValues?.getOrNull(1)
            if (continuation.isNullOrBlank()) break
            pages++
        }
        collected.distinctBy { it.id }.take(maxItems)
    }

    suspend fun fetchUserPlaylists(): List<DirectPlaylistSummary> = withContext(Dispatchers.IO) {
        val session = vault.readYouTube() ?: return@withContext emptyList()
        if (!session.hasSession) return@withContext emptyList()
        val (tier, strict) = currentPolicy()
        if (!FreeTierContentPolicy.shouldSyncCategory(PolicyProvider.YOUTUBE_MUSIC, tier, MediaContentCategory.PLAYLISTS, strict)) {
            return@withContext emptyList()
        }
        val raw = postInnerTube("browse", JSONObject().put("browseId", "FEmusic_liked_playlists")) ?: return@withContext emptyList()
        parsePlaylists(raw)
    }

    suspend fun fetchHistory(): List<PlaybackTrack> = withContext(Dispatchers.IO) {
        if (vault.readPrivacy().incognitoMode) return@withContext emptyList()
        val session = vault.readYouTube() ?: return@withContext emptyList()
        if (!session.hasSession) return@withContext emptyList()
        val (tier, strict) = currentPolicy()
        val raw = postInnerTube("browse", JSONObject().put("browseId", "FEmusic_history")) ?: return@withContext emptyList()
        parseTrackList(raw, 40, tier, strict)
    }

    suspend fun search(query: String, limit: Int = 25): List<PlaybackTrack> = withContext(Dispatchers.IO) {
        val clean = query.trim()
        if (clean.isEmpty()) return@withContext emptyList()
        val (tier, strict) = currentPolicy()
        val payload = JSONObject()
            .put("query", clean)
            .put("params", SONGS_FILTER_PARAMS)
        val raw = postInnerTube("search", payload) ?: return@withContext emptyList()
        parseTrackList(raw, limit, tier, strict)
    }

    suspend fun fetchSearchSuggestions(query: String): List<String> = withContext(Dispatchers.IO) {
        val clean = query.trim()
        if (clean.isEmpty()) return@withContext emptyList()
        val raw = postInnerTube("music/get_search_suggestions", JSONObject().put("input", clean))
            ?: return@withContext emptyList()
        parseSuggestions(raw)
    }

    suspend fun fetchUpNextAndRelated(videoId: String, limit: Int = 25): List<PlaybackTrack> = withContext(Dispatchers.IO) {
        val clean = videoId.trim().takeIf { YT_ID_RE.matches(it) } ?: return@withContext emptyList()
        val (tier, strict) = currentPolicy()
        val payload = JSONObject()
            .put("videoId", clean)
            .put("enablePersistentPlaylistPanel", true)
            .put("isAudioOnly", true)
        val raw = postInnerTube("next", payload) ?: return@withContext emptyList()
        parseTrackList(raw, limit, tier, strict).filterNot { it.id == clean }
    }

    suspend fun setTrackLiked(videoId: String, liked: Boolean): Boolean = withContext(Dispatchers.IO) {
        val clean = videoId.trim().takeIf { YT_ID_RE.matches(it) } ?: return@withContext false
        if (vault.readYouTube()?.hasSession != true) return@withContext false
        val endpoint = if (liked) "like/like" else "like/removelike"
        val payload = JSONObject().put("target", JSONObject().put("videoId", clean))
        postInnerTube(endpoint, payload) != null
    }

    suspend fun createPlaylist(title: String, description: String = ""): DirectPlaylistSummary? = withContext(Dispatchers.IO) {
        val clean = title.trim()
        if (clean.isBlank() || vault.readYouTube()?.hasSession != true) return@withContext null
        val payload = JSONObject()
            .put("title", clean)
            .put("description", description.trim())
            .put("privacyStatus", "PRIVATE")
        val raw = postInnerTube("playlist/create", payload) ?: return@withContext null
        val id = runCatching { JSONObject(raw).optString("playlistId").trim() }.getOrNull().orEmpty()
        if (id.isBlank()) null else DirectPlaylistSummary(id = id, title = clean, provider = "youtube_music")
    }

    suspend fun editPlaylistTracks(
        playlistId: String,
        addVideoIds: List<String> = emptyList(),
        removeSetVideoIds: List<Pair<String, String>> = emptyList(),
    ): Boolean = withContext(Dispatchers.IO) {
        val cleanPl = playlistId.trim()
        if (cleanPl.isBlank() || vault.readYouTube()?.hasSession != true) return@withContext false
        val actions = JSONArray()
        addVideoIds.filter { YT_ID_RE.matches(it) }.forEach { vid ->
            actions.put(JSONObject().put("action", "ACTION_ADD_VIDEO").put("addedVideoId", vid))
        }
        removeSetVideoIds.forEach { (vid, setVid) ->
            if (vid.isNotBlank() && setVid.isNotBlank()) {
                actions.put(
                    JSONObject()
                        .put("action", "ACTION_REMOVE_VIDEO")
                        .put("removedVideoId", vid)
                        .put("setVideoId", setVid),
                )
            }
        }
        if (actions.length() == 0) return@withContext false
        val payload = JSONObject().put("playlistId", cleanPl).put("actions", actions)
        postInnerTube("browse/edit_playlist", payload) != null
    }

    private fun postInnerTube(endpoint: String, extraBody: JSONObject, maxRetries: Int = 2): String? {
        var attempt = 0
        while (attempt <= maxRetries) {
            val visitor = ensureVisitorData(forceRefresh = attempt > 0)
            val body = JSONObject(extraBody.toString()).apply {
                put("context", buildContext(visitor))
            }
            val req = buildRequest("$baseUrl/youtubei/v1/$endpoint?prettyPrint=false", body, visitor)
            val result = runCatching {
                http.newCall(req).execute().use { resp ->
                    if (resp.code == 400 && attempt < maxRetries) {
                        visitorRef.set(null)
                        return@use RETRY_SENTINEL
                    }
                    if (!resp.isSuccessful) null else resp.body?.string()
                }
            }.getOrNull()
            if (result !== RETRY_SENTINEL) return result
            attempt++
        }
        return null
    }

    private fun ensureVisitorData(forceRefresh: Boolean = false): String? {
        val now = System.currentTimeMillis()
        if (!forceRefresh) {
            visitorRef.get()?.let { (v, exp) -> if (now < exp && v.isNotBlank()) return v }
        }
        val payload = JSONObject().put("context", buildContext(null))
        val req = buildRequest("$baseUrl/youtubei/v1/visitor_id?prettyPrint=false", payload, null)
        val fetched = runCatching {
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                JSONObject(resp.body?.string().orEmpty())
                    .optJSONObject("responseContext")
                    ?.optString("visitorData")
                    ?.takeIf { it.isNotBlank() }
            }
        }.getOrNull()
        if (fetched != null) visitorRef.set(fetched to (now + 30L * 60_000L))
        return fetched
    }

    private fun buildRequest(url: String, body: JSONObject, visitorData: String?): Request {
        val builder = Request.Builder()
            .url(url)
            .header("User-Agent", WEB_UA)
            .header("Origin", baseUrl)
            .header("Referer", "$baseUrl/")
            .header("X-YouTube-Client-Name", "67")
            .header("X-YouTube-Client-Version", CLIENT_VERSION)
        if (!visitorData.isNullOrBlank()) builder.header("X-Goog-Visitor-Id", visitorData)
        val session = vault.readYouTube()
        if (session != null && session.hasSession) {
            if (session.accessToken.isNotBlank() && session.isAccessTokenValid) {
                builder.header("Authorization", "Bearer ${session.accessToken}")
            } else if (session.cookieHeader.isNotBlank()) {
                builder.header("Cookie", session.cookieHeader)
                val sapisid = vault.extractSapisid(session.cookieHeader)
                if (sapisid.isNotBlank()) {
                    builder.header("Authorization", computeSapisidHash(sapisid, baseUrl))
                }
            }
            if (session.pageIdToken.isNotBlank()) {
                builder.header("X-Goog-PageId", session.pageIdToken)
            }
        }
        return builder.post(body.toString().toRequestBody(jsonMedia)).build()
    }

    private fun buildContext(visitorData: String?): JSONObject = JSONObject().put(
        "client",
        JSONObject().apply {
            put("clientName", "WEB_REMIX")
            put("clientVersion", CLIENT_VERSION)
            put("hl", "en")
            put("gl", "US")
            if (!visitorData.isNullOrBlank()) put("visitorData", visitorData)
        },
    )

    private fun currentPolicy(): Pair<AccountTier, Boolean> {
        val tier = vault.readYouTube()?.effectiveTier ?: AccountTier.ANONYMOUS
        return tier to vault.readPrivacy().strictFreeTierFiltering
    }

    internal fun computeSapisidHash(
        sapisid: String,
        origin: String = YTM_BASE,
        epochSeconds: Long = System.currentTimeMillis() / 1000L,
    ): String {
        val input = "$epochSeconds $sapisid $origin"
        val digest = MessageDigest.getInstance("SHA-1").digest(input.toByteArray(Charsets.UTF_8))
        val hex = digest.joinToString("") { "%02x".format(it) }
        return "SAPISIDHASH ${epochSeconds}_$hex"
    }

    internal fun parseAccountProfile(existing: YouTubeSessionData, rawJson: String): YouTubeSessionData {
        val low = rawJson.lowercase()
        val hasPremium = low.contains("premium") && !low.contains("get music premium") && !low.contains("try youtube premium")
        val header = runCatching {
            JSONObject(rawJson).optJSONArray("actions")?.optJSONObject(0)
                ?.optJSONObject("openPopupAction")?.optJSONObject("popup")
                ?.optJSONObject("multiPageMenuRenderer")?.optJSONObject("header")
                ?.optJSONObject("activeAccountHeaderRenderer")
        }.getOrNull()
        val name = readText(header?.optJSONObject("accountName")).ifBlank { existing.displayName }
        val avatar = extractLastThumb(header?.optJSONObject("accountPhoto")?.optJSONArray("thumbnails"))
            .ifBlank { existing.avatarUrl }
        val tier = FreeTierContentPolicy.detectYouTubeTier(hasPremiumBadge = hasPremium, isSignedIn = existing.hasSession)
        return existing.copy(displayName = name, avatarUrl = avatar, tier = tier, tierCheckedAtEpochMs = System.currentTimeMillis())
    }

    internal fun parseHomeShelves(rawJson: String, tier: AccountTier, strict: Boolean): List<MediaHubShelf> {
        val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return emptyList()
        val shelves = mutableListOf<MediaHubShelf>()
        collectShelves(root, shelves, tier, strict)
        return shelves.filter { it.items.isNotEmpty() }.distinctBy { it.title }
    }

    internal fun parseTrackList(rawJson: String, limit: Int, tier: AccountTier, strict: Boolean): List<PlaybackTrack> {
        val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return emptyList()
        val out = mutableListOf<PlaybackTrack>()
        collectResponsiveItems(root, out, limit, tier, strict)
        return out.distinctBy { it.id }.take(limit)
    }

    internal fun parsePlaylists(rawJson: String): List<DirectPlaylistSummary> {
        val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return emptyList()
        val out = mutableListOf<DirectPlaylistSummary>()
        collectPlaylistCards(root, out)
        return out.distinctBy { it.id }
    }

    internal fun parseSuggestions(rawJson: String): List<String> {
        val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return emptyList()
        val out = mutableListOf<String>()
        collectSuggestions(root, out)
        return out.distinct().take(12)
    }

    private fun collectShelves(node: Any?, out: MutableList<MediaHubShelf>, tier: AccountTier, strict: Boolean) {
        if (node == null || out.size >= 16) return
        when (node) {
            is JSONObject -> {
                node.optJSONObject("musicCarouselShelfRenderer")?.let { shelf ->
                    val title = readText(shelf.optJSONObject("header")?.optJSONObject("musicCarouselShelfBasicHeaderRenderer")?.optJSONObject("title"))
                        .ifBlank { "Recommended" }
                    val tracks = mutableListOf<PlaybackTrack>()
                    collectResponsiveItems(shelf.optJSONArray("contents"), tracks, 20, tier, strict)
                    if (tracks.isNotEmpty()) {
                        out += MediaHubShelf("ytm_${title.lowercase().replace(Regex("[^a-z0-9]+"), "_")}", title, items = tracks.map(::toMediaHubTrack))
                    }
                    return
                }
                val keys = node.keys()
                while (keys.hasNext()) collectShelves(node.opt(keys.next()), out, tier, strict)
            }
            is JSONArray -> for (i in 0 until node.length()) collectShelves(node.opt(i), out, tier, strict)
        }
    }

    private fun collectResponsiveItems(node: Any?, out: MutableList<PlaybackTrack>, limit: Int, tier: AccountTier, strict: Boolean) {
        if (node == null || out.size >= limit) return
        when (node) {
            is JSONObject -> {
                node.optJSONObject("musicResponsiveListItemRenderer")?.let { r ->
                    parseResponsiveItem(r, tier, strict)?.let { out += it }
                    return
                }
                node.optJSONObject("musicTwoRowItemRenderer")?.let { r ->
                    parseTwoRowItem(r, tier, strict)?.let { out += it }
                    return
                }
                val keys = node.keys()
                while (keys.hasNext() && out.size < limit) collectResponsiveItems(node.opt(keys.next()), out, limit, tier, strict)
            }
            is JSONArray -> for (i in 0 until node.length()) {
                if (out.size >= limit) break
                collectResponsiveItems(node.opt(i), out, limit, tier, strict)
            }
        }
    }

    private fun collectPlaylistCards(node: Any?, out: MutableList<DirectPlaylistSummary>) {
        if (node == null || out.size >= 40) return
        when (node) {
            is JSONObject -> {
                node.optJSONObject("musicTwoRowItemRenderer")?.let { r ->
                    val browseId = r.optJSONObject("navigationEndpoint")?.optJSONObject("browseEndpoint")?.optString("browseId").orEmpty()
                    if (browseId.startsWith("VL") || browseId.startsWith("PL")) {
                        val title = readText(r.optJSONObject("title")).ifBlank { return@let }
                        val thumb = extractLastThumb(r.optJSONObject("thumbnailRenderer")?.optJSONObject("musicThumbnailRenderer")?.optJSONObject("thumbnail")?.optJSONArray("thumbnails"))
                        out += DirectPlaylistSummary(id = browseId.removePrefix("VL"), title = title, provider = "youtube_music", artworkUrl = thumb)
                        return
                    }
                }
                val keys = node.keys()
                while (keys.hasNext()) collectPlaylistCards(node.opt(keys.next()), out)
            }
            is JSONArray -> for (i in 0 until node.length()) collectPlaylistCards(node.opt(i), out)
        }
    }

    private fun collectSuggestions(node: Any?, out: MutableList<String>) {
        if (node == null || out.size >= 15) return
        when (node) {
            is JSONObject -> {
                node.optJSONObject("searchSuggestionRenderer")?.let { r ->
                    val q = r.optJSONObject("navigationEndpoint")?.optJSONObject("searchEndpoint")?.optString("query")
                        ?.takeIf { it.isNotBlank() } ?: readText(r.optJSONObject("suggestion"))
                    if (q.isNotBlank()) out += q
                    return
                }
                val keys = node.keys()
                while (keys.hasNext()) collectSuggestions(node.opt(keys.next()), out)
            }
            is JSONArray -> for (i in 0 until node.length()) collectSuggestions(node.opt(i), out)
        }
    }

    private fun parseResponsiveItem(obj: JSONObject, tier: AccountTier, strict: Boolean): PlaybackTrack? {
        val rawStr = obj.toString().lowercase()
        val membersOnly = rawStr.contains("members only") || rawStr.contains("sponsors_only")
        val paid = rawStr.contains("requires purchase") || rawStr.contains("music_premium")
        if (!FreeTierContentPolicy.shouldShowItem(PolicyProvider.YOUTUBE_MUSIC, tier, isPaid = paid, isMembersOnly = membersOnly, strictFreeTierFiltering = strict)) {
            return null
        }
        val vid = obj.optJSONObject("playlistItemData")?.optString("videoId").orEmpty()
            .ifBlank { obj.optJSONObject("navigationEndpoint")?.optJSONObject("watchEndpoint")?.optString("videoId").orEmpty() }
        if (!YT_ID_RE.matches(vid)) return null
        val cols = obj.optJSONArray("flexColumns") ?: return null
        val title = readText(cols.optJSONObject(0)?.optJSONObject("musicResponsiveListItemFlexColumnRenderer")?.optJSONObject("text")).ifBlank { return null }
        val meta = readText(cols.optJSONObject(1)?.optJSONObject("musicResponsiveListItemFlexColumnRenderer")?.optJSONObject("text"))
        val parts = meta.split(" • ").map { it.trim() }.filter { it.isNotEmpty() }
        val artist = parts.firstOrNull { !it.equals("Song", true) && !it.equals("Video", true) }.orEmpty()
        val durStr = parts.lastOrNull { it.matches(Regex("""\d+:\d+(?::\d+)?""")) }.orEmpty()
        val art = extractLastThumb(obj.optJSONObject("thumbnail")?.optJSONObject("musicThumbnailRenderer")?.optJSONObject("thumbnail")?.optJSONArray("thumbnails"))
        return PlaybackTrack(id = vid, uri = "$baseUrl/watch?v=$vid", title = title, artist = artist, artworkUrl = art, durationMs = parseDurationMs(durStr), source = "youtube_music")
    }

    private fun parseTwoRowItem(obj: JSONObject, tier: AccountTier, strict: Boolean): PlaybackTrack? {
        val vid = obj.optJSONObject("navigationEndpoint")?.optJSONObject("watchEndpoint")?.optString("videoId").orEmpty()
        if (!YT_ID_RE.matches(vid)) return null
        val rawStr = obj.toString().lowercase()
        val membersOnly = rawStr.contains("members only") || rawStr.contains("sponsors_only")
        if (!FreeTierContentPolicy.shouldShowItem(PolicyProvider.YOUTUBE_MUSIC, tier, isMembersOnly = membersOnly, strictFreeTierFiltering = strict)) {
            return null
        }
        val title = readText(obj.optJSONObject("title")).ifBlank { return null }
        val artist = readText(obj.optJSONObject("subtitle")).substringBefore(" • ").trim()
        val art = extractLastThumb(obj.optJSONObject("thumbnailRenderer")?.optJSONObject("musicThumbnailRenderer")?.optJSONObject("thumbnail")?.optJSONArray("thumbnails"))
        return PlaybackTrack(id = vid, uri = "$baseUrl/watch?v=$vid", title = title, artist = artist, artworkUrl = art, source = "youtube_music")
    }

    private fun readText(obj: JSONObject?): String {
        if (obj == null) return ""
        val simple = obj.optString("simpleText").trim()
        if (simple.isNotEmpty()) return simple
        val runs = obj.optJSONArray("runs") ?: return ""
        return buildString { for (i in 0 until runs.length()) append(runs.optJSONObject(i)?.optString("text").orEmpty()) }.trim()
    }

    private fun extractLastThumb(arr: JSONArray?): String =
        if (arr == null || arr.length() == 0) "" else arr.optJSONObject(arr.length() - 1)?.optString("url").orEmpty()

    private fun parseDurationMs(raw: String): Long {
        if (raw.isBlank()) return 0L
        val segs = raw.split(':').mapNotNull { it.toLongOrNull() }
        return when (segs.size) {
            2 -> (segs[0] * 60 + segs[1]) * 1000L
            3 -> (segs[0] * 3600 + segs[1] * 60 + segs[2]) * 1000L
            else -> 0L
        }
    }

    private fun toMediaHubTrack(t: PlaybackTrack): MediaHubTrack = MediaHubTrack(
        id = t.id, title = t.title, artist = t.artist, album = t.album,
        artworkUrl = t.artworkUrl, durationMs = t.durationMs, provider = MusicSourceProvider.YOUTUBE_MUSIC,
        streamHintUrl = t.uri, videoId = t.id,
    )

    companion object {
        private const val YTM_BASE = "https://music.youtube.com"
        private const val CLIENT_VERSION = "1.20250101.01.00"
        private const val SONGS_FILTER_PARAMS = "EgWKAQIIAWoMEAMQBBAJEAoQBRAREBU="
        private const val WEB_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/134.0.0.0 Safari/537.36"
        private const val RETRY_SENTINEL = "__RETRY_400__"
        private val YT_ID_RE = Regex("""^[A-Za-z0-9_-]{11}$""")
    }
}
