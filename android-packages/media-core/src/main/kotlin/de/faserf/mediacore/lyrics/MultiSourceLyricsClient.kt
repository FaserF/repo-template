// SPDX-License-Identifier: MIT
package de.faserf.mediacore.lyrics

import de.faserf.ecosystem.http.FaserfHttpPool
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

enum class LyricsSource {
    CACHE,
    LYRICS_PLUS,
    BETTER_LYRICS,
    LRCLIB,
    AMLL,
    NETEASE,
}

data class MultiSourceLyricsResult(
    val source: LyricsSource,
    val syncedLrc: String,
    val plainLyrics: String,
    val lines: List<SyncedLyricLine>,
    val isSynced: Boolean,
)

/**
 * Clean-room multi-source lyrics waterfall:
 * Offline Disk Cache -> LyricsPlus -> BetterLyrics -> LRCLIB -> AMLL -> NetEase.
 */
class MultiSourceLyricsClient(
    private val http: OkHttpClient = FaserfHttpPool.client(connectTimeoutMs = 6_000, readTimeoutMs = 10_000),
    private val lrclib: LrclibLyricsClient = LrclibLyricsClient(http),
    private val cacheDir: File? = null,
) {
    private val lrcRegex = Regex("""\[(\d{1,2}):(\d{2})(?:\.(\d{1,3}))?]""")

    suspend fun fetchLyrics(
        title: String,
        artist: String,
        album: String = "",
        durationMs: Long = 0L,
    ): MultiSourceLyricsResult? = withContext(Dispatchers.IO) {
        val cleanTitle = title.trim()
        if (cleanTitle.isEmpty()) return@withContext null

        readFromCache(cleanTitle, artist)?.let { return@withContext it }

        val fetchers: List<Pair<LyricsSource, suspend () -> MultiSourceLyricsResult?>> = listOf(
            LyricsSource.LYRICS_PLUS to { fetchLyricsPlus(cleanTitle, artist, album, durationMs) },
            LyricsSource.BETTER_LYRICS to { fetchBetterLyrics(cleanTitle, artist, album, durationMs) },
            LyricsSource.LRCLIB to { fetchLrclib(cleanTitle, artist, album, durationMs) },
            LyricsSource.AMLL to { fetchAmllFallback(cleanTitle, artist) },
            LyricsSource.NETEASE to { fetchNetEase(cleanTitle, artist) },
        )

        for ((_, fn) in fetchers) {
            val res = runCatching { fn() }.getOrNull()
            if (res != null && res.lines.isNotEmpty()) {
                writeToCache(cleanTitle, artist, res)
                return@withContext res
            }
        }
        null
    }

    private suspend fun fetchLrclib(
        title: String,
        artist: String,
        album: String,
        durationMs: Long,
    ): MultiSourceLyricsResult? {
        val hit = lrclib.fetchLyrics(title, artist, album, durationMs) ?: return null
        return MultiSourceLyricsResult(
            source = LyricsSource.LRCLIB,
            syncedLrc = hit.syncedLrc,
            plainLyrics = hit.plainLyrics,
            lines = hit.lines,
            isSynced = hit.isSynced,
        )
    }

    private fun fetchLyricsPlus(
        title: String,
        artist: String,
        album: String,
        durationMs: Long,
    ): MultiSourceLyricsResult? {
        val q = buildList {
            add("title=${enc(title)}")
            if (artist.isNotBlank()) add("artist=${enc(artist)}")
            if (album.isNotBlank()) add("album=${enc(album)}")
            if (durationMs > 0L) add("duration=${durationMs / 1000L}")
        }.joinToString("&")
        val body = httpGet("$LYRICS_PLUS_BASE/v2/lyrics/get?$q") ?: return null
        return parseLyricsPlusJson(body)
    }

    private fun fetchBetterLyrics(
        title: String,
        artist: String,
        album: String,
        durationMs: Long,
    ): MultiSourceLyricsResult? {
        val q = buildList {
            add("s=${enc(title)}")
            if (artist.isNotBlank()) add("a=${enc(artist)}")
            if (album.isNotBlank()) add("al=${enc(album)}")
            if (durationMs > 0L) add("d=${durationMs / 1000L}")
        }.joinToString("&")
        val body = httpGet("$BETTER_LYRICS_BASE/getLyrics?$q") ?: return null
        return runCatching {
            val obj = JSONObject(body)
            val lrc = obj.optString("lrc").ifBlank { obj.optString("ttml") }
            if (lrc.isBlank()) null else parsePlainOrLrc(lrc, LyricsSource.BETTER_LYRICS)
        }.getOrNull()
    }

    private fun fetchAmllFallback(title: String, artist: String): MultiSourceLyricsResult? {
        val slug = sanitizeKey(listOf(artist, title).filter { it.isNotBlank() }.joinToString(" "))
        if (slug.isBlank()) return null
        val body = httpGet("$AMLL_INDEX_BASE/search?q=${enc("$artist $title".trim())}") ?: return null
        return parseLyricsPlusJson(body)?.copy(source = LyricsSource.AMLL)
            ?: parsePlainOrLrc(body, LyricsSource.AMLL)
    }

    private fun fetchNetEase(title: String, artist: String): MultiSourceLyricsResult? {
        val q = enc("$artist $title".trim())
        val searchBody = httpGet("$NETEASE_BASE/api/search/get/web?s=$q&type=1&limit=3") ?: return null
        val songId = runCatching {
            JSONObject(searchBody)
                .optJSONObject("result")
                ?.optJSONArray("songs")
                ?.optJSONObject(0)
                ?.optLong("id", 0L)
                ?: 0L
        }.getOrDefault(0L)
        if (songId <= 0L) return null
        val lyricBody = httpGet("$NETEASE_BASE/api/song/lyric?id=$songId&lv=1&tv=-1") ?: return null
        return parseNetEaseLyricJson(lyricBody)
    }

    private fun httpGet(url: String): String? = runCatching {
        val req = Request.Builder().url(url).header("User-Agent", USER_AGENT).get().build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) null else resp.body?.string()
        }
    }.getOrNull()

    internal fun parseLyricsPlusJson(raw: String): MultiSourceLyricsResult? = runCatching {
        val root = JSONObject(raw)
        val arr = root.optJSONArray("lyrics") ?: root.optJSONArray("lines") ?: return@runCatching null
        if (arr.length() == 0) return@runCatching null
        val parsed = mutableListOf<SyncedLyricLine>()
        val lrcLines = mutableListOf<String>()
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val text = item.optString("text").ifBlank { item.optString("words") }.trim()
            if (text.isEmpty()) continue
            val start = item.optLong("time", item.optLong("startTimeMs", -1L)).coerceAtLeast(0L)
            val dur = item.optLong("duration", 0L).coerceAtLeast(0L)
            val end = if (dur > 0L) start + dur else start + 3_500L
            parsed.add(SyncedLyricLine(startMs = start, endMs = end, text = text))
            lrcLines.add("${formatLrcTag(start)}$text")
        }
        if (parsed.isEmpty()) return@runCatching null
        val normalized = parsed.sortedBy { it.startMs }.mapIndexed { idx, line ->
            val nextStart = parsed.getOrNull(idx + 1)?.startMs
            val end = nextStart?.takeIf { it > line.startMs } ?: line.endMs
            line.copy(endMs = end)
        }
        val synced = lrcLines.joinToString("\n")
        MultiSourceLyricsResult(
            source = LyricsSource.LYRICS_PLUS,
            syncedLrc = synced,
            plainLyrics = normalized.joinToString("\n") { it.text },
            lines = normalized,
            isSynced = normalized.any { it.startMs > 0L },
        )
    }.getOrNull()

    internal fun parseNetEaseLyricJson(raw: String): MultiSourceLyricsResult? = runCatching {
        val obj = JSONObject(raw)
        val lrc = obj.optJSONObject("lrc")?.optString("lyric").orEmpty().trim()
        if (lrc.isEmpty()) null else parsePlainOrLrc(lrc, LyricsSource.NETEASE)
    }.getOrNull()

    internal fun parsePlainOrLrc(raw: String, source: LyricsSource): MultiSourceLyricsResult? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        val timed = mutableListOf<Pair<Long, String>>()
        for (line in trimmed.lineSequence()) {
            val matches = lrcRegex.findAll(line).toList()
            if (matches.isEmpty()) continue
            val text = line.replace(lrcRegex, "").trim()
            if (text.isEmpty()) continue
            for (m in matches) {
                val mins = m.groupValues[1].toLongOrNull() ?: 0L
                val secs = m.groupValues[2].toLongOrNull() ?: 0L
                val frac = m.groupValues[3]
                val ms = when (frac.length) {
                    0 -> 0L
                    1 -> frac.toLong() * 100L
                    2 -> frac.toLong() * 10L
                    else -> frac.take(3).toLong()
                }
                timed.add((mins * 60_000L + secs * 1_000L + ms) to text)
            }
        }
        if (timed.isNotEmpty()) {
            val sorted = timed.sortedBy { it.first }
            val lines = sorted.mapIndexed { idx, (start, text) ->
                val end = sorted.getOrNull(idx + 1)?.first?.coerceAtLeast(start + 500L) ?: (start + 4_000L)
                SyncedLyricLine(startMs = start, endMs = end, text = text)
            }
            return MultiSourceLyricsResult(
                source = source,
                syncedLrc = trimmed,
                plainLyrics = lines.joinToString("\n") { it.text },
                lines = lines,
                isSynced = true,
            )
        }
        val plainLines = trimmed.lines().map(String::trim).filter { it.isNotEmpty() && !it.startsWith("<") }
        if (plainLines.isEmpty()) return null
        val lines = plainLines.mapIndexed { idx, text ->
            val start = idx * 3_000L
            SyncedLyricLine(startMs = start, endMs = start + 3_000L, text = text)
        }
        return MultiSourceLyricsResult(
            source = source,
            syncedLrc = "",
            plainLyrics = plainLines.joinToString("\n"),
            lines = lines,
            isSynced = false,
        )
    }

    internal fun cacheFileFor(title: String, artist: String): File? {
        val dir = cacheDir ?: return null
        val key = sanitizeKey("${artist}__${title}")
        if (key.isBlank()) return null
        return File(dir, "$key.lrc")
    }

    private fun readFromCache(title: String, artist: String): MultiSourceLyricsResult? {
        val file = cacheFileFor(title, artist) ?: return null
        if (!file.exists() || file.length() == 0L) return null
        val text = runCatching { file.readText(StandardCharsets.UTF_8) }.getOrNull().orEmpty()
        return parsePlainOrLrc(text, LyricsSource.CACHE)
    }

    private fun writeToCache(title: String, artist: String, result: MultiSourceLyricsResult) {
        val dir = cacheDir ?: return
        val file = cacheFileFor(title, artist) ?: return
        val content = result.syncedLrc.ifBlank { result.plainLyrics }
        if (content.isBlank()) return
        runCatching {
            if (!dir.exists()) dir.mkdirs()
            val tmp = File(dir, "${file.name}.tmp")
            tmp.writeText(content, StandardCharsets.UTF_8)
            tmp.renameTo(file)
        }
    }

    private fun formatLrcTag(ms: Long): String {
        val safe = ms.coerceAtLeast(0L)
        val totalSec = safe / 1000L
        return "[%02d:%02d.%02d]".format(totalSec / 60L, totalSec % 60L, (safe % 1000L) / 10L)
    }

    private fun sanitizeKey(raw: String): String =
        raw.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_').take(80)

    private fun enc(value: String): String = URLEncoder.encode(value, "UTF-8").replace("+", "%20")

    companion object {
        private const val LYRICS_PLUS_BASE = "https://lyricsplus.prjktla.my.id"
        private const val BETTER_LYRICS_BASE = "https://lyrics-api.boidu.dev"
        private const val AMLL_INDEX_BASE = "https://amlldb.bikonoo.com"
        private const val NETEASE_BASE = "https://music.163.com"
        private const val USER_AGENT = "Cevlon/1.0 (https://github.com/FaserF/Cevlon)"
    }
}
