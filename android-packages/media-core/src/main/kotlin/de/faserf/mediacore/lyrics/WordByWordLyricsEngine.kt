// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediacore.lyrics

import kotlin.math.max

enum class LyricVoice { MAIN, DUET, BACKING }

data class WordTiming(
    val text: String,
    val startMs: Long,
    val endMs: Long,
)

data class KaraokeLyricLine(
    val startMs: Long,
    val endMs: Long,
    val text: String,
    val words: List<WordTiming> = emptyList(),
    val voice: LyricVoice = LyricVoice.MAIN,
    val translation: String = "",
)

data class ActiveLyricSnapshot(
    val lineIndex: Int,
    val line: KaraokeLyricLine?,
    val lineProgress: Float,
    val wordProgresses: List<Float>,
)

/**
 * Parses enhanced word-by-word LRC (`[mm:ss.xx]<mm:ss.xx>word`), Apple/Netflix TTML
 * (`<p begin=...><span begin=... end=...>`), plain LRC, and multi-voice markers (`v1:`/`v2:`/`bg:`).
 */
object WordByWordLyricsParser {
    private val LINE_TS = Regex("^\\[(\\d{1,2}):(\\d{2})(?:[.:](\\d{1,3}))?](.*)$")
    private val WORD_TS = Regex("<(\\d{1,2}):(\\d{2})(?:[.:](\\d{1,3}))?>([^<]*)")
    private val TTML_P = Regex("<p\\b([^>]*)>(.*?)</p>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val TTML_SPAN = Regex("<span\\b([^>]*)>(.*?)</span>", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val ATTR_BEGIN = Regex("begin\\s*=\\s*\"([^\"]+)\"", RegexOption.IGNORE_CASE)
    private val ATTR_END = Regex("end\\s*=\\s*\"([^\"]+)\"", RegexOption.IGNORE_CASE)
    private val ATTR_AGENT = Regex("agent\\s*=\\s*\"([^\"]+)\"", RegexOption.IGNORE_CASE)
    private val XML_TAGS = Regex("<[^>]+>")

    fun parse(raw: String): List<KaraokeLyricLine> {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return emptyList()
        return if (trimmed.startsWith("<") && trimmed.contains("<p", ignoreCase = true)) {
            parseTtml(trimmed)
        } else {
            parseLrc(trimmed)
        }
    }

    fun parseLrc(raw: String): List<KaraokeLyricLine> {
        val lines = mutableListOf<KaraokeLyricLine>()
        raw.lineSequence().forEach { rawLine ->
            val m = LINE_TS.matchEntire(rawLine.trim()) ?: return@forEach
            val lineStart = toMs(m.groupValues[1], m.groupValues[2], m.groupValues[3])
            var body = m.groupValues[4].trim()
            val (voice, stripped) = extractVoicePrefix(body)
            body = stripped

            val wordMatches = WORD_TS.findAll(body).toList()
            if (wordMatches.isNotEmpty()) {
                val words = wordMatches.mapIndexed { idx, wm ->
                    val ws = toMs(wm.groupValues[1], wm.groupValues[2], wm.groupValues[3])
                    val nextStart = wordMatches.getOrNull(idx + 1)?.let {
                        toMs(it.groupValues[1], it.groupValues[2], it.groupValues[3])
                    } ?: (ws + 600L)
                    WordTiming(wm.groupValues[4].trim(), ws, max(ws + 80L, nextStart))
                }.filter { it.text.isNotEmpty() }
                val plainText = words.joinToString(" ") { it.text }
                val lineEnd = words.lastOrNull()?.endMs ?: (lineStart + 4_000L)
                lines += KaraokeLyricLine(lineStart, lineEnd, plainText, words, voice)
            } else {
                lines += KaraokeLyricLine(lineStart, lineStart + 4_000L, body, emptyList(), voice)
            }
        }
        return fillEndTimes(lines.sortedBy { it.startMs })
    }

