// SPDX-License-Identifier: MIT
package de.faserf.videobridge.feeds

import java.io.StringReader
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element
import org.w3c.dom.Node
import org.xml.sax.InputSource

/**
 * Single video entry parsed from an unauthenticated YouTube Channel Atom XML feed.
 */
data class YouTubeRssVideoEntry(
    val videoId: String,
    val channelId: String,
    val title: String,
    val authorName: String,
    val watchUrl: String,
    val publishedAt: String,
    val updatedAt: String,
    val thumbnailUrl: String? = null,
    val description: String? = null,
    val viewCount: Long? = null,
    val starRating: Double? = null,
)

/**
 * Parsed unauthenticated YouTube Channel Atom XML feed.
 */
data class YouTubeChannelFeed(
    val channelId: String,
    val title: String,
    val channelUrl: String,
    val publishedAt: String? = null,
    val entries: List<YouTubeRssVideoEntry>,
)

/**
 * Subscription import formats supported by [YouTubeRssAndImportParser].
 */
enum class SubscriptionImportFormat {
    OPML,
    NEWPIPE_JSON,
    GOOGLE_TAKEOUT_CSV,
}

/**
 * Normalized subscription channel record imported from OPML, NewPipe JSON, or Google Takeout CSV.
 */
data class ImportedSubscription(
    val channelId: String,
    val title: String,
    val channelUrl: String,
    val rssFeedUrl: String,
    val sourceFormat: SubscriptionImportFormat,
)

/**
 * Clean-room parser for unauthenticated YouTube Channel Atom XML feeds (`videos.xml?channel_id=...`)
 * and subscription exports (OPML, NewPipe JSON, and Google Takeout CSV).
 */
object YouTubeRssAndImportParser {
    private const val ATOM_NS = "http://www.w3.org/2005/Atom"
    private const val YT_NS = "http://www.youtube.com/xml/schemas/2015"
    private const val MEDIA_NS = "http://search.yahoo.com/mrss/"

    private val CHANNEL_ID_PARAM_REGEX = Regex("""[?&]channel_id=([A-Za-z0-9_-]{10,})""")
    private val CHANNEL_PATH_REGEX = Regex("""youtube\.com/channel/([A-Za-z0-9_-]{10,})""", RegexOption.IGNORE_CASE)
    private val RAW_CHANNEL_ID_REGEX = Regex("""^UC[A-Za-z0-9_-]{18,}$""")
    private val JSON_SUB_OBJ_REGEX = Regex("""\{[^{}]*\}""")
    private val JSON_STRING_FIELD_REGEX = Regex("""\"([A-Za-z0-9_]+)\"\s*:\s*\"((?:[^\"\\]|\\.)*)\"""")
    private val JSON_INT_FIELD_REGEX = Regex("""\"([A-Za-z0-9_]+)\"\s*:\s*(-?\d+)""")

    fun buildChannelFeedUrl(channelId: String): String {
        val clean = channelId.trim()
        require(clean.isNotEmpty()) { "channelId must not be blank" }
        return "https://www.youtube.com/feeds/videos.xml?channel_id=${urlEncode(clean)}"
    }

    fun buildPlaylistFeedUrl(playlistId: String): String {
        val clean = playlistId.trim()
        require(clean.isNotEmpty()) { "playlistId must not be blank" }
        return "https://www.youtube.com/feeds/videos.xml?playlist_id=${urlEncode(clean)}"
    }

