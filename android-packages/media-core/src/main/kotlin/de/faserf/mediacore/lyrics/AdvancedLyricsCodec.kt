// SPDX-License-Identifier: MIT
package de.faserf.mediacore.lyrics

import org.w3c.dom.Element
import org.w3c.dom.Node
import org.xml.sax.InputSource
import java.io.StringReader
import java.util.Locale
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.math.max
import kotlin.math.roundToLong

enum class EmbeddedLyricsFormat {
    ID3_USLT,
    ID3_SYLT,
    MP4_CLYR,
    VORBIS_LYRICS,
}

data class EmbeddedLyricsDescriptor(
    val format: EmbeddedLyricsFormat,
    val tagKey: String,
    val containerNames: Set<String>,
    val supportsNativeTimestamps: Boolean,
    val description: String,
)

data class PauseDotGap(
    val afterLineIndex: Int,
    val startMs: Long,
    val endMs: Long,
    val dotCount: Int,
)

/**
 * Clean-room extensions to [LrcCodec]:
 * - Apple Music TTML (`<p begin=... end=...><span>`) parser with duet `ttm:agent`, `x-bg`, `x-roman`, and `<ruby>`
 * - CJK ruby / furigana token extractor (`<ruby>`, `漢字《かんじ》`, `漢字(かんじ)`)
 * - Embedded audio tag descriptors (`USLT`, `SYLT`, `©lyr`, `LYRICS`) and payload decoders
 */
object AdvancedLyricsCodec {
    private val RUBY_XML_RE = Regex("""<ruby>(.*?)<rt>(.*?)</rt>(?:</?rp>[^<]*)*</ruby>""", RegexOption.IGNORE_CASE)
    private val AOZORA_RUBY_RE = Regex("""｜?([\p{IsHan}\u3400-\u9FFF]+)《([^》]+)》""")
    private val PAREN_CJK_RUBY_RE = Regex("""([\p{IsHan}\u3400-\u9FFF]+)\(([^()]{1,32})\)""")
    private val CLOCK_TS_RE = Regex("""^(?:(\d+):)?(\d{1,2}):(\d{1,2})(?:[.:](\d{1,3}))?$""")
    private val OFFSET_TS_RE = Regex("""^(\d+(?:\.\d+)?)(ms|s|m|h)$""", RegexOption.IGNORE_CASE)

    val EMBEDDED_DESCRIPTORS: List<EmbeddedLyricsDescriptor> = listOf(
        EmbeddedLyricsDescriptor(
            format = EmbeddedLyricsFormat.ID3_USLT,
            tagKey = "USLT",
            containerNames = setOf("mp3", "aiff", "aif", "wav"),
            supportsNativeTimestamps = false,
            description = "ID3v2 Unsynchronized Lyrics frame (may still contain LRC timestamps)",
        ),
        EmbeddedLyricsDescriptor(
            format = EmbeddedLyricsFormat.ID3_SYLT,
            tagKey = "SYLT",
            containerNames = setOf("mp3", "aiff", "aif"),
            supportsNativeTimestamps = true,
            description = "ID3v2 Synchronized Lyrics frame with millisecond/MPEG-frame timestamps",
        ),
        EmbeddedLyricsDescriptor(
            format = EmbeddedLyricsFormat.MP4_CLYR,
            tagKey = "©lyr",
            containerNames = setOf("m4a", "mp4", "alac", "aac"),
            supportsNativeTimestamps = false,
            description = "MP4/iTunes metadata atom ©lyr (plain text or LRC)",
        ),
        EmbeddedLyricsDescriptor(
            format = EmbeddedLyricsFormat.VORBIS_LYRICS,
            tagKey = "LYRICS",
            containerNames = setOf("flac", "ogg", "opus"),
            supportsNativeTimestamps = false,
            description = "Vorbis Comment LYRICS / UNSYNCEDLYRICS field",
        ),
    )

