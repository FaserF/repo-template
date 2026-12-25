// SPDX-License-Identifier: MIT
package de.faserf.mediacore.lyrics

import java.util.Locale
import kotlin.math.max
import kotlin.math.min

enum class LyricVoiceLane {
    CENTER,
    LEFT,
    RIGHT,
    BACKGROUND,
}

data class RubyToken(
    val base: String,
    val reading: String,
    val startIndex: Int,
    val endIndex: Int,
)

data class TimedWord(
    val text: String,
    val startMs: Long,
    val endMs: Long,
)

data class SyncedLyricLine(
    val startMs: Long,
    val endMs: Long,
    val text: String,
    val words: List<TimedWord> = emptyList(),
    val romanization: String = "",
    val isGap: Boolean = false,
    val voiceLane: LyricVoiceLane = LyricVoiceLane.CENTER,
    val agentId: String = "",
    val rubyTokens: List<RubyToken> = emptyList(),
)

/**
 * Clean-room parser/serializer for standard LRC, enhanced word-level LRC, duet-lane markers,
 * CJK ruby tokens, and YRC formats, with word timing interpolation, interlude gap detection,
 * and offset clamping.
 */
object LrcCodec {
    private const val MIN_GAP_MS = 5_000L
    private const val DEFAULT_LINE_DURATION_MS = 4_000L
    private const val MAX_OFFSET_MS = 10_000L

    private val LINE_TAG_RE = Regex("""\[(\d{1,2}):(\d{2})(?:[.:](\d{1,3}))?]""")
    private val WORD_TAG_RE = Regex("""<(\d{1,2}):(\d{2})(?:[.:](\d{1,3}))?>([^<]*)""")
    private val YRC_LINE_RE = Regex("""^\[(\d+),(\d+)](.+)$""")
    private val YRC_WORD_RE = Regex("""\((\d+),(\d+),\d+\)([^(]*)""")
    private val VOICE_PREFIX_RE = Regex("""^(?:(v1|v2|v3|bg|vbg|l|r)\s*:\s*|\[(v1|v2|bg)]\s*)""", RegexOption.IGNORE_CASE)

    fun clampOffsetMs(offsetMs: Long): Long = offsetMs.coerceIn(-MAX_OFFSET_MS, MAX_OFFSET_MS)

    private fun toMs(minStr: String, secStr: String, fracStr: String?): Long {
        val m = minStr.toLongOrNull() ?: 0L
        val s = secStr.toLongOrNull() ?: 0L
        val ms = when {
            fracStr.isNullOrEmpty() -> 0L
            fracStr.length == 1 -> fracStr.toLong() * 100L
            fracStr.length == 2 -> fracStr.toLong() * 10L
            else -> fracStr.take(3).toLong()
        }
        return (m * 60_000L) + (s * 1_000L) + ms
    }

    internal fun extractVoicePrefix(rawBody: String): Triple<LyricVoiceLane, String, String> {
        val m = VOICE_PREFIX_RE.find(rawBody.trimStart()) ?: return Triple(LyricVoiceLane.CENTER, "", rawBody.trim())
        val token = (m.groupValues[1].ifEmpty { m.groupValues[2] }).lowercase(Locale.ROOT)
        val lane = when (token) {
            "v1", "l" -> LyricVoiceLane.LEFT
            "v2", "r" -> LyricVoiceLane.RIGHT
            "bg", "vbg" -> LyricVoiceLane.BACKGROUND
            else -> LyricVoiceLane.CENTER
        }
        val agentId = when (token) {
            "l" -> "v1"
            "r" -> "v2"
            "vbg" -> "bg"
            else -> token
        }
        return Triple(lane, agentId, rawBody.trimStart().substring(m.range.last + 1).trim())
    }

    private data class RawLrcEntry(
        val startMs: Long,
        val text: String,
        val words: List<TimedWord>,
        val lane: LyricVoiceLane,
        val agentId: String,
        val rubyTokens: List<RubyToken>,
    )

    fun parseLrc(raw: String, offsetMs: Long = 0L): List<SyncedLyricLine> {
        val shift = clampOffsetMs(offsetMs)
        val entries = mutableListOf<RawLrcEntry>()
        for (rawLine in raw.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            val tags = LINE_TAG_RE.findAll(line).toList()
            if (tags.isEmpty()) continue
            val rawBody = LINE_TAG_RE.replace(line, "").trim()
            val (lane, agentId, body) = extractVoicePrefix(rawBody)
            val wordMatches = WORD_TAG_RE.findAll(body).toList()
            val words = if (wordMatches.isNotEmpty()) {
                wordMatches.mapIndexed { idx, wm ->
                    val wStart = max(0L, toMs(wm.groupValues[1], wm.groupValues[2], wm.groupValues[3]) + shift)
                    val nextStart = wordMatches.getOrNull(idx + 1)?.let {
                        max(wStart + 80L, toMs(it.groupValues[1], it.groupValues[2], it.groupValues[3]) + shift)
                    } ?: (wStart + 350L)
                    val (cleanWord, _) = AdvancedLyricsCodec.extractRubyTokens(wm.groupValues[4].trim())
                    TimedWord(cleanWord, wStart, nextStart)
                }.filter { it.text.isNotEmpty() }
            } else {
                emptyList()
            }
            val rawJoined = if (wordMatches.isNotEmpty()) {
                wordMatches.joinToString(" ") { it.groupValues[4].trim() }.trim()
            } else {
                body
            }
            val (cleanText, rubyTokens) = AdvancedLyricsCodec.extractRubyTokens(rawJoined)
            if (cleanText.isEmpty()) continue
            for (tag in tags) {
                val ts = max(0L, toMs(tag.groupValues[1], tag.groupValues[2], tag.groupValues[3]) + shift)
                entries += RawLrcEntry(ts, cleanText, words, lane, agentId, rubyTokens)
            }
        }
        val sorted = entries.sortedBy { it.startMs }
        val lines = sorted.mapIndexed { idx, entry ->
            val start = entry.startMs
            val nextStart = sorted.getOrNull(idx + 1)?.startMs
            val maxDefaultEnd = start + DEFAULT_LINE_DURATION_MS
            val end = if (entry.words.isNotEmpty()) {
                entry.words.last().endMs.coerceIn(start + 400L, max(start + 400L, nextStart ?: Long.MAX_VALUE))
            } else if (nextStart != null) {
                min(nextStart, maxDefaultEnd).coerceAtLeast(start + 400L)
            } else {
                maxDefaultEnd
            }
            val finalWords = if (entry.words.isNotEmpty()) entry.words else interpolateWords(entry.text, start, end)
            SyncedLyricLine(
                startMs = start,
                endMs = end,
                text = entry.text,
                words = finalWords,
                voiceLane = entry.lane,
                agentId = entry.agentId,
                rubyTokens = entry.rubyTokens,
            )
        }
        return insertInterludeGaps(lines)
    }

