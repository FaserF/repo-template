package de.faserf.mediacore.sync

import org.json.JSONArray
import org.json.JSONObject

/**
 * Pure JSON/LRC/SponsorBlock parsers for Media Hub multi-provider responses.
 */
object MediaHubProviderParsers {
    private val LRC_TIMESTAMP_REGEX = Regex("""\[(\d{1,2}):(\d{2})(?:[.:](\d{1,3}))?]""")
    private val VIDEO_ID_PARAM_REGEX = Regex("""(?:v=|youtu\.be/|shorts/)([A-Za-z0-9_-]{11})""")

    fun parseTrack(obj: JSONObject, defaultProvider: String = ""): MediaHubTrack? {
        val title = firstNonBlank(obj, "title", "name")
        if (title.isEmpty()) return null
        val rawProvider = firstNonBlank(obj, "provider", "source", "extension_id").ifEmpty { defaultProvider }
        val provider = MusicSourceProvider.fromRaw(rawProvider)
        val id = firstNonBlank(obj, "uri", "id", "track_id", "video_id").ifEmpty {
            "$rawProvider:${title.lowercase()}:${firstNonBlank(obj, "artist", "author").lowercase()}"
        }
        val artist = firstNonBlank(obj, "artist", "subtitle", "author").ifEmpty { "Unknown Artist" }
        val artwork = firstNonBlank(obj, "artwork", "artwork_url", "image", "cover", "thumbnail")
        val durationMs = parseDurationMs(obj)
        val streamHint = firstNonBlank(obj, "stream_url", "url", "audio_url")
        val videoId = extractVideoId(obj, id, streamHint)
        return MediaHubTrack(
            id = id,
            title = title,
            artist = artist,
            album = firstNonBlank(obj, "album", "album_name"),
            subtitle = firstNonBlank(obj, "subtitle"),
            artworkUrl = artwork,
            durationMs = durationMs,
            provider = provider,
            rawProvider = rawProvider,
            itemType = firstNonBlank(obj, "type", "item_type").ifEmpty { "track" },
            isrc = firstNonBlank(obj, "isrc"),
            quality = firstNonBlank(obj, "quality", "format"),
            streamHintUrl = streamHint,
            hasLyrics = obj.optBoolean("has_lyrics", false) || obj.optBoolean("lyrics_available", false),
            isLiked = obj.optBoolean("liked", obj.optBoolean("is_liked", false)),
            videoId = videoId,
        )
    }

    fun parseSearchResult(json: String, fallbackQuery: String = ""): MediaHubSearchResult {
        val root = runCatching { JSONObject(json) }.getOrNull()
            ?: return MediaHubSearchResult(query = fallbackQuery)
        val query = root.optString("query", fallbackQuery)
        val items = mutableListOf<MediaHubTrack>()
        val seenKeys = mutableSetOf<String>()

        fun addTrack(track: MediaHubTrack?) {
            if (track == null) return
            val key = "${track.provider.apiKey}::${track.title.lowercase()}::${track.artist.lowercase()}"
            if (seenKeys.add(key)) items += track
        }

        val itemsArr = root.optJSONArray("items")
        if (itemsArr != null) {
            for (i in 0 until itemsArr.length()) {
                val itemObj = itemsArr.optJSONObject(i) ?: continue
                addTrack(parseTrack(itemObj))
            }
        }
        if (items.isEmpty()) {
            val resultsArr = root.optJSONArray("results")
            if (resultsArr != null) {
                parseNestedResults(resultsArr).forEach(::addTrack)
            }
        }

        val rawSources = mutableListOf<String>()
        val sourcesArr = root.optJSONArray("sources")
        if (sourcesArr != null) {
            for (i in 0 until sourcesArr.length()) {
                val src = sourcesArr.optString(i).trim()
                if (src.isNotEmpty() && src !in rawSources) rawSources += src
            }
        }
        if (rawSources.isEmpty()) {
            items.map { it.rawProvider.ifEmpty { it.provider.apiKey } }
                .distinct()
                .forEach { rawSources += it }
        }
        val providers = rawSources.map { MusicSourceProvider.fromRaw(it) }
            .filter { it != MusicSourceProvider.ALL }
            .ifEmpty { items.map { it.provider }.distinct() }
            .distinct()
        return MediaHubSearchResult(
            query = query,
            sources = providers,
            rawSources = rawSources,
            items = items,
        )
    }