    /**
     * Parses YouTube's unauthenticated Atom XML channel feed (`videos.xml?channel_id=...`).
     */
    fun parseChannelAtomXml(xml: String): YouTubeChannelFeed {
        val doc = parseSecureXml(xml)
        val root = doc.documentElement
            ?: throw IllegalArgumentException("Missing root <feed> element in Atom XML")

        val feedChannelId = childText(root, YT_NS, "channelId")
            ?: childText(root, null, "id")?.removePrefix("yt:channel:").orEmpty()
        val feedTitle = childText(root, ATOM_NS, "title").orEmpty()
        val feedPublished = childText(root, ATOM_NS, "published")
        val feedChannelUrl = findLinkHref(root, "alternate")
            ?: if (feedChannelId.isNotEmpty()) "https://www.youtube.com/channel/$feedChannelId" else ""

        val entries = mutableListOf<YouTubeRssVideoEntry>()
        val entryNodes = root.getElementsByTagNameNS(ATOM_NS, "entry")
        val effectiveNodes = if (entryNodes.length > 0) entryNodes else root.getElementsByTagName("entry")

        for (i in 0 until effectiveNodes.length) {
            val entryEl = effectiveNodes.item(i) as? Element ?: continue
            val videoId = childText(entryEl, YT_NS, "videoId")
                ?: childText(entryEl, ATOM_NS, "id")?.removePrefix("yt:video:")
                ?: continue
            val channelId = childText(entryEl, YT_NS, "channelId") ?: feedChannelId
            val title = childText(entryEl, ATOM_NS, "title").orEmpty()
            val authorEl = firstChildElement(entryEl, ATOM_NS, "author")
            val authorName = authorEl?.let { childText(it, ATOM_NS, "name") } ?: feedTitle
            val watchUrl = findLinkHref(entryEl, "alternate")
                ?: "https://www.youtube.com/watch?v=$videoId"
            val published = childText(entryEl, ATOM_NS, "published").orEmpty()
            val updated = childText(entryEl, ATOM_NS, "updated").orEmpty()

            val mediaGroup = firstChildElement(entryEl, MEDIA_NS, "group")
            val thumbUrl = mediaGroup?.let { firstChildElement(it, MEDIA_NS, "thumbnail")?.getAttribute("url") }
                ?.takeIf { it.isNotBlank() }
                ?: "https://i.ytimg.com/vi/$videoId/hqdefault.jpg"
            val description = mediaGroup?.let { childText(it, MEDIA_NS, "description") }
            val community = mediaGroup?.let { firstChildElement(it, MEDIA_NS, "community") }
            val viewCount = community?.let {
                firstChildElement(it, MEDIA_NS, "statistics")?.getAttribute("views")?.toLongOrNull()
            }
            val starRating = community?.let {
                firstChildElement(it, MEDIA_NS, "starRating")?.getAttribute("average")?.toDoubleOrNull()
            }

            entries += YouTubeRssVideoEntry(
                videoId = videoId,
                channelId = channelId,
                title = title,
                authorName = authorName,
                watchUrl = watchUrl,
                publishedAt = published,
                updatedAt = updated,
                thumbnailUrl = thumbUrl,
                description = description,
                viewCount = viewCount,
                starRating = starRating,
            )
        }

        return YouTubeChannelFeed(
            channelId = feedChannelId,
            title = feedTitle,
            channelUrl = feedChannelUrl,
            publishedAt = feedPublished,
            entries = entries,
        )
    }

    /**
     * Auto-detects format (OPML, NewPipe JSON, or Google Takeout CSV) and imports subscriptions.
     */
    fun importSubscriptions(
        content: String,
        formatHint: SubscriptionImportFormat? = null,
    ): List<ImportedSubscription> {
        val cleaned = content.removePrefix("\uFEFF").trim()
        if (cleaned.isEmpty()) return emptyList()
        val format = formatHint ?: detectFormat(cleaned)
        return when (format) {
            SubscriptionImportFormat.OPML -> parseOpmlSubscriptions(cleaned)
            SubscriptionImportFormat.NEWPIPE_JSON -> parseNewPipeSubscriptionsJson(cleaned)
            SubscriptionImportFormat.GOOGLE_TAKEOUT_CSV -> parseGoogleTakeoutCsv(cleaned)
        }
    }

    fun detectFormat(content: String): SubscriptionImportFormat {
        val sample = content.removePrefix("\uFEFF").trimStart()
        return when {
            sample.startsWith("{") || sample.startsWith("[") -> SubscriptionImportFormat.NEWPIPE_JSON
            sample.startsWith("<") -> SubscriptionImportFormat.OPML
            else -> SubscriptionImportFormat.GOOGLE_TAKEOUT_CSV
        }
    }

