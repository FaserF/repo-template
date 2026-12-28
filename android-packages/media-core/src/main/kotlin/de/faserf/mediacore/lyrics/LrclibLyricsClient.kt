// SPDX-License-Identifier: MIT
package de.faserf.mediacore.lyrics

import de.faserf.ecosystem.http.FaserfHttpPool
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

data class LrclibLyricsResult(
    val syncedLrc: String,
    val plainLyrics: String,
    val lines: List<SyncedLyricLine>,
    val isSynced: Boolean,
)

/**
 * Pure-JVM LRCLIB synced lyrics client providing zero-auth LRC fallback
 * whenever Jellyfin or Media Hub lyrics are unavailable.
 */
class LrclibLyricsClient(
    private val http: OkHttpClient = FaserfHttpPool.client(connectTimeoutMs = 6_000, readTimeoutMs = 10_000),
) {
    private val lrcTimestampRegex = Regex("""\[(\d{1,2}):(\d{2})(?:\.(\d{1,3}))?]""")

    suspend fun fetchLyrics(
        title: String,
        artist: String,
        album: String = "",
        durationMs: Long = 0L,
    ): LrclibLyricsResult? = withContext(Dispatchers.IO) {
        val cleanTitle = title.trim()
        if (cleanTitle.isEmpty()) return@withContext null
        val params = buildList {
            add("track_name=${enc(cleanTitle)}")
            if (artist.isNotBlank()) add("artist_name=${enc(artist.trim())}")
            if (album.isNotBlank()) add("album_name=${enc(album.trim())}")
            if (durationMs > 0L) add("duration=${durationMs / 1000L}")
        }.joinToString("&")
        fetchObject("$LRCLIB_BASE/api/get?$params")?.let { return@withContext it }
        val q = enc(listOf(artist, cleanTitle).filter { it.isNotBlank() }.joinToString(" "))
        fetchFirstFromSearch("$LRCLIB_BASE/api/search?q=$q")
    }

    private fun fetchObject(url: String): LrclibLyricsResult? = runCatching {
        val req = Request.Builder().url(url).header("User-Agent", USER_AGENT).get().build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@use null
            parseEntry(JSONObject(resp.body?.string().orEmpty()))
        }
    }.getOrNull()

    private fun fetchFirstFromSearch(url: String): LrclibLyricsResult? = runCatching {
        val req = Request.Builder().url(url).header("User-Agent", USER_AGENT).get().build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@use null
            val arr = JSONArray(resp.body?.string().orEmpty())
            var plainFallback: LrclibLyricsResult? = null
            for (i in 0 until arr.length()) {
                val parsed = arr.optJSONObject(i)?.let(::parseEntry) ?: continue
                if (parsed.isSynced) return@use parsed
                if (plainFallback == null) plainFallback = parsed
            }
            plainFallback
        }
    }.getOrNull()

    internal fun parseEntry(obj: JSONObject): LrclibLyricsResult? {
        val synced = obj.optString("syncedLyrics").trim()
        val plain = obj.optString("plainLyrics").trim()
        if (synced.isEmpty() && plain.isEmpty()) return null
        val parsedLines = if (synced.isNotEmpty()) parseLrc(synced) else plain.lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .mapIndexed { idx, txt ->
                val start = idx * 3_000L
                SyncedLyricLine(startMs = start, endMs = start + 3_000L, text = txt)
            }
        return LrclibLyricsResult(
            syncedLrc = synced,
            plainLyrics = plain,
            lines = parsedLines,
            isSynced = synced.isNotEmpty() && parsedLines.isNotEmpty(),
        )
    }

    internal fun parseLrc(rawLrc: String): List<SyncedLyricLine> {
        val raw = mutableListOf<Pair<Long, String>>()
        for (rawLine in rawLrc.lineSequence()) {
            val matches = lrcTimestampRegex.findAll(rawLine).toList()
            if (matches.isEmpty()) continue
            val text = rawLine.replace(lrcTimestampRegex, "").trim()
            if (text.isEmpty()) continue
            for (m in matches) {
                val mins = m.groupValues[1].toLongOrNull() ?: 0L
                val secs = m.groupValues[2].toLongOrNull() ?: 0L
                val fracRaw = m.groupValues[3]
                val ms = when (fracRaw.length) {
                    0 -> 0L
                    1 -> fracRaw.toLong() * 100L
                    2 -> fracRaw.toLong() * 10L
                    else -> fracRaw.take(3).toLong()
                }
                raw.add((mins * 60_000L + secs * 1_000L + ms) to text)
            }
        }
        val sorted = raw.sortedBy { it.first }
        return sorted.mapIndexed { idx, (start, text) ->
            val end = sorted.getOrNull(idx + 1)?.first?.coerceAtLeast(start + 500L) ?: (start + 4_000L)
            SyncedLyricLine(startMs = start, endMs = end, text = text)
        }
    }

    private fun enc(value: String): String = URLEncoder.encode(value, "UTF-8").replace("+", "%20")

    companion object {
        private const val LRCLIB_BASE = "https://lrclib.net"
        private const val USER_AGENT = "Cevlon/1.0 (https://github.com/FaserF/Cevlon)"
    }
}
