// SPDX-License-Identifier: MIT
package de.faserf.mediacore.providers

import de.faserf.ecosystem.http.FaserfHttpPool
import de.faserf.mediacore.auth.AccountTier
import de.faserf.mediacore.auth.FreeTierContentPolicy
import de.faserf.mediacore.auth.MediaContentCategory
import de.faserf.mediacore.auth.MusicCredentialVault
import de.faserf.mediacore.auth.PolicyProvider
import de.faserf.mediacore.auth.SpotifySessionData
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
import java.net.URLEncoder

/** Minimal provider-agnostic playlist summary returned by direct Spotify/YTM clients. */
data class DirectPlaylistSummary(
    val id: String,
    val title: String,
    val provider: String,
    val trackCount: Int = 0,
    val artworkUrl: String = "",
    val isEditable: Boolean = true,
)

/**
 * Clean-room on-device Spotify Web Player / Web API client backed by [MusicCredentialVault].
 * Supports `sp_dc` token exchange, account tier detection, Free-tier non-free content skipping,
 * Home/Library/Search reads, and Like/Playlist CRUD without a companion server.
 */
class DirectSpotifyClient(
    private val vault: MusicCredentialVault,
    private val http: OkHttpClient = FaserfHttpPool.client(connectTimeoutMs = 8_000, readTimeoutMs = 15_000),
    private val webPlayerBaseUrl: String = WEB_PLAYER_BASE,
    private val apiBaseUrl: String = API_BASE,
) {
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()

    suspend fun ensureAccessToken(forceRefresh: Boolean = false): String? = withContext(Dispatchers.IO) {
        val current = vault.readSpotify() ?: return@withContext null
        if (!forceRefresh && current.isAccessTokenValid) return@withContext current.accessToken
        if (current.spDc.isBlank()) return@withContext current.accessToken.takeIf { it.isNotBlank() }

        val req = Request.Builder()
            .url("$webPlayerBaseUrl/get_access_token?reason=transport&productType=web_player")
            .header("User-Agent", WEB_UA)
            .header("Cookie", "sp_dc=${current.spDc}")
            .header("Accept", "application/json")
            .get()
            .build()

        runCatching {
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val parsed = parseTokenExchange(resp.body?.string().orEmpty()) ?: return@use null
                vault.saveSpotify(
                    current.copy(
                        accessToken = parsed.first,
                        expiresAtEpochMs = parsed.second,
                    ),
                )
                parsed.first
            }
        }.getOrNull()
    }

    suspend fun refreshAccountProfile(): SpotifySessionData? = withContext(Dispatchers.IO) {
        val current = vault.readSpotify() ?: return@withContext null
        val token = ensureAccessToken() ?: return@withContext null
        val refreshed = vault.readSpotify() ?: current
        val json = getJson("$apiBaseUrl/v1/me", token) ?: return@withContext null
        val updated = parseAccountProfile(refreshed, json)
        vault.saveSpotify(updated)
        updated
    }

    suspend fun fetchHomeShelves(): List<MediaHubShelf> = withContext(Dispatchers.IO) {
        val token = ensureAccessToken() ?: return@withContext emptyList()
        val (tier, strict) = currentPolicy()
        val shelves = mutableListOf<MediaHubShelf>()

        if (FreeTierContentPolicy.shouldSyncCategory(PolicyProvider.SPOTIFY, tier, MediaContentCategory.MUSIC_TRACKS, strict)) {
            getJson("$apiBaseUrl/v1/me/player/recently-played?limit=20", token)?.let { body ->
                val items = parseRecentlyPlayed(body).filter { allowTrack(it, tier, strict) }
                if (items.isNotEmpty()) {
                    shelves += MediaHubShelf("sp_recent", "Recently Played", items = items.map(::toMediaHubTrack))
                }
            }
            getJson("$apiBaseUrl/v1/me/top/tracks?limit=20&time_range=short_term", token)?.let { body ->
                val items = parseSimpleTrackItems(body).filter { allowTrack(it, tier, strict) }
                if (items.isNotEmpty()) {
                    shelves += MediaHubShelf("sp_top", "Your Top Tracks", items = items.map(::toMediaHubTrack))
                }
            }
            fetchLikedTracks(limit = 20).takeIf { it.isNotEmpty() }?.let { liked ->
                shelves += MediaHubShelf("sp_liked", "Liked Songs", items = liked.map(::toMediaHubTrack))
            }
        }
        if (FreeTierContentPolicy.shouldSyncCategory(PolicyProvider.SPOTIFY, tier, MediaContentCategory.ALBUMS_ARTISTS, strict)) {
            shelves += fetchSavedAlbums(limit = 15)
        }
        shelves
    }

    suspend fun fetchLikedTracks(limit: Int = 2000): List<PlaybackTrack> = withContext(Dispatchers.IO) {
        val token = ensureAccessToken() ?: return@withContext emptyList()
        val (tier, strict) = currentPolicy()
        val maxItems = limit.coerceIn(1, 2000)
        val collected = mutableListOf<PlaybackTrack>()
        var nextUrl: String? = "$apiBaseUrl/v1/me/tracks?limit=${minOf(50, maxItems)}"
        var pages = 0
        while (!nextUrl.isNullOrBlank() && collected.size < maxItems && pages < 45) {
            val body = getJson(nextUrl, token) ?: break
            collected += parseSavedTracks(body).filter { allowTrack(it, tier, strict) }
            nextUrl = runCatching { JSONObject(body).optString("next").takeIf { it.isNotBlank() && it != "null" } }.getOrNull()
            pages++
        }
        collected.distinctBy { it.id }.take(maxItems)
    }

    suspend fun fetchUserPlaylists(limit: Int = 200): List<DirectPlaylistSummary> = withContext(Dispatchers.IO) {
        val token = ensureAccessToken() ?: return@withContext emptyList()
        val (tier, strict) = currentPolicy()
        if (!FreeTierContentPolicy.shouldSyncCategory(PolicyProvider.SPOTIFY, tier, MediaContentCategory.PLAYLISTS, strict)) {
            return@withContext emptyList()
        }
        val maxItems = limit.coerceIn(1, 200)
        val collected = mutableListOf<DirectPlaylistSummary>()
        var nextUrl: String? = "$apiBaseUrl/v1/me/playlists?limit=${minOf(50, maxItems)}"
        var pages = 0
        while (!nextUrl.isNullOrBlank() && collected.size < maxItems && pages < 10) {
            val body = getJson(nextUrl, token) ?: break
            collected += parsePlaylists(body)
            nextUrl = runCatching { JSONObject(body).optString("next").takeIf { it.isNotBlank() && it != "null" } }.getOrNull()
            pages++
        }
        collected.distinctBy { it.id }.take(maxItems)
    }

    suspend fun fetchPlaylistTracks(playlistId: String, limit: Int = 2000): List<PlaybackTrack> = withContext(Dispatchers.IO) {
        val cleanId = playlistId.trim().takeIf { it.isNotEmpty() } ?: return@withContext emptyList()
        val token = ensureAccessToken() ?: return@withContext emptyList()
        val (tier, strict) = currentPolicy()
        val maxItems = limit.coerceIn(1, 2000)
        val collected = mutableListOf<PlaybackTrack>()
        var nextUrl: String? = "$apiBaseUrl/v1/playlists/${URLEncoder.encode(cleanId, "UTF-8")}/tracks?limit=${minOf(100, maxItems)}"
        var pages = 0
        while (!nextUrl.isNullOrBlank() && collected.size < maxItems && pages < 25) {
            val body = getJson(nextUrl, token) ?: break
            collected += parsePlaylistTracks(body).filter { allowTrack(it, tier, strict) }
            nextUrl = runCatching { JSONObject(body).optString("next").takeIf { it.isNotBlank() && it != "null" } }.getOrNull()
            pages++
        }
        collected.distinctBy { it.id }.take(maxItems)
    }

    suspend fun fetchSavedAlbums(limit: Int = 30): List<MediaHubShelf> = withContext(Dispatchers.IO) {
        val token = ensureAccessToken() ?: return@withContext emptyList()
        val body = getJson("$apiBaseUrl/v1/me/albums?limit=${limit.coerceIn(1, 50)}", token) ?: return@withContext emptyList()
        val items = parseSavedAlbums(body)
        if (items.isEmpty()) emptyList() else listOf(MediaHubShelf("sp_albums", "Saved Albums", items = items.map(::toMediaHubTrack)))
    }

    suspend fun search(query: String, limit: Int = 25): List<PlaybackTrack> = withContext(Dispatchers.IO) {
        val clean = query.trim()
        if (clean.isEmpty()) return@withContext emptyList()
        val token = ensureAccessToken() ?: return@withContext emptyList()
        val (tier, strict) = currentPolicy()
        val rawTypes = listOf("track", "album", "artist", "playlist", "audiobook")
        val filteredTypes = FreeTierContentPolicy.filterSpotifySearchTypes(rawTypes, tier, strict)
        val typeParam = filteredTypes.joinToString(",").ifBlank { "track" }
        val q = URLEncoder.encode(clean, "UTF-8")
        val body = getJson("$apiBaseUrl/v1/search?q=$q&type=$typeParam&limit=${limit.coerceIn(1, 50)}", token)
            ?: return@withContext emptyList()
        parseSearchTracks(body, tier, strict)
    }

    suspend fun setTrackLiked(trackId: String, liked: Boolean): Boolean = withContext(Dispatchers.IO) {
        val clean = normalizeTrackId(trackId)
        if (clean.isBlank()) return@withContext false
        val token = ensureAccessToken() ?: return@withContext false
        val url = "$apiBaseUrl/v1/me/tracks?ids=${URLEncoder.encode(clean, "UTF-8")}"
        val builder = Request.Builder().url(url).header("Authorization", "Bearer $token").header("User-Agent", WEB_UA)
        val req = if (liked) builder.put("{}".toRequestBody(jsonMedia)).build() else builder.delete().build()
        executeOk(req)
    }

    suspend fun createPlaylist(name: String, description: String = "", isPublic: Boolean = false): DirectPlaylistSummary? =
        withContext(Dispatchers.IO) {
            val cleanName = name.trim()
            if (cleanName.isBlank()) return@withContext null
            val token = ensureAccessToken() ?: return@withContext null
            val payload = JSONObject()
                .put("name", cleanName)
                .put("description", description.trim())
                .put("public", isPublic)
            val req = Request.Builder()
                .url("$apiBaseUrl/v1/me/playlists")
                .header("Authorization", "Bearer $token")
                .header("User-Agent", WEB_UA)
                .post(payload.toString().toRequestBody(jsonMedia))
                .build()
            runCatching {
                http.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use null
                    val obj = JSONObject(resp.body?.string().orEmpty())
                    parsePlaylistObj(obj)
                }
            }.getOrNull()
        }

    suspend fun addTracksToPlaylist(playlistId: String, trackIds: List<String>): Boolean = withContext(Dispatchers.IO) {
        val cleanPl = playlistId.trim()
        val uris = trackIds.mapNotNull { normalizeTrackId(it).takeIf(String::isNotBlank)?.let { id -> "spotify:track:$id" } }
        if (cleanPl.isBlank() || uris.isEmpty()) return@withContext false
        val token = ensureAccessToken() ?: return@withContext false
        val payload = JSONObject().put("uris", JSONArray(uris))
        val req = Request.Builder()
            .url("$apiBaseUrl/v1/playlists/${URLEncoder.encode(cleanPl, "UTF-8")}/tracks")
            .header("Authorization", "Bearer $token")
            .header("User-Agent", WEB_UA)
            .post(payload.toString().toRequestBody(jsonMedia))
            .build()
        executeOk(req)
    }

    suspend fun removeTracksFromPlaylist(playlistId: String, trackIds: List<String>): Boolean = withContext(Dispatchers.IO) {
        val cleanPl = playlistId.trim()
        val tracks = JSONArray()
        trackIds.mapNotNull { normalizeTrackId(it).takeIf(String::isNotBlank) }.forEach { id ->
            tracks.put(JSONObject().put("uri", "spotify:track:$id"))
        }
        if (cleanPl.isBlank() || tracks.length() == 0) return@withContext false
        val token = ensureAccessToken() ?: return@withContext false
        val payload = JSONObject().put("tracks", tracks)
        val req = Request.Builder()
            .url("$apiBaseUrl/v1/playlists/${URLEncoder.encode(cleanPl, "UTF-8")}/tracks")
            .header("Authorization", "Bearer $token")
            .header("User-Agent", WEB_UA)
            .delete(payload.toString().toRequestBody(jsonMedia))
            .build()
        executeOk(req)
    }

    private fun currentPolicy(): Pair<AccountTier, Boolean> {
        val tier = vault.readSpotify()?.effectiveTier ?: AccountTier.ANONYMOUS
        return tier to vault.readPrivacy().strictFreeTierFiltering
    }

    private fun allowTrack(track: PlaybackTrack, tier: AccountTier, strict: Boolean): Boolean =
        FreeTierContentPolicy.shouldShowItem(
            provider = PolicyProvider.SPOTIFY,
            tier = tier,
            isAudiobook = track.uri.contains(":audiobook:") || track.uri.contains("/audiobook/"),
            isGatedEpisode = track.uri.contains(":episode:") && strict && tier == AccountTier.FREE,
            strictFreeTierFiltering = strict,
        )

    private fun getJson(url: String, token: String): String? {
        val req = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $token")
            .header("User-Agent", WEB_UA)
            .header("Accept", "application/json")
            .get()
            .build()
        return runCatching {
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) null else resp.body?.string()
            }
        }.getOrNull()
    }

    private fun executeOk(req: Request): Boolean = runCatching {
        http.newCall(req).execute().use { it.isSuccessful }
    }.getOrDefault(false)

    internal fun parseTokenExchange(rawJson: String): Pair<String, Long>? = runCatching {
        val obj = JSONObject(rawJson)
        val token = obj.optString("accessToken").trim().takeIf { it.isNotEmpty() } ?: return@runCatching null
        val exp = obj.optLong("accessTokenExpirationTimestampMs", System.currentTimeMillis() + 3_600_000L)
        token to exp
    }.getOrNull()

    internal fun parseAccountProfile(existing: SpotifySessionData, rawJson: String): SpotifySessionData {
        val obj = runCatching { JSONObject(rawJson) }.getOrNull() ?: return existing
        val tier = FreeTierContentPolicy.detectSpotifyTier(obj.optString("product"))
        val images = obj.optJSONArray("images")
        val avatar = images?.optJSONObject(0)?.optString("url").orEmpty().ifBlank { existing.avatarUrl }
        return existing.copy(
            displayName = obj.optString("display_name").ifBlank { existing.displayName },
            avatarUrl = avatar,
            tier = if (tier != AccountTier.UNKNOWN) tier else existing.tier,
            isPremium = tier == AccountTier.PREMIUM,
            tierCheckedAtEpochMs = System.currentTimeMillis(),
        )
    }

    internal fun parseRecentlyPlayed(rawJson: String): List<PlaybackTrack> =
        parseWrappedTrackItems(rawJson, "track").distinctBy { it.id }

    internal fun parseSavedTracks(rawJson: String): List<PlaybackTrack> =
        parseWrappedTrackItems(rawJson, "track")

    internal fun parsePlaylistTracks(rawJson: String): List<PlaybackTrack> =
        parseWrappedTrackItems(rawJson, "track")

    internal fun parseSimpleTrackItems(rawJson: String): List<PlaybackTrack> {
        val items = runCatching { JSONObject(rawJson).optJSONArray("items") }.getOrNull() ?: return emptyList()
        return (0 until items.length()).mapNotNull { parseTrackObj(items.optJSONObject(it)) }
    }

    internal fun parseSavedAlbums(rawJson: String): List<PlaybackTrack> {
        val items = runCatching { JSONObject(rawJson).optJSONArray("items") }.getOrNull() ?: return emptyList()
        return (0 until items.length()).mapNotNull { i ->
            val album = items.optJSONObject(i)?.optJSONObject("album") ?: return@mapNotNull null
            val id = album.optString("id").trim().takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val artists = extractArtists(album.optJSONArray("artists"))
            PlaybackTrack(
                id = id,
                uri = album.optString("uri").ifBlank { "spotify:album:$id" },
                title = album.optString("name"),
                artist = artists,
                album = album.optString("name"),
                artworkUrl = extractLargestImage(album.optJSONArray("images")),
                source = "spotify",
            )
        }
    }

    internal fun parsePlaylists(rawJson: String): List<DirectPlaylistSummary> {
        val items = runCatching { JSONObject(rawJson).optJSONArray("items") }.getOrNull() ?: return emptyList()
        return (0 until items.length()).mapNotNull { parsePlaylistObj(items.optJSONObject(it)) }
    }

    internal fun parseSearchTracks(rawJson: String, tier: AccountTier, strict: Boolean): List<PlaybackTrack> {
        val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return emptyList()
        val tracksArr = root.optJSONObject("tracks")?.optJSONArray("items") ?: JSONArray()
        val out = mutableListOf<PlaybackTrack>()
        for (i in 0 until tracksArr.length()) {
            val obj = tracksArr.optJSONObject(i) ?: continue
            val isPaidOrBlocked = obj.optBoolean("is_playable", true).not() && tier == AccountTier.FREE
            if (!FreeTierContentPolicy.shouldShowItem(PolicyProvider.SPOTIFY, tier, isPaid = isPaidOrBlocked, strictFreeTierFiltering = strict)) {
                continue
            }
            parseTrackObj(obj)?.let { out += it }
        }
        return out
    }

    private fun parseWrappedTrackItems(rawJson: String, field: String): List<PlaybackTrack> {
        val items = runCatching { JSONObject(rawJson).optJSONArray("items") }.getOrNull() ?: return emptyList()
        return (0 until items.length()).mapNotNull { i ->
            val wrapper = items.optJSONObject(i) ?: return@mapNotNull null
            val tObj = wrapper.optJSONObject(field) ?: wrapper
            if (tObj.optString("type").equals("audiobook", true) || tObj.optString("type").equals("episode", true)) {
                val (tier, strict) = currentPolicy()
                val isBook = tObj.optString("type").equals("audiobook", true)
                if (!FreeTierContentPolicy.shouldShowItem(PolicyProvider.SPOTIFY, tier, isAudiobook = isBook, isGatedEpisode = !isBook, strictFreeTierFiltering = strict)) {
                    return@mapNotNull null
                }
            }
            parseTrackObj(tObj)
        }
    }

    private fun parseTrackObj(obj: JSONObject?): PlaybackTrack? {
        if (obj == null) return null
        val id = obj.optString("id").trim().takeIf { it.isNotEmpty() } ?: return null
        val title = obj.optString("name").trim().takeIf { it.isNotEmpty() } ?: return null
        val album = obj.optJSONObject("album")
        return PlaybackTrack(
            id = id,
            uri = obj.optString("uri").ifBlank { "spotify:track:$id" },
            title = title,
            artist = extractArtists(obj.optJSONArray("artists")),
            album = album?.optString("name").orEmpty(),
            artworkUrl = extractLargestImage(album?.optJSONArray("images")),
            durationMs = obj.optLong("duration_ms", 0L),
            source = "spotify",
            isrc = obj.optJSONObject("external_ids")?.optString("isrc").orEmpty(),
        )
    }

    private fun parsePlaylistObj(obj: JSONObject?): DirectPlaylistSummary? {
        if (obj == null) return null
        val id = obj.optString("id").trim().takeIf { it.isNotEmpty() } ?: return null
        val title = obj.optString("name").trim().takeIf { it.isNotEmpty() } ?: return null
        return DirectPlaylistSummary(
            id = id,
            title = title,
            provider = "spotify",
            trackCount = obj.optJSONObject("tracks")?.optInt("total", 0) ?: 0,
            artworkUrl = extractLargestImage(obj.optJSONArray("images")),
            isEditable = true,
        )
    }

    private fun extractArtists(arr: JSONArray?): String {
        if (arr == null) return ""
        return (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.optString("name")?.trim()?.takeIf(String::isNotEmpty) }
            .joinToString(", ")
    }

    private fun extractLargestImage(arr: JSONArray?): String {
        if (arr == null || arr.length() == 0) return ""
        return arr.optJSONObject(0)?.optString("url").orEmpty()
    }

    private fun normalizeTrackId(raw: String): String =
        raw.trim().substringAfterLast("spotify:track:").substringAfterLast("/track/").substringBefore('?')

    private fun toMediaHubTrack(t: PlaybackTrack): MediaHubTrack = MediaHubTrack(
        id = t.id,
        title = t.title,
        artist = t.artist,
        album = t.album,
        artworkUrl = t.artworkUrl,
        durationMs = t.durationMs,
        provider = MusicSourceProvider.SPOTIFY,
        streamHintUrl = t.uri,
        isrc = t.isrc,
    )

    companion object {
        private const val WEB_PLAYER_BASE = "https://open.spotify.com"
        private const val API_BASE = "https://api.spotify.com"
        private const val WEB_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/134.0.0.0 Safari/537.36"
    }
}
