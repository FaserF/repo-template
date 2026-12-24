// SPDX-License-Identifier: MIT
package de.faserf.notify

/**
 * Unified DE/EN Markdown, HTML, and LLM `<think>`/`<thought>` stripper plus 320-char clause chunker for TTS.
 */
object SpeechSanitizer {
    const val MAX_SPOKEN_CHARS: Int = 320

    private val THINK_CLOSED = Regex("(?i)<(?:think|thought|script|style)>[\\s\\S]*?</(?:think|thought|script|style)>")
    private val THINK_UNCLOSED = Regex("(?i)<(?:think|thought)>[\\s\\S]*$")
    private val HTML_BLOCK_BREAK = Regex("(?i)</?(?:br|p|div|li|tr|h[1-6])\\b[^>]*>")
    private val HTML_TAG = Regex("<[^>]+>")
    private val CODE_FENCE_BLOCK = Regex("```[\\s\\S]*?```")
    private val CODE_FENCE_MARKER = Regex("```")
    private val INLINE_CODE = Regex("`([^`]*)`")
    private val MARKDOWN_IMAGE = Regex("!\\[([^\\]]*)]\\([^)]+\\)")
    private val MARKDOWN_LINK = Regex("\\[([^\\]]+)]\\([^)]+\\)")
    private val RAW_URL = Regex("https?://\\S+")
    private val MARKDOWN_SYMBOLS = Regex("[*#_>~•|§=\\[\\]{}()\"«»„“”/\\\\]")
    private val WORD_APOSTROPHE = Regex("(?<=\\p{L})['’](?=\\p{L})")
    private val STRAY_APOSTROPHE = Regex("['’‘`´]")
    private val PUNCTUATION_WORDS = Regex(
        "(?i)\\b(anf(?:ü|ue)hrungszeichen|gaensefuesschen|gänsefüßchen|quotation mark|quote|unquote|komma|punkt|doppelpunkt|ausrufezeichen|fragezeichen|semikolon|klammer auf|klammer zu|bindestrich|unterstrich)\\b",
    )
    private val NUMERIC_DEC_ENTITY = Regex("&#(\\d{1,6});")
    private val NUMERIC_HEX_ENTITY = Regex("&#x([0-9a-fA-F]{1,6});")
    private val MULTI_SPACE = Regex("\\s+")
    private val LEADING_PUNCT = Regex("^[.,!?:;\\-\\s]+")
    private val FIRST_CLAUSE = Regex("^([\\s\\S]{6,}?[,.!?:;…\\n]+)(\\s+|$)")
    private val NEXT_SENTENCE = Regex("^([\\s\\S]{14,}?[.!?…\\n]+)(\\s+|$)")
    private val SENTENCE_SPLIT = Regex("(?<=[.!?…])\\s+")
    private val CLAUSE_SPLIT = Regex("(?<=[,;:—–])\\s+")

    private val NAMED_ENTITIES = mapOf(
        "&nbsp;" to " ", "&amp;" to "&", "&lt;" to " ", "&gt;" to " ", "&quot;" to " ", "&apos;" to "'", "&#39;" to "'",
        "&auml;" to "ä", "&ouml;" to "ö", "&uuml;" to "ü", "&Auml;" to "Ä", "&Ouml;" to "Ö", "&Uuml;" to "Ü", "&szlig;" to "ß",
    )

    private fun decodeHtmlEntities(input: String): String {
        var out = input
        for ((entity, replacement) in NAMED_ENTITIES) {
            if (out.contains(entity, ignoreCase = true)) out = out.replace(entity, replacement, ignoreCase = entity != "&auml;" && entity != "&Auml;" && entity != "&ouml;" && entity != "&Ouml;" && entity != "&uuml;" && entity != "&Uuml;")
        }
        out = NUMERIC_DEC_ENTITY.replace(out) { m -> m.groupValues[1].toIntOrNull()?.takeIf { it in 32..0x10FFFF }?.let { String(Character.toChars(it)) } ?: " " }
        out = NUMERIC_HEX_ENTITY.replace(out) { m -> m.groupValues[1].toIntOrNull(16)?.takeIf { it in 32..0x10FFFF }?.let { String(Character.toChars(it)) } ?: " " }
        return out
    }