    fun parseShelves(json: String): List<MediaHubShelf> {
        val root = runCatching { JSONObject(json) }.getOrNull() ?: return emptyList()
        val shelves = mutableListOf<MediaHubShelf>()
        parseShelfArray(root.optJSONArray("shelves"), shelves)

        val bridgeObj = root.optJSONObject("bridge")
        if (bridgeObj != null) {
            parseSectionedObject(bridgeObj, "bridge", MusicSourceProvider.SPOTIFY.apiKey, shelves)
        }
        val extArr = root.optJSONArray("extensions")
        if (extArr != null) {
            for (i in 0 until extArr.length()) {
                val ext = extArr.optJSONObject(i) ?: continue
                val extId = firstNonBlank(ext, "extension_name", "extension_id").ifEmpty { "extension" }
                val resArr = ext.optJSONArray("result")
                if (resArr != null) {
                    parseShelfArray(resArr, shelves, defaultIdPrefix = extId, defaultProvider = extId)
                    continue
                }
                val resObj = ext.optJSONObject("result")
                if (resObj != null) {
                    parseSectionedObject(resObj, extId, extId, shelves)
                }
            }
        }
        val directTracks = parseTrackArray(root.optJSONArray("tracks"), "")
            .ifEmpty { parseTrackArray(root.optJSONArray("items"), "") }
        if (shelves.isEmpty() && directTracks.isNotEmpty()) {
            val id = firstNonBlank(root, "id", "section").ifEmpty { "library" }
            val title = firstNonBlank(root, "title", "name").ifEmpty { id.replaceFirstChar(Char::uppercase) }
            shelves += MediaHubShelf(id = id, title = title, items = directTracks)
        }
        return shelves
    }

    fun parseHistory(json: String): MediaHubHistoryResult {
        val root = runCatching { JSONObject(json) }.getOrNull() ?: return MediaHubHistoryResult()
        val recent = parseTrackArray(root.optJSONArray("items"))
            .ifEmpty { parseTrackArray(root.optJSONArray("recent")) }
        val liked = parseTrackArray(root.optJSONArray("liked")).map { it.copy(isLiked = true) }
        return MediaHubHistoryResult(recent = recent, liked = liked)
    }

    fun parseLyrics(json: String, trackId: String = ""): MediaHubLyrics? {
        val root = runCatching { JSONObject(json) }.getOrNull() ?: return null
        val structured = extractBestLyricsObject(root)
        if (structured != null) {
            val linesArr = structured.optJSONArray("lines")
            if (linesArr != null && linesArr.length() > 0) {
                val lines = parseLyricsLines(linesArr)
                val synced = lines.any { it.isSynced }
                return MediaHubLyrics(
                    trackId = structured.optString("track_id", trackId),
                    provider = firstNonBlank(structured, "provider", "extension_id", "source"),
                    isSynced = synced,
                    offsetMs = structured.optInt("offset_ms", 0),
                    lines = lines,
                    plainText = lines.joinToString("\n") { it.text },
                    meanings = structured.optString("meanings", ""),
                )
            }
            val lrcText = firstNonBlank(structured, "synced_lyrics", "syncedLyrics", "lrc")
            if (lrcText.isNotEmpty()) {
                val parsed = parseLrc(lrcText)
                if (parsed.isNotEmpty()) {
                    return MediaHubLyrics(
                        trackId = structured.optString("track_id", trackId),
                        provider = firstNonBlank(structured, "provider", "extension_id", "source"),
                        isSynced = true,
                        offsetMs = structured.optInt("offset_ms", 0),
                        lines = parsed,
                        plainText = parsed.joinToString("\n") { it.text },
                    )
                }
            }
            val plain = firstNonBlank(structured, "plain_lyrics", "plainLyrics", "lyrics", "text")
            if (plain.isNotEmpty()) {
                val lines = plain.lines().map { LyricsLine(startMs = -1L, text = it) }
                return MediaHubLyrics(
                    trackId = structured.optString("track_id", trackId),
                    provider = firstNonBlank(structured, "provider", "extension_id", "source"),
                    isSynced = false,
                    lines = lines,
                    plainText = plain,
                )
            }
        }
        return null
    }

