// SPDX-License-Identifier: MIT
package de.faserf.common.news

import org.w3c.dom.Element
import org.w3c.dom.Node
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Locale

internal object NewsXmlUtils {
    fun extractImageUrl(el: Element, rawHtml: String): String {
        for (tag in listOf("media:content", "media:thumbnail", "enclosure", "itunes:image")) {
            val nodes = el.getElementsByTagName(tag)
            for (i in 0 until nodes.length) {
                val n = nodes.item(i) as? Element ?: continue
                val type = n.getAttribute("type").lowercase(Locale.ROOT)
                val url = n.getAttribute("url").ifBlank { n.getAttribute("href") }.trim()
                if (url.startsWith("http") &&
                    !GoogleNewsUrlResolver.isPlaceholderImage(url) &&
                    (tag != "enclosure" || type.isBlank() || type.startsWith("image/"))
                ) {
                    return url
                }
            }
        }
        val imgMatch = Regex("""<img[^>]+src=["'](https?://[^"']+)["']""", RegexOption.IGNORE_CASE).find(rawHtml)
        return imgMatch?.groupValues?.getOrNull(1).orEmpty()
    }

    fun cleanSummaryText(rawHtml: String, title: String, source: String): String {
        if (rawHtml.isBlank()) return ""
        val stripped = decodeEntities(
            rawHtml
                .replace(Regex("(?is)<(script|style)[^>]*>.*?</\\1>"), " ")
                .replace(Regex("<[^>]+>"), " ")
                .replace(Regex("\\s+"), " ")
                .trim(),
        )
        if (stripped.equals(title, ignoreCase = true)) return ""
        val cleaned = if (source.isNotBlank()) stripped.removeSuffix(source).trim() else stripped
        return if (cleaned.length < 18 || cleaned.startsWith(title.take(40), ignoreCase = true)) "" else cleaned.take(260)
    }

    fun findAtomLink(el: Element): String {
        val nodes = el.getElementsByTagName("link")
        var fallback = ""
        for (i in 0 until nodes.length) {
            val linkEl = nodes.item(i) as? Element ?: continue
            val href = linkEl.getAttribute("href").trim().ifBlank { linkEl.textContent.orEmpty().trim() }
            if (!href.startsWith("http")) continue
            val rel = linkEl.getAttribute("rel").trim().lowercase(Locale.ROOT)
            if (rel == "alternate" || rel.isBlank()) return href
            if (fallback.isBlank()) fallback = href
        }
        return fallback
    }

    fun childText(parent: Element, tagName: String): String {
        val children = parent.childNodes
        for (i in 0 until children.length) {
            val node = children.item(i)
            if (node.nodeType == Node.ELEMENT_NODE && node.nodeName == tagName) {
                return node.textContent.orEmpty()
            }
        }
        return ""
    }

    fun parseDateMs(raw: String): Long {
        val s = raw.trim()
        if (s.isEmpty()) return 0L
        val patterns = listOf(
            "EEE, dd MMM yyyy HH:mm:ss zzz",
            "EEE, dd MMM yyyy HH:mm:ss Z",
            "EEE, d MMM yyyy HH:mm:ss Z",
            "yyyy-MM-dd'T'HH:mm:ssXXX",
            "yyyy-MM-dd'T'HH:mm:ss'Z'",
            "yyyy-MM-dd'T'HH:mm:ss.SSSXXX",
            "yyyy-MM-dd HH:mm:ss",
        )
        for (pattern in patterns) {
            runCatching {
                val parsed = SimpleDateFormat(pattern, Locale.US).parse(s)
                if (parsed != null) return parsed.time
            }
        }
        return 0L
    }

    private val NAMED_ENTITIES: Map<String, String> = mapOf(
        "&amp;" to "&", "&lt;" to "<", "&gt;" to ">", "&quot;" to "\"", "&apos;" to "'", "&#39;" to "'",
        "&nbsp;" to " ", "&shy;" to "", "&ndash;" to "–", "&mdash;" to "—", "&hellip;" to "…",
        "&auml;" to "ä", "&ouml;" to "ö", "&uuml;" to "ü", "&Auml;" to "Ä", "&Ouml;" to "Ö", "&Uuml;" to "Ü",
        "&szlig;" to "ß", "&euro;" to "€", "&eacute;" to "é", "&egrave;" to "è", "&ecirc;" to "ê", "&Eacute;" to "É",
        "&ocirc;" to "ô", "&agrave;" to "à", "&ccedil;" to "ç", "&ntilde;" to "ñ",
        "&laquo;" to "«", "&raquo;" to "»", "&bdquo;" to "„", "&ldquo;" to "“", "&rdquo;" to "”",
        "&lsquo;" to "‘", "&rsquo;" to "’", "&copy;" to "©", "&reg;" to "®", "&times;" to "×", "&deg;" to "°",
    )

    private val XML_RESERVED_ENTITIES = setOf("&amp;", "&lt;", "&gt;", "&quot;", "&apos;")

    /**
     * Replaces HTML-only named entities (e.g. `&euro;`, `&ndash;`, `&uuml;`, `&szlig;`) before XML DOM parsing
     * so `DocumentBuilder.parse` never aborts with "entity was referenced, but not declared".
     */
    fun replaceHtmlOnlyNamedEntitiesForXml(xml: String): String {
        var out = xml
        NAMED_ENTITIES.forEach { (entity, value) ->
            if (entity !in XML_RESERVED_ENTITIES && entity in out) {
                out = out.replace(entity, value)
            }
        }
        return out
    }

    fun decodeEntities(input: String): String {
        var out = input
        NAMED_ENTITIES.forEach { (entity, value) ->
            if (entity in out) out = out.replace(entity, value)
        }
        out = Regex("&#(\\d+);").replace(out) { m ->
            val cp = m.groupValues[1].toIntOrNull()
            if (cp != null && Character.isValidCodePoint(cp)) String(Character.toChars(cp)) else m.value
        }
        out = Regex("&#x([0-9a-fA-F]+);").replace(out) { m ->
            val cp = m.groupValues[1].toIntOrNull(16)
            if (cp != null && Character.isValidCodePoint(cp)) String(Character.toChars(cp)) else m.value
        }
        return out
    }

    fun stableId(url: String, title: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest("$url|$title".toByteArray(StandardCharsets.UTF_8))
        return digest.take(8).joinToString("") { "%02x".format(it) }
    }
}