    fun resolveEmbeddedDescriptor(tagKey: String): EmbeddedLyricsDescriptor? {
        val clean = tagKey.trim()
        return when (clean.uppercase(Locale.ROOT)) {
            "USLT" -> EMBEDDED_DESCRIPTORS[0]
            "SYLT" -> EMBEDDED_DESCRIPTORS[1]
            "©LYR", "\u00A9LYR", "CLYR" -> EMBEDDED_DESCRIPTORS[2]
            "LYRICS", "UNSYNCEDLYRICS", "SYNCEDLYRICS" -> EMBEDDED_DESCRIPTORS[3]
            else -> null
        }
    }

    fun descriptorForContainer(fileExtension: String, preferSynced: Boolean = true): EmbeddedLyricsDescriptor {
        val ext = fileExtension.trim().lowercase(Locale.ROOT).removePrefix(".")
        return when (ext) {
            "mp3", "aiff", "aif" -> if (preferSynced) EMBEDDED_DESCRIPTORS[1] else EMBEDDED_DESCRIPTORS[0]
            "m4a", "mp4", "alac", "aac" -> EMBEDDED_DESCRIPTORS[2]
            else -> EMBEDDED_DESCRIPTORS[3]
        }
    }

    /** Extract CJK ruby/furigana tokens and return `(cleanBaseText, rubyTokens)` without mangling Latin parentheticals. */
    fun extractRubyTokens(rawText: String): Pair<String, List<RubyToken>> {
        if (rawText.isEmpty()) return "" to emptyList()
        val tokens = mutableListOf<RubyToken>()
        val cleaned = StringBuilder()
        var cursor = 0

        fun findNextMatch(from: Int): Triple<IntRange, String, String>? {
            val m1 = RUBY_XML_RE.find(rawText, from)
            val m2 = AOZORA_RUBY_RE.find(rawText, from)
            val m3 = PAREN_CJK_RUBY_RE.find(rawText, from)
            val best = listOfNotNull(m1, m2, m3).minByOrNull { it.range.first } ?: return null
            val base = best.groupValues[1].replace(Regex("""</?rp>[^<]*""", RegexOption.IGNORE_CASE), "").trim()
            val reading = best.groupValues[2].trim()
            return Triple(best.range, base, reading)
        }

        while (cursor < rawText.length) {
            val next = findNextMatch(cursor)
            if (next == null) {
                cleaned.append(rawText.substring(cursor))
                break
            }
            val (range, base, reading) = next
            cleaned.append(rawText.substring(cursor, range.first))
            val startIdx = cleaned.length
            cleaned.append(base)
            val endIdx = cleaned.length
            if (base.isNotEmpty() && reading.isNotEmpty()) {
                tokens += RubyToken(base = base, reading = reading, startIndex = startIdx, endIndex = endIdx)
            }
            cursor = range.last + 1
        }
        return cleaned.toString() to tokens
    }

    /** Parse TTML timestamps (`HH:MM:SS.mmm`, `MM:SS.mmm`, `12.34s`, `12340ms`, `1.5m`). */
    fun parseTtmlTimestampMs(raw: String?): Long? {
        val clean = raw?.trim().orEmpty()
        if (clean.isEmpty()) return null
        OFFSET_TS_RE.matchEntire(clean)?.let { m ->
            val value = m.groupValues[1].toDoubleOrNull() ?: return null
            val mult = when (m.groupValues[2].lowercase(Locale.ROOT)) {
                "ms" -> 1.0
                "s" -> 1_000.0
                "m" -> 60_000.0
                "h" -> 3_600_000.0
                else -> 1_000.0
            }
            return max(0L, (value * mult).roundToLong())
        }
        CLOCK_TS_RE.matchEntire(clean)?.let { m ->
            val h = m.groupValues[1].toLongOrNull() ?: 0L
            val min = m.groupValues[2].toLongOrNull() ?: 0L
            val sec = m.groupValues[3].toLongOrNull() ?: 0L
            val frac = m.groupValues[4]
            val ms = when {
                frac.isEmpty() -> 0L
                frac.length == 1 -> frac.toLong() * 100L
                frac.length == 2 -> frac.toLong() * 10L
                else -> frac.take(3).toLong()
            }
            return h * 3_600_000L + min * 60_000L + sec * 1_000L + ms
        }
        return clean.toDoubleOrNull()?.let { max(0L, (it * 1_000.0).roundToLong()) }
    }