    fun parseLrc(lrcText: String): List<LyricsLine> {
        val rawLines = mutableListOf<Pair<Long, String>>()
        for (line in lrcText.lineSequence()) {
            val matches = LRC_TIMESTAMP_REGEX.findAll(line).toList()
            if (matches.isEmpty()) continue
            val content = line.substring(matches.last().range.last + 1).trim()
            if (content.isEmpty()) continue
            for (m in matches) {
                val min = m.groupValues[1].toLongOrNull() ?: 0L
                val sec = m.groupValues[2].toLongOrNull() ?: 0L
                val fracRaw = m.groupValues[3]
                val ms = when (fracRaw.length) {
                    1 -> (fracRaw.toLongOrNull() ?: 0L) * 100L
                    2 -> (fracRaw.toLongOrNull() ?: 0L) * 10L
                    3 -> fracRaw.toLongOrNull() ?: 0L
                    else -> 0L
                }
                rawLines += ((min * 60_000L) + (sec * 1_000L) + ms) to content
            }
        }
        val sorted = rawLines.sortedBy { it.first }
        return sorted.mapIndexed { idx, (start, text) ->
            val end = sorted.getOrNull(idx + 1)?.first ?: (start + 4_000L)
            LyricsLine(startMs = start, endMs = end.coerceAtLeast(start), text = text)
        }
    }

