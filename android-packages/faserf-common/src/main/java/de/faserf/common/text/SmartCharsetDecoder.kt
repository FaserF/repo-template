// SPDX-License-Identifier: MIT
package de.faserf.common.text

import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets

/**
 * Centralized encoding-safe decoder for RSS/Atom feeds, HTML reader pages, and API text.
 * Prevents mojibake (`Saint-Jï¿½rï¿½me`, `fï¿½r`) caused by ISO-8859-1 / Windows-1252 feeds
 * decoded blindly as UTF-8 or re-parsed with a stale XML `encoding="ISO-8859-1"` prolog.
 */
object SmartCharsetDecoder {
    private val UTF8: Charset = StandardCharsets.UTF_8
    private val WIN_1252: Charset = runCatching { Charset.forName("windows-1252") }
        .getOrElse { StandardCharsets.ISO_8859_1 }

    private val HEADER_CHARSET_RE = Regex("""charset\s*=\s*["']?([A-Za-z0-9._-]+)""", RegexOption.IGNORE_CASE)
    private val XML_ENCODING_RE = Regex("""(<\?xml\b[^>]*\bencoding\s*=\s*["'])([^"']+)(["'])""", RegexOption.IGNORE_CASE)
    private val HTML_META_CHARSET_RE = Regex("""<meta[^>]+charset\s*=\s*["']?([A-Za-z0-9._-]+)""", RegexOption.IGNORE_CASE)
    private val HTML_HTTP_EQUIV_RE = Regex(
        """<meta[^>]+http-equiv\s*=\s*["']content-type["'][^>]+content\s*=\s*["'][^"']*charset=([A-Za-z0-9._-]+)""",
        RegexOption.IGNORE_CASE,
    )

    fun decodeBytes(bytes: ByteArray, contentTypeHeader: String? = null): String {
        if (bytes.isEmpty()) return ""

        // 1. BOM detection takes highest precedence.
        detectBom(bytes)?.let { (charset, offset) ->
            return String(bytes, offset, bytes.size - offset, charset)
        }

        // 2. Explicit charset from HTTP Content-Type header.
        val headerCharset = contentTypeHeader?.let { HEADER_CHARSET_RE.find(it)?.groupValues?.getOrNull(1) }
        val declared = resolveCharsetOrNull(headerCharset)
            ?: detectPrologOrMetaCharset(bytes)

        if (declared != null) {
            return if (declared == UTF8) decodeUtf8WithFallback(bytes) else String(bytes, declared)
        }

        // 3. Strict UTF-8 decode, falling back cleanly to Windows-1252 for legacy European feeds.
        return decodeUtf8WithFallback(bytes)
    }

    /**
     * Rewrites any `<?xml ... encoding="ISO-8859-1" ?>` declaration to `UTF-8` before passing
     * a JVM-decoded UTF-8 `ByteArray` into `DocumentBuilder.parse(...)`.
     */
    fun normalizeXmlEncodingProlog(xml: String): String {
        val trimmed = xml.removePrefix("\uFEFF")
        val match = XML_ENCODING_RE.find(trimmed) ?: return trimmed
        if (match.range.first > 128) return trimmed
        return trimmed.replaceRange(match.range, "${match.groupValues[1]}UTF-8${match.groupValues[3]}")
    }

    private fun decodeUtf8WithFallback(bytes: ByteArray): String {
        val decoder = UTF8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        return runCatching {
            decoder.decode(ByteBuffer.wrap(bytes)).toString()
        }.getOrElse {
            String(bytes, WIN_1252)
        }
    }

    private fun detectBom(bytes: ByteArray): Pair<Charset, Int>? = when {
        bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte() ->
            UTF8 to 3
        bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte() ->
            StandardCharsets.UTF_16LE to 2
        bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte() ->
            StandardCharsets.UTF_16BE to 2
        else -> null
    }

    private fun detectPrologOrMetaCharset(bytes: ByteArray): Charset? {
        val headLen = minOf(bytes.size, 2048)
        val asciiHead = String(bytes, 0, headLen, StandardCharsets.ISO_8859_1)
        val name = XML_ENCODING_RE.find(asciiHead)?.groupValues?.getOrNull(2)
            ?: HTML_META_CHARSET_RE.find(asciiHead)?.groupValues?.getOrNull(1)
            ?: HTML_HTTP_EQUIV_RE.find(asciiHead)?.groupValues?.getOrNull(1)
        return resolveCharsetOrNull(name)
    }

    private fun resolveCharsetOrNull(rawName: String?): Charset? {
        val clean = rawName?.trim()?.lowercase() ?: return null
        if (clean.isEmpty()) return null
        return when (clean) {
            "utf-8", "utf8" -> UTF8
            // Upgrade ISO-8859-1 / Latin-1 to Windows-1252 so € / – / — / „ / “ render cleanly.
            "iso-8859-1", "iso8859-1", "iso_8859-1", "latin1", "latin-1", "cp1252", "windows-1252", "win-1252" -> WIN_1252
            else -> runCatching { Charset.forName(clean) }.getOrNull()
        }
    }
}