    /** Parse Apple Music / W3C TTML XML documents into word-synced, duet-aware [SyncedLyricLine]s. */
    fun parseTtml(xml: String, offsetMs: Long = 0L): List<SyncedLyricLine> {
        val trimmed = xml.trim()
        if (trimmed.isEmpty() || !trimmed.contains("<")) return emptyList()
        val shift = LrcCodec.clampOffsetMs(offsetMs)

        val doc = runCatching {
            val dbf = DocumentBuilderFactory.newInstance().apply {
                isNamespaceAware = true
                setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
                runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
                runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
                runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
                isXIncludeAware = false
                isExpandEntityReferences = false
            }
            dbf.newDocumentBuilder().parse(InputSource(StringReader(trimmed)))
        }.getOrNull() ?: return emptyList()

        val agentOrder = mutableListOf<String>()
        val agentNodes = doc.getElementsByTagName("*")
        for (i in 0 until agentNodes.length) {
            val el = agentNodes.item(i) as? Element ?: continue
            if (el.localName.equals("agent", ignoreCase = true)) {
                val id = getAttrLocal(el, "id")
                if (id.isNotBlank() && id !in agentOrder) agentOrder += id
            }
        }

        val lines = mutableListOf<SyncedLyricLine>()
        val allElements = doc.getElementsByTagName("*")
        for (i in 0 until allElements.length) {
            val p = allElements.item(i) as? Element ?: continue
            if (!p.localName.equals("p", ignoreCase = true)) continue
            val pStart = parseTtmlTimestampMs(getAttrLocal(p, "begin"))?.let { max(0L, it + shift) } ?: continue
            val pEnd = parseTtmlTimestampMs(getAttrLocal(p, "end"))?.let { max(pStart + 100L, it + shift) }
                ?: (pStart + 4_000L)
            val agentId = getAttrLocal(p, "agent")
            val role = getAttrLocal(p, "role").lowercase(Locale.ROOT)
            val lane = resolveTtmlLane(agentId, role, agentOrder)

            val words = mutableListOf<TimedWord>()
            val romanParts = mutableListOf<String>()
            val textBuf = StringBuilder()
            val rubyTokens = mutableListOf<RubyToken>()

            collectParagraphContent(p, shift, words, romanParts, textBuf, rubyTokens)

            val rawText = textBuf.toString().replace(Regex("""\s+"""), " ").trim()
            val (finalText, inlineRubies) = extractRubyTokens(rawText)
            val allRubies = if (rubyTokens.isNotEmpty()) rubyTokens else inlineRubies
            if (finalText.isEmpty()) continue

            val finalWords = if (words.isNotEmpty()) words else LrcCodec.interpolateWords(finalText, pStart, pEnd)
            lines += SyncedLyricLine(
                startMs = pStart,
                endMs = pEnd,
                text = finalText,
                words = finalWords,
                romanization = romanParts.joinToString(" ").trim(),
                voiceLane = lane,
                agentId = agentId,
                rubyTokens = allRubies,
            )
        }
        return LrcCodec.insertInterludeGaps(lines.sortedBy { it.startMs })
    }