    fun parseSponsorSegments(json: String): List<SkipSegment> {
        val arr = runCatching { JSONArray(json) }.getOrNull() ?: return emptyList()
        val out = mutableListOf<SkipSegment>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val seg = obj.optJSONArray("segment")
            val startMs: Long
            val endMs: Long
            if (seg != null && seg.length() >= 2) {
                startMs = (seg.optDouble(0, 0.0) * 1000.0).toLong().coerceAtLeast(0L)
                endMs = (seg.optDouble(1, 0.0) * 1000.0).toLong().coerceAtLeast(startMs)
            } else {
                startMs = (obj.optDouble("start_sec", 0.0) * 1000.0).toLong().coerceAtLeast(0L)
                endMs = (obj.optDouble("end_sec", 0.0) * 1000.0).toLong().coerceAtLeast(startMs)
            }
            if (endMs <= startMs) continue
            out += SkipSegment(
                category = obj.optString("category", "sponsor"),
                startMs = startMs,
                endMs = endMs,
                uuid = firstNonBlank(obj, "UUID", "uuid"),
                actionType = firstNonBlank(obj, "actionType", "action_type").ifEmpty { "skip" },
            )
        }
        return out
    }

    fun parseStringMap(obj: JSONObject?): Map<String, String> {
        if (obj == null) return emptyMap()
        val map = linkedMapOf<String, String>()
        val keys = obj.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            val value = obj.optString(key, "")
            if (key.isNotBlank() && value.isNotBlank()) map[key] = value
        }
        return map
    }

    fun parseTrackArray(arr: JSONArray?, defaultProvider: String = ""): List<MediaHubTrack> {
        if (arr == null) return emptyList()
        val out = mutableListOf<MediaHubTrack>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            parseTrack(obj, defaultProvider)?.let { out += it }
        }
        return out
    }

    private fun parseNestedResults(arr: JSONArray): List<MediaHubTrack> {
        val out = mutableListOf<MediaHubTrack>()
        for (i in 0 until arr.length()) {
            val entry = arr.optJSONObject(i) ?: continue
            val extId = firstNonBlank(entry, "extension_name", "extension_id").ifEmpty { "extension" }
            val resArr = entry.optJSONArray("result")
            if (resArr != null) {
                for (j in 0 until resArr.length()) {
                    val item = resArr.optJSONObject(j) ?: continue
                    val sub = item.optJSONArray("items")
                    if (sub != null) {
                        val subProv = item.optString("title", extId)
                        out += parseTrackArray(sub, subProv)
                    } else {
                        parseTrack(item, extId)?.let { out += it }
                    }
                }
                continue
            }
            val resObj = entry.optJSONObject("result") ?: continue
            for (key in listOf("items", "tracks", "results")) {
                out += parseTrackArray(resObj.optJSONArray(key), extId)
            }
        }
        return out
    }

    private fun parseShelfArray(
        arr: JSONArray?,
        out: MutableList<MediaHubShelf>,
        defaultIdPrefix: String = "shelf",
        defaultProvider: String = "",
    ) {
        if (arr == null) return
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val items = parseTrackArray(obj.optJSONArray("items"), defaultProvider)
            if (items.isEmpty()) continue
            val title = firstNonBlank(obj, "title", "name").ifEmpty { "Shelf ${i + 1}" }
            val id = firstNonBlank(obj, "id").ifEmpty { "$defaultIdPrefix-${i + 1}" }
            out += MediaHubShelf(
                id = id,
                title = title,
                layout = firstNonBlank(obj, "layout", "type").ifEmpty { "horizontal" },
                items = items,
            )
        }
    }

    private fun parseSectionedObject(
        obj: JSONObject,
        prefix: String,
        defaultProvider: String,
        out: MutableList<MediaHubShelf>,
    ) {
        parseShelfArray(obj.optJSONArray("shelves"), out, prefix, defaultProvider)
        for (key in listOf("playlists", "liked", "albums", "artists", "items", "tracks")) {
            val items = parseTrackArray(obj.optJSONArray(key), defaultProvider)
            if (items.isNotEmpty()) {
                out += MediaHubShelf(
                    id = "$prefix-$key",
                    title = key.replaceFirstChar(Char::uppercase),
                    items = items,
                )
            }
        }
    }

    private fun extractBestLyricsObject(root: JSONObject): JSONObject? {
        val candidates = mutableListOf<JSONObject>()
        val directLines = root.optJSONArray("lines")
        if (directLines != null && directLines.length() > 0) return root
        val arr = root.optJSONArray("lyrics")
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val entry = arr.optJSONObject(i) ?: continue
                val res = entry.optJSONObject("result")
                if (res != null) {
                    val copy = JSONObject(res.toString())
                    if (!copy.has("provider")) {
                        copy.put("provider", firstNonBlank(entry, "extension_name", "extension_id"))
                    }
                    candidates += copy
                } else {
                    candidates += entry
                }
            }
        } else {
            val plain = firstNonBlank(root, "synced_lyrics", "syncedLyrics", "lrc", "plain_lyrics", "lyrics", "text")
            if (plain.isNotEmpty()) return root
        }
        return candidates.maxByOrNull { scoreLyrics(it) }
    }

    private fun scoreLyrics(obj: JSONObject): Int {
        val lines = obj.optJSONArray("lines")
        if (lines != null && lines.length() > 0) {
            val hasSyllables = (0 until lines.length()).any {
                (lines.optJSONObject(it)?.optJSONArray("syllables")?.length() ?: 0) > 0
            }
            return if (hasSyllables) 300 + lines.length() else 200 + lines.length()
        }
        return when {
            firstNonBlank(obj, "synced_lyrics", "syncedLyrics", "lrc").isNotEmpty() -> 150
            firstNonBlank(obj, "plain_lyrics", "plainLyrics", "lyrics", "text").isNotEmpty() -> 50
            else -> 0
        }
    }

    private fun parseLyricsLines(arr: JSONArray): List<LyricsLine> = buildList {
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val text = firstNonBlank(obj, "original", "text", "line")
            val syllArr = obj.optJSONArray("syllables")
            val syllables = if (syllArr != null) {
                buildList {
                    for (j in 0 until syllArr.length()) {
                        val s = syllArr.optJSONObject(j) ?: continue
                        add(
                            LyricsSyllable(
                                text = s.optString("text", ""),
                                startMs = s.optLong("start_ms", 0L),
                                endMs = s.optLong("end_ms", 0L),
                            ),
                        )
                    }
                }
            } else {
                emptyList()
            }
            add(
                LyricsLine(
                    startMs = obj.optLong("start_ms", -1L),
                    endMs = obj.optLong("end_ms", 0L),
                    text = text,
                    romanization = obj.optString("romanization", ""),
                    translation = obj.optString("translation", ""),
                    syllables = syllables,
                ),
            )
        }
    }

    private fun parseDurationMs(obj: JSONObject): Long {
        val explicitMs = obj.optLong("duration_ms", 0L)
        if (explicitMs > 0L) return explicitMs
        val durSec = obj.optDouble("duration_s", Double.NaN)
        if (!durSec.isNaN() && durSec > 0.0) {
            return if (durSec > 10_000.0) durSec.toLong() else (durSec * 1000.0).toLong()
        }
        val generic = obj.optDouble("duration", 0.0)
        if (generic <= 0.0) return 0L
        return if (generic > 10_000.0) generic.toLong() else (generic * 1000.0).toLong()
    }

    private fun extractVideoId(obj: JSONObject, id: String, streamHint: String): String {
        val explicit = obj.optString("video_id", "").trim()
        if (explicit.isNotEmpty()) return explicit
        VIDEO_ID_PARAM_REGEX.find(streamHint)?.groupValues?.getOrNull(1)?.let { return it }
        VIDEO_ID_PARAM_REGEX.find(id)?.groupValues?.getOrNull(1)?.let { return it }
        return ""
    }

    private fun firstNonBlank(obj: JSONObject, vararg keys: String): String {
        for (key in keys) {
            val v = obj.optString(key, "").trim()
            if (v.isNotEmpty() && !v.equals("null", ignoreCase = true)) return v
        }
        return ""
    }
}