    fun parseTtml(xml: String): List<KaraokeLyricLine> {
        val out = mutableListOf<KaraokeLyricLine>()
        TTML_P.findAll(xml).forEach { pm ->
            val attrs = pm.groupValues[1]
            val inner = pm.groupValues[2]
            val start = parseClock(ATTR_BEGIN.find(attrs)?.groupValues?.getOrNull(1)) ?: return@forEach
            val end = parseClock(ATTR_END.find(attrs)?.groupValues?.getOrNull(1)) ?: (start + 4_000L)
            val agent = ATTR_AGENT.find(attrs)?.groupValues?.getOrNull(1).orEmpty().lowercase()
            val voice = when {
                agent.contains("v2") || agent.contains("duet") -> LyricVoice.DUET
                agent.contains("bg") || agent.contains("back") -> LyricVoice.BACKING
                else -> LyricVoice.MAIN
            }
            val words = TTML_SPAN.findAll(inner).mapNotNull { sm ->
                val sa = sm.groupValues[1]
                val ws = parseClock(ATTR_BEGIN.find(sa)?.groupValues?.getOrNull(1)) ?: return@mapNotNull null
                val we = parseClock(ATTR_END.find(sa)?.groupValues?.getOrNull(1)) ?: (ws + 500L)
                val wt = sm.groupValues[2].replace(XML_TAGS, "").trim()
                if (wt.isEmpty()) null else WordTiming(wt, ws, max(ws + 60L, we))
            }.toList()
            val plain = if (words.isNotEmpty()) words.joinToString(" ") { it.text } else inner.replace(XML_TAGS, "").trim()
            if (plain.isNotEmpty()) out += KaraokeLyricLine(start, max(start + 100L, end), plain, words, voice)
        }
        return fillEndTimes(out.sortedBy { it.startMs })
    }

    private fun extractVoicePrefix(body: String): Pair<LyricVoice, String> = when {
        body.startsWith("v2:", true) -> LyricVoice.DUET to body.drop(3).trim()
        body.startsWith("bg:", true) -> LyricVoice.BACKING to body.drop(3).trim()
        body.startsWith("v1:", true) -> LyricVoice.MAIN to body.drop(3).trim()
        else -> LyricVoice.MAIN to body
    }

    private fun fillEndTimes(sorted: List<KaraokeLyricLine>): List<KaraokeLyricLine> =
        sorted.mapIndexed { idx, line ->
            val nextStart = sorted.getOrNull(idx + 1)?.startMs
            val end = if (line.words.isNotEmpty()) line.endMs else nextStart?.coerceAtLeast(line.startMs + 250L) ?: (line.startMs + 5_000L)
            line.copy(endMs = end)
        }

    private fun toMs(min: String, sec: String, frac: String): Long {
        val m = min.toLongOrNull() ?: 0L
        val s = sec.toLongOrNull() ?: 0L
        val f = when (frac.length) {
            0 -> 0L
            1 -> (frac.toLongOrNull() ?: 0L) * 100L
            2 -> (frac.toLongOrNull() ?: 0L) * 10L
            else -> frac.take(3).toLongOrNull() ?: 0L
        }
        return m * 60_000L + s * 1_000L + f
    }

    private fun parseClock(raw: String?): Long? {
        if (raw.isNullOrBlank()) return null
        val t = raw.trim().removeSuffix("s")
        val parts = t.split(":")
        return when (parts.size) {
            1 -> ((t.toDoubleOrNull() ?: return null) * 1_000.0).toLong()
            2 -> {
                val m = parts[0].toLongOrNull() ?: return null
                val s = parts[1].toDoubleOrNull() ?: return null
                m * 60_000L + (s * 1_000.0).toLong()
            }
            3 -> {
                val h = parts[0].toLongOrNull() ?: return null
                val m = parts[1].toLongOrNull() ?: return null
                val s = parts[2].toDoubleOrNull() ?: return null
                h * 3_600_000L + m * 60_000L + (s * 1_000.0).toLong()
            }
            else -> null
        }
    }
}

/** Evaluates active line index, per-word karaoke fill, and shareable lyric quotes. */
object LyricsClockEvaluator {
    fun evaluate(lines: List<KaraokeLyricLine>, positionMs: Long, offsetMs: Long = 0L): ActiveLyricSnapshot {
        if (lines.isEmpty()) return ActiveLyricSnapshot(-1, null, 0f, emptyList())
        val adjusted = positionMs + offsetMs
        var activeIdx = -1
        for (i in lines.indices) {
            if (adjusted >= lines[i].startMs) activeIdx = i else break
        }
        if (activeIdx < 0) return ActiveLyricSnapshot(-1, null, 0f, emptyList())
        val line = lines[activeIdx]
        val lineSpan = (line.endMs - line.startMs).coerceAtLeast(1L).toFloat()
        val lineProgress = ((adjusted - line.startMs) / lineSpan).coerceIn(0f, 1f)
        val wordProgresses = line.words.map { w ->
            val span = (w.endMs - w.startMs).coerceAtLeast(1L).toFloat()
            ((adjusted - w.startMs) / span).coerceIn(0f, 1f)
        }
        return ActiveLyricSnapshot(activeIdx, line, lineProgress, wordProgresses)
    }

    fun formatShareQuote(line: String, title: String, artist: String): String =
        "\"${line.trim()}\"\n— $title · $artist"
}