    private fun collectParagraphContent(
        node: Node,
        shift: Long,
        words: MutableList<TimedWord>,
        romanParts: MutableList<String>,
        textBuf: StringBuilder,
        rubyTokens: MutableList<RubyToken>,
    ) {
        val children = node.childNodes
        for (i in 0 until children.length) {
            val child = children.item(i)
            when (child.nodeType) {
                Node.TEXT_NODE -> {
                    val t = child.textContent.orEmpty()
                    if (t.isNotEmpty()) textBuf.append(t)
                }
                Node.ELEMENT_NODE -> {
                    val el = child as Element
                    val local = el.localName.lowercase(Locale.ROOT)
                    val role = getAttrLocal(el, "role").lowercase(Locale.ROOT)
                    when {
                        role == "x-roman" -> {
                            val r = el.textContent.orEmpty().trim()
                            if (r.isNotEmpty()) romanParts += r
                        }
                        local == "ruby" -> {
                            appendRubyElement(el, textBuf, rubyTokens)
                        }
                        local == "span" -> {
                            val wStart = parseTtmlTimestampMs(getAttrLocal(el, "begin"))
                            val wEnd = parseTtmlTimestampMs(getAttrLocal(el, "end"))
                            val beforeLen = textBuf.length
                            collectParagraphContent(el, shift, words, romanParts, textBuf, rubyTokens)
                            val spanText = textBuf.substring(beforeLen).trim()
                            if (wStart != null && spanText.isNotEmpty()) {
                                val s = max(0L, wStart + shift)
                                val e = wEnd?.let { max(s + 40L, it + shift) } ?: (s + 300L)
                                words += TimedWord(spanText, s, e)
                            }
                        }
                        else -> collectParagraphContent(el, shift, words, romanParts, textBuf, rubyTokens)
                    }
                }
            }
        }
    }

    private fun appendRubyElement(el: Element, textBuf: StringBuilder, rubyTokens: MutableList<RubyToken>) {
        val baseBuf = StringBuilder()
        val readingBuf = StringBuilder()
        val children = el.childNodes
        for (i in 0 until children.length) {
            val c = children.item(i)
            if (c.nodeType == Node.TEXT_NODE) {
                baseBuf.append(c.textContent.orEmpty())
            } else if (c.nodeType == Node.ELEMENT_NODE) {
                val ce = c as Element
                when (ce.localName.lowercase(Locale.ROOT)) {
                    "rt" -> readingBuf.append(ce.textContent.orEmpty())
                    "rb" -> baseBuf.append(ce.textContent.orEmpty())
                    "rp" -> Unit
                    else -> baseBuf.append(ce.textContent.orEmpty())
                }
            }
        }
        val base = baseBuf.toString().trim()
        val reading = readingBuf.toString().trim()
        val startIdx = textBuf.length
        textBuf.append(base)
        if (base.isNotEmpty() && reading.isNotEmpty()) {
            rubyTokens += RubyToken(base, reading, startIdx, textBuf.length)
        }
    }

    private fun resolveTtmlLane(agentId: String, role: String, agentOrder: List<String>): LyricVoiceLane {
        if (role == "x-bg") return LyricVoiceLane.BACKGROUND
        if (agentId.isBlank()) return LyricVoiceLane.CENTER
        val low = agentId.lowercase(Locale.ROOT)
        if (low == "v1" || low == "left") return LyricVoiceLane.LEFT
        if (low == "v2" || low == "right") return LyricVoiceLane.RIGHT
        val idx = agentOrder.indexOf(agentId)
        return when {
            agentOrder.size <= 1 -> LyricVoiceLane.CENTER
            idx == 0 -> LyricVoiceLane.LEFT
            idx >= 1 -> LyricVoiceLane.RIGHT
            else -> LyricVoiceLane.CENTER
        }
    }

    private fun getAttrLocal(el: Element, localName: String): String {
        val attrs = el.attributes
        for (i in 0 until attrs.length) {
            val attr = attrs.item(i)
            val name = attr.localName ?: attr.nodeName.substringAfter(':')
            if (name.equals(localName, ignoreCase = true)) return attr.nodeValue.orEmpty().trim()
        }
        return ""
    }