    fun parseYrc(raw: String, offsetMs: Long = 0L): List<SyncedLyricLine> {
        val shift = clampOffsetMs(offsetMs)
        val lines = mutableListOf<SyncedLyricLine>()
        for (rawLine in raw.lineSequence()) {
            val match = YRC_LINE_RE.find(rawLine.trim()) ?: continue
            val start = max(0L, match.groupValues[1].toLong() + shift)
            val dur = max(100L, match.groupValues[2].toLong())
            val words = YRC_WORD_RE.findAll(match.groupValues[3]).map { wm ->
                val ws = max(0L, wm.groupValues[1].toLong() + shift)
                val wd = max(40L, wm.groupValues[2].toLong())
                TimedWord(wm.groupValues[3], ws, ws + wd)
            }.filter { it.text.isNotBlank() }.toList()
            val rawText = words.joinToString("") { it.text }.trim()
            val (text, rubyTokens) = AdvancedLyricsCodec.extractRubyTokens(rawText)
            if (text.isNotEmpty()) {
                lines += SyncedLyricLine(
                    startMs = start,
                    endMs = start + dur,
                    text = text,
                    words = words,
                    rubyTokens = rubyTokens,
                )
            }
        }
        return insertInterludeGaps(lines.sortedBy { it.startMs })
    }

    fun interpolateWords(text: String, startMs: Long, endMs: Long): List<TimedWord> {
        val tokens = text.trim().split(Regex("""\s+""")).filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return emptyList()
        val totalMs = max(tokens.size * 50L, endMs - startMs)
        val totalChars = max(1, tokens.sumOf { it.length })
        var cursor = startMs
        return tokens.mapIndexed { idx, token ->
            val share = ((token.length.toDouble() / totalChars) * totalMs).toLong().coerceAtLeast(40L)
            val wEnd = if (idx == tokens.lastIndex) max(cursor + 40L, endMs) else min(endMs, cursor + share)
            val word = TimedWord(token, cursor, wEnd)
            cursor = wEnd
            word
        }
    }

    fun insertInterludeGaps(lines: List<SyncedLyricLine>, minGapMs: Long = MIN_GAP_MS): List<SyncedLyricLine> {
        if (lines.isEmpty()) return emptyList()
        val out = mutableListOf<SyncedLyricLine>()
        for (i in lines.indices) {
            val cur = lines[i]
            out += cur
            val next = lines.getOrNull(i + 1) ?: continue
            if (next.startMs - cur.endMs >= minGapMs) {
                out += SyncedLyricLine(
                    startMs = cur.endMs,
                    endMs = next.startMs,
                    text = "",
                    isGap = true,
                )
            }
        }
        return out
    }

    fun exportLrc(
        lines: List<SyncedLyricLine>,
        title: String = "",
        artist: String = "",
        offsetMs: Long = 0L,
        includeVoicePrefix: Boolean = true,
    ): String {
        val sb = StringBuilder()
        if (title.isNotBlank()) sb.appendLine("[ti:$title]")
        if (artist.isNotBlank()) sb.appendLine("[ar:$artist]")
        if (offsetMs != 0L) sb.appendLine("[offset:${clampOffsetMs(offsetMs)}]")
        for (line in lines) {
            if (line.isGap || line.text.isBlank()) continue
            val m = (line.startMs / 60_000L).toInt()
            val s = ((line.startMs % 60_000L) / 1_000L).toInt()
            val cs = ((line.startMs % 1_000L) / 10L).toInt()
            val prefix = if (!includeVoicePrefix) {
                ""
            } else {
                when (line.voiceLane) {
                    LyricVoiceLane.LEFT -> "v1: "
                    LyricVoiceLane.RIGHT -> "v2: "
                    LyricVoiceLane.BACKGROUND -> "bg: "
                    LyricVoiceLane.CENTER -> ""
                }
            }
            sb.appendLine(String.format(Locale.ROOT, "[%02d:%02d.%02d]%s%s", m, s, cs, prefix, line.text))
        }
        return sb.toString()
    }
}
