// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediacore.metadata

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap

/** Enriched artist portrait & MusicBrainz identity fetched from keyless public APIs. */
data class EnrichedArtistInfo(
    val name: String,
    val pictureUrl: String = "",
    val genres: List<String> = emptyList(),
    val musicBrainzId: String = "",
    val source: String = "",
)

/** Keyless Deezer + MusicBrainz artist metadata enrichment client with in-memory cache. */
object ArtistMetadataClient {
    private val cache = ConcurrentHashMap<String, EnrichedArtistInfo>()

    fun parseDeezerArtistJson(rawJson: String, fallbackName: String): EnrichedArtistInfo? = runCatching {
        val data = JSONObject(rawJson).optJSONArray("data") ?: return null
        if (data.length() == 0) return null
        val first = data.getJSONObject(0)
        val pic = first.optString("picture_xl")
            .ifBlank { first.optString("picture_big") }
            .ifBlank { first.optString("picture_medium") }
        EnrichedArtistInfo(
            name = first.optString("name", fallbackName).ifBlank { fallbackName },
            pictureUrl = pic,
            source = "deezer",
        )
    }.getOrNull()

    fun parseMusicBrainzArtistJson(rawJson: String, fallbackName: String): EnrichedArtistInfo? = runCatching {
        val artists = JSONObject(rawJson).optJSONArray("artists") ?: return null
        if (artists.length() == 0) return null
        val first = artists.getJSONObject(0)
        val tagsArr = first.optJSONArray("tags") ?: JSONArray()
        val genres = buildList {
            for (i in 0 until minOf(tagsArr.length(), 4)) {
                val n = tagsArr.optJSONObject(i)?.optString("name").orEmpty().trim()
                if (n.isNotEmpty()) add(n)
            }
        }
        EnrichedArtistInfo(
            name = first.optString("name", fallbackName).ifBlank { fallbackName },
            genres = genres,
            musicBrainzId = first.optString("id"),
            source = "musicbrainz",
        )
    }.getOrNull()

    /** Blocking lookup intended for `Dispatchers.IO`. */
    fun fetchEnrichedArtist(artistName: String): EnrichedArtistInfo? {
        val clean = artistName.trim()
        if (clean.isEmpty()) return null
        val key = clean.lowercase()
        cache[key]?.let { return it }

        val encoded = URLEncoder.encode(clean, "UTF-8")
        val deezer = httpGet("https://api.deezer.com/search/artist?q=$encoded&limit=1")
            ?.let { parseDeezerArtistJson(it, clean) }
        val mb = httpGet("https://musicbrainz.org/ws/2/artist/?query=artist:$encoded&fmt=json&limit=1")
            ?.let { parseMusicBrainzArtistJson(it, clean) }
        val merged = when {
            deezer != null && mb != null -> deezer.copy(
                genres = mb.genres,
                musicBrainzId = mb.musicBrainzId,
                source = "deezer+musicbrainz",
            )
            else -> deezer ?: mb
        }
        if (merged != null) cache[key] = merged
        return merged
    }

    private fun httpGet(url: String): String? = runCatching {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 4_000
            readTimeout = 6_000
            setRequestProperty("User-Agent", "CevlonMedia/1.0 (https://github.com/FaserF/Cevlon)")
        }
        try {
            if (conn.responseCode !in 200..299) null
            else conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }.getOrNull()
}

/** Portable versioned backup snapshot of Music stats, bookmarks, offsets, smart playlists & Audio Lab. */
data class MusicStateBackupSnapshot(
    val schemaVersion: Int = 1,
    val exportedAtMs: Long = System.currentTimeMillis(),
    val playEventsJson: String = "[]",
    val bookmarksJson: String = "[]",
    val lyricsOffsetsJson: String = "{}",
    val smartPlaylistsJson: String = "[]",
    val audioLabJson: String = "{}",
)

object MusicStateBackupCodec {
    fun encode(snapshot: MusicStateBackupSnapshot): String = JSONObject()
        .put("schema_version", snapshot.schemaVersion)
        .put("exported_at_ms", snapshot.exportedAtMs)
        .put("play_events", runCatching { JSONArray(snapshot.playEventsJson) }.getOrDefault(JSONArray()))
        .put("bookmarks", runCatching { JSONArray(snapshot.bookmarksJson) }.getOrDefault(JSONArray()))
        .put("lyrics_offsets", runCatching { JSONObject(snapshot.lyricsOffsetsJson) }.getOrDefault(JSONObject()))
        .put("smart_playlists", runCatching { JSONArray(snapshot.smartPlaylistsJson) }.getOrDefault(JSONArray()))
        .put("audio_lab", runCatching { JSONObject(snapshot.audioLabJson) }.getOrDefault(JSONObject()))
        .toString(2)

    fun decode(rawJson: String): MusicStateBackupSnapshot? = runCatching {
        val obj = JSONObject(rawJson)
        val version = obj.optInt("schema_version", 1)
        if (version < 1) return null
        MusicStateBackupSnapshot(
            schemaVersion = version,
            exportedAtMs = obj.optLong("exported_at_ms", 0L),
            playEventsJson = obj.optJSONArray("play_events")?.toString() ?: "[]",
            bookmarksJson = obj.optJSONArray("bookmarks")?.toString() ?: "[]",
            lyricsOffsetsJson = obj.optJSONObject("lyrics_offsets")?.toString() ?: "{}",
            smartPlaylistsJson = obj.optJSONArray("smart_playlists")?.toString() ?: "[]",
            audioLabJson = obj.optJSONObject("audio_lab")?.toString() ?: "{}",
        )
    }.getOrNull()
}