    /** Decode ID3v2 SYLT timestamped frames `(timestampMs, text)` into synced lyric lines. */
    fun parseSyltFrames(events: List<Pair<Long, String>>, offsetMs: Long = 0L): List<SyncedLyricLine> {
        val shift = LrcCodec.clampOffsetMs(offsetMs)
        val sorted = events
            .mapNotNull { (ts, raw) ->
                val (lane, agentId, body) = LrcCodec.extractVoicePrefix(raw)
                val (clean, rubies) = extractRubyTokens(body)
                if (clean.isBlank()) null else Triple(max(0L, ts + shift), clean, Triple(lane, agentId, rubies))
            }
            .sortedBy { it.first }

        val lines = sorted.mapIndexed { idx, (start, text, meta) ->
            val nextStart = sorted.getOrNull(idx + 1)?.first
            val end = nextStart?.coerceIn(start + 300L, start + 5_000L) ?: (start + 4_000L)
            SyncedLyricLine(
                startMs = start,
                endMs = end,
                text = text,
                words = LrcCodec.interpolateWords(text, start, end),
                voiceLane = meta.first,
                agentId = meta.second,
                rubyTokens = meta.third,
            )
        }
        return LrcCodec.insertInterludeGaps(lines)
    }

    /** Auto-detect TTML, LRC, YRC, or plain unsynced text stored inside `USLT`/`©lyr`/`LYRICS` tags. */
    fun parseEmbeddedTagPayload(payload: String, offsetMs: Long = 0L): List<SyncedLyricLine> {
        val clean = payload.trim()
        if (clean.isEmpty()) return emptyList()
        if (clean.startsWith("<") && clean.contains("<p", ignoreCase = true)) {
            parseTtml(clean, offsetMs).takeIf { it.isNotEmpty() }?.let { return it }
        }
        if (clean.contains(Regex("""\[\d{1,2}:\d{2}"""))) {
            LrcCodec.parseLrc(clean, offsetMs).takeIf { it.isNotEmpty() }?.let { return it }
        }
        if (clean.contains(Regex("""^\[\d+,\d+]""", RegexOption.MULTILINE))) {
            LrcCodec.parseYrc(clean, offsetMs).takeIf { it.isNotEmpty() }?.let { return it }
        }
        // Fallback: unsynced plain lyrics (USLT / ©lyr / LYRICS) preserving line order.
        return clean.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.mapIndexed { idx, raw ->
            val (text, rubies) = extractRubyTokens(raw)
            SyncedLyricLine(
                startMs = idx * 4_000L,
                endMs = (idx + 1) * 4_000L,
                text = text,
                rubyTokens = rubies,
            )
        }.toList()
    }

    /** Strip ruby/furigana annotations and return only the base lyric text. */
    fun stripRubyReadings(rawText: String): String = extractRubyTokens(rawText).first

    /** Detect interlude gaps between non-gap lines and compute duration-scaled pause dot counts (`1..maxDots`). */
    fun detectPauseDotGaps(
        lines: List<SyncedLyricLine>,
        minGapMs: Long = 4_000L,
        maxDots: Int = 3,
        msPerDot: Long = 3_000L,
    ): List<PauseDotGap> {
        val voiced = lines.filterNot { it.isGap }
        if (voiced.size < 2) return emptyList()
        val gaps = mutableListOf<PauseDotGap>()
        val step = msPerDot.coerceAtLeast(500L)
        for (i in 0 until voiced.lastIndex) {
            val cur = voiced[i]
            val next = voiced[i + 1]
            val gapMs = next.startMs - cur.endMs
            if (gapMs >= minGapMs) {
                gaps += PauseDotGap(
                    afterLineIndex = i,
                    startMs = cur.endMs,
                    endMs = next.startMs,
                    dotCount = (gapMs / step).toInt().coerceIn(1, maxDots.coerceAtLeast(1)),
                )
            }
        }
        return gaps
    }
}