    /**
     * Parses YouTube subscription outlines from an OPML XML file.
     */
    fun parseOpmlSubscriptions(opmlXml: String): List<ImportedSubscription> {
        val doc = parseSecureXml(opmlXml)
        val outlines = doc.getElementsByTagName("outline")
        val seen = linkedMapOf<String, ImportedSubscription>()
        for (i in 0 until outlines.length) {
            val el = outlines.item(i) as? Element ?: continue
            val xmlUrl = el.getAttribute("xmlUrl").trim()
            val htmlUrl = el.getAttribute("htmlUrl").trim()
            val channelId = extractChannelId(xmlUrl) ?: extractChannelId(htmlUrl) ?: continue
            val title = el.getAttribute("title").trim()
                .ifEmpty { el.getAttribute("text").trim() }
                .ifEmpty { channelId }
            val channelUrl = htmlUrl.ifEmpty { "https://www.youtube.com/channel/$channelId" }
            val rssUrl = xmlUrl.ifEmpty { buildChannelFeedUrl(channelId) }
            seen.putIfAbsent(
                channelId,
                ImportedSubscription(
                    channelId = channelId,
                    title = title,
                    channelUrl = channelUrl,
                    rssFeedUrl = rssUrl,
                    sourceFormat = SubscriptionImportFormat.OPML,
                ),
            )
        }
        return seen.values.toList()
    }

    /**
     * Parses NewPipe JSON subscription export (`{"subscriptions":[{"service_id":0,"url":...,"name":...}]}`).
     */
    fun parseNewPipeSubscriptionsJson(json: String): List<ImportedSubscription> {
        val subsIdx = json.indexOf("\"subscriptions\"")
        val slice = if (subsIdx >= 0) json.substring(subsIdx) else json
        val seen = linkedMapOf<String, ImportedSubscription>()
        for (objMatch in JSON_SUB_OBJ_REGEX.findAll(slice)) {
            val obj = objMatch.value
            val strings = JSON_STRING_FIELD_REGEX.findAll(obj).associate {
                it.groupValues[1] to unescapeJson(it.groupValues[2])
            }
            val ints = JSON_INT_FIELD_REGEX.findAll(obj).associate {
                it.groupValues[1] to it.groupValues[2].toIntOrNull()
            }
            val serviceId = ints["service_id"]
            if (serviceId != null && serviceId != 0) continue

            val url = strings["url"]?.trim().orEmpty()
            val channelId = extractChannelId(url) ?: continue
            val name = strings["name"]?.trim().orEmpty().ifEmpty { channelId }
            seen.putIfAbsent(
                channelId,
                ImportedSubscription(
                    channelId = channelId,
                    title = name,
                    channelUrl = "https://www.youtube.com/channel/$channelId",
                    rssFeedUrl = buildChannelFeedUrl(channelId),
                    sourceFormat = SubscriptionImportFormat.NEWPIPE_JSON,
                ),
            )
        }
        return seen.values.toList()
    }

    /**
     * Parses Google Takeout `subscriptions.csv` (supporting UTF-8 BOM, quoted commas, and localized headers).
     */
    fun parseGoogleTakeoutCsv(csv: String): List<ImportedSubscription> {
        val cleaned = csv.removePrefix("\uFEFF")
        val rows = parseCsvRows(cleaned)
        if (rows.isEmpty()) return emptyList()

        val seen = linkedMapOf<String, ImportedSubscription>()
        for ((rowIdx, cols) in rows.withIndex()) {
            if (cols.isEmpty() || cols.all { it.isBlank() }) continue
            val c0 = cols.getOrNull(0)?.trim().orEmpty()
            val c1 = cols.getOrNull(1)?.trim().orEmpty()
            val c2 = cols.getOrNull(2)?.trim().orEmpty()

            if (rowIdx == 0 && !RAW_CHANNEL_ID_REGEX.matches(c0) && extractChannelId(c1) == null) {
                continue
            }
            val channelId = when {
                RAW_CHANNEL_ID_REGEX.matches(c0) -> c0
                else -> extractChannelId(c1) ?: extractChannelId(c0)
            } ?: continue

            val title = c2.ifEmpty { channelId }
            val channelUrl = c1.takeIf { it.startsWith("http") }
                ?: "https://www.youtube.com/channel/$channelId"
            seen.putIfAbsent(
                channelId,
                ImportedSubscription(
                    channelId = channelId,
                    title = title,
                    channelUrl = channelUrl,
                    rssFeedUrl = buildChannelFeedUrl(channelId),
                    sourceFormat = SubscriptionImportFormat.GOOGLE_TAKEOUT_CSV,
                ),
            )
        }
        return seen.values.toList()
    }