    /** Strips `<think>`/`<thought>`, HTML tags/entities, code blocks, URLs, Markdown syntax, and literal DE/EN punctuation words. */
    fun sanitize(raw: String): String {
        if (raw.isBlank()) return ""
        val cleaned = decodeHtmlEntities(
            raw
                .replace(THINK_CLOSED, " ")
                .replace(THINK_UNCLOSED, " ")
                .replace(CODE_FENCE_BLOCK, " ")
                .replace(CODE_FENCE_MARKER, " ")
                .replace(HTML_BLOCK_BREAK, ". ")
                .replace(HTML_TAG, " "),
        )
            .replace(MARKDOWN_IMAGE, "$1")
            .replace(MARKDOWN_LINK, "$1")
            .replace(RAW_URL, " ")
            .replace(INLINE_CODE, "$1")
            .replace(WORD_APOSTROPHE, "")
            .replace(MARKDOWN_SYMBOLS, " ")
            .replace(STRAY_APOSTROPHE, " ")
            .replace(PUNCTUATION_WORDS, " ")
            .replace(Regex("\\.\\s*\\.+"), ".")
            .replace(MULTI_SPACE, " ")
            .trim()
        return cleaned.replace(LEADING_PUNCT, "").trim()
    }

    /** Drop-in alias matching legacy `HermesSpeechHelper.cleanSpeechText`. */
    fun cleanSpeechText(text: String): String = sanitize(text)

    /** Splits sanitized speech text into natural speakable chunks each `<= maxChars` (default 320). */
    fun chunkClauses(raw: String, maxChars: Int = MAX_SPOKEN_CHARS): List<String> {
        val limit = maxChars.coerceAtLeast(16)
        val clean = sanitize(raw)
        if (clean.isEmpty()) return emptyList()
        if (clean.length <= limit) return listOf(clean)

        val atomicPieces = mutableListOf<String>()
        for (sentence in clean.split(SENTENCE_SPLIT).map(String::trim).filter(String::isNotEmpty)) {
            if (sentence.length <= limit) {
                atomicPieces.add(sentence)
            } else {
                for (clause in sentence.split(CLAUSE_SPLIT).map(String::trim).filter(String::isNotEmpty)) {
                    if (clause.length <= limit) atomicPieces.add(clause) else atomicPieces.addAll(splitByWords(clause, limit))
                }
            }
        }

        val chunks = mutableListOf<String>()
        val current = StringBuilder()
        for (piece in atomicPieces) {
            if (current.isEmpty()) {
                current.append(piece)
            } else if (current.length + 1 + piece.length <= limit) {
                current.append(' ').append(piece)
            } else {
                chunks.add(current.toString())
                current.clear()
                current.append(piece)
            }
        }
        if (current.isNotEmpty()) chunks.add(current.toString())
        return chunks
    }

    private fun splitByWords(text: String, limit: Int): List<String> {
        val out = mutableListOf<String>()
        val buf = StringBuilder()
        for (word in text.split(' ').filter(String::isNotEmpty)) {
            if (word.length > limit) {
                if (buf.isNotEmpty()) { out.add(buf.toString()); buf.clear() }
                var idx = 0
                while (idx < word.length) {
                    out.add(word.substring(idx, (idx + limit).coerceAtMost(word.length)))
                    idx += limit
                }
            } else if (buf.isEmpty()) {
                buf.append(word)
            } else if (buf.length + 1 + word.length <= limit) {
                buf.append(' ').append(word)
            } else {
                out.add(buf.toString())
                buf.clear()
                buf.append(word)
            }
        }
        if (buf.isNotEmpty()) out.add(buf.toString())
        return out
    }

    /** Trims sanitized text so total spoken length stays within [maxChars] (default 320). */
    fun fitSpeechBudget(raw: String, alreadySpoken: Int = 0, maxChars: Int = MAX_SPOKEN_CHARS): String {
        val budget = maxChars - alreadySpoken
        val clean = sanitize(raw)
        if (budget <= 0 || clean.isBlank()) return ""
        if (clean.length <= budget) return clean
        val cut = clean.substring(0, budget)
        val sentenceEnd = cut.lastIndexOfAny(charArrayOf('.', '!', '?', '…'))
        if (sentenceEnd >= (budget / 3).coerceAtMost(40)) return cut.substring(0, sentenceEnd + 1)
        val lastSpace = cut.lastIndexOf(' ')
        return if (lastSpace > 0) "${cut.substring(0, lastSpace)}…" else "$cut…"
    }

    /** Streaming raw-text chunk extractor preserving raw indices across unclosed code fences. */
    fun nextSpeakableChunk(raw: String, rawIndex: Int, isFirst: Boolean): Pair<String, Int>? {
        if (rawIndex >= raw.length) return null
        val candidate = raw.substring(rawIndex)
        if (CODE_FENCE_MARKER.findAll(candidate).count() % 2 == 1) {
            val fenceStart = candidate.indexOf("```")
            if (fenceStart <= 0) return null
            return nextSpeakableChunk(raw.substring(0, rawIndex + fenceStart), rawIndex, isFirst)
        }
        val match = (if (isFirst) FIRST_CLAUSE else NEXT_SENTENCE).find(candidate) ?: return null
        val consumed = match.groupValues[1].length + match.groupValues[2].length
        return sanitize(match.groupValues[1]) to (rawIndex + consumed)
    }
}