    fun extractChannelId(urlOrId: String?): String? {
        val raw = urlOrId?.trim().orEmpty()
        if (raw.isEmpty()) return null
        if (RAW_CHANNEL_ID_REGEX.matches(raw)) return raw
        CHANNEL_ID_PARAM_REGEX.find(raw)?.let { return it.groupValues[1] }
        CHANNEL_PATH_REGEX.find(raw)?.let { return it.groupValues[1] }
        return null
    }

    private fun parseSecureXml(xml: String): org.w3c.dom.Document {
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            runCatching { setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true) }
            runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
            runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
            isExpandEntityReferences = false
        }
        return factory.newDocumentBuilder().parse(InputSource(StringReader(xml.removePrefix("\uFEFF"))))
    }

    private fun firstChildElement(parent: Element, ns: String?, localName: String): Element? {
        var child: Node? = parent.firstChild
        while (child != null) {
            if (child is Element) {
                val local = child.localName ?: child.tagName.substringAfter(':')
                val nsMatches = ns == null || child.namespaceURI == ns || child.namespaceURI == null
                if (local == localName && nsMatches) {
                    return child
                }
            }
            child = child.nextSibling
        }
        return null
    }

    private fun childText(parent: Element, ns: String?, localName: String): String? =
        firstChildElement(parent, ns, localName)?.textContent?.trim()?.takeIf { it.isNotEmpty() }

    private fun findLinkHref(parent: Element, rel: String): String? {
        var child: Node? = parent.firstChild
        while (child != null) {
            if (child is Element && (child.localName == "link" || child.tagName == "link")) {
                val linkRel = child.getAttribute("rel")
                val href = child.getAttribute("href").trim()
                if ((linkRel.isEmpty() || linkRel == rel) && href.isNotEmpty()) {
                    return href
                }
            }
            child = child.nextSibling
        }
        return null
    }

    private fun parseCsvRows(csv: String): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        val currentRow = mutableListOf<String>()
        val field = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < csv.length) {
            val ch = csv[i]
            when {
                inQuotes && ch == '"' && i + 1 < csv.length && csv[i + 1] == '"' -> {
                    field.append('"')
                    i += 2
                    continue
                }
                ch == '"' -> inQuotes = !inQuotes
                ch == ',' && !inQuotes -> {
                    currentRow += field.toString()
                    field.setLength(0)
                }
                (ch == '\n' || ch == '\r') && !inQuotes -> {
                    if (ch == '\r' && i + 1 < csv.length && csv[i + 1] == '\n') i++
                    currentRow += field.toString()
                    field.setLength(0)
                    rows += currentRow.toList()
                    currentRow.clear()
                }
                else -> field.append(ch)
            }
            i++
        }
        if (field.isNotEmpty() || currentRow.isNotEmpty()) {
            currentRow += field.toString()
            rows += currentRow.toList()
        }
        return rows
    }

    private fun unescapeJson(raw: String): String =
        raw.replace("\\\"", "\"")
            .replace("\\/", "/")
            .replace("\\n", "\n")
            .replace("\\\\", "\\")

    private fun urlEncode(value: String): String =
        URLEncoder.encode(value, StandardCharsets.UTF_8.name())
}
