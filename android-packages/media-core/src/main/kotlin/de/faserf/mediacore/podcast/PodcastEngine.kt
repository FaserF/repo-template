// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediacore.podcast

import org.w3c.dom.Element
import org.w3c.dom.Node
import org.xml.sax.InputSource
import java.io.StringReader
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory

data class PodcastEpisode(
    val id: String,
    val feedUrl: String,
    val title: String,
    val description: String = "",
    val audioUrl: String,
    val durationSec: Long = 0L,
    val publishedAt: String = "",
    val artworkUrl: String = "",
    val positionMs: Long = 0L,
    val completed: Boolean = false,
)

data class PodcastFeed(
    val feedUrl: String,
    val title: String,
    val author: String = "",
    val description: String = "",
    val artworkUrl: String = "",
    val episodes: List<PodcastEpisode> = emptyList(),
)

data class OpmlSubscription(
    val title: String,
    val xmlUrl: String,
    val htmlUrl: String = "",
)

/** Thread-safe in-memory episode playback progress tracker. */
class PodcastProgressTracker {
    private val progressMap = LinkedHashMap<String, Pair<Long, Boolean>>()

    @Synchronized
    fun update(episodeId: String, positionMs: Long, durationMs: Long = 0L): Boolean {
        val safePos = positionMs.coerceAtLeast(0L)
        val done = durationMs > 0L && safePos >= (durationMs * 0.95).toLong()
        progressMap[episodeId] = safePos to done
        return done
    }

    @Synchronized
    fun markCompleted(episodeId: String, completed: Boolean = true) {
        val prev = progressMap[episodeId]?.first ?: 0L
        progressMap[episodeId] = prev to completed
    }

    @Synchronized
    fun positionMs(episodeId: String): Long = progressMap[episodeId]?.first ?: 0L

    @Synchronized
    fun isCompleted(episodeId: String): Boolean = progressMap[episodeId]?.second ?: false

    @Synchronized
    fun applyTo(episodes: List<PodcastEpisode>): List<PodcastEpisode> =
        episodes.map { ep ->
            val state = progressMap[ep.id]
            if (state != null) ep.copy(positionMs = state.first, completed = state.second) else ep
        }
}

/**
 * Clean-room RSS 2.0 / Atom podcast feed parser, OPML 2.0 codec,
 * and YouTube Music podcast playlist adapter.
 */
object PodcastEngine {
    private fun secureDocumentBuilder() = DocumentBuilderFactory.newInstance().apply {
        isNamespaceAware = true
        try {
            setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true)
            setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
            setFeature("http://xml.org/sax/features/external-general-entities", false)
            setFeature("http://xml.org/sax/features/external-parameter-entities", false)
        } catch (_: Exception) {
            // Some Android XML pull-backed factories omit Apache-specific feature flags.
        }
    }.newDocumentBuilder()

    private fun childText(parent: Element, localName: String): String {
        val nodes = parent.childNodes
        for (i in 0 until nodes.length) {
            val n = nodes.item(i)
            if (n.nodeType == Node.ELEMENT_NODE) {
                val el = n as Element
                val name = el.localName ?: el.tagName.substringAfter(':')
                if (name.equals(localName, ignoreCase = true)) {
                    return el.textContent?.trim().orEmpty()
                }
            }
        }
        return ""
    }

    private fun parseDurationSec(raw: String): Long {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return 0L
        if (trimmed.all(Char::isDigit)) return trimmed.toLongOrNull() ?: 0L
        val parts = trimmed.split(':').mapNotNull(String::toLongOrNull)
        return when (parts.size) {
            3 -> parts[0] * 3600 + parts[1] * 60 + parts[2]
            2 -> parts[0] * 60 + parts[1]
            1 -> parts[0]
            else -> 0L
        }
    }

    fun parseFeed(xml: String, feedUrl: String): PodcastFeed {
        val doc = secureDocumentBuilder().parse(InputSource(StringReader(xml.trim())))
        val root = doc.documentElement
        val rootName = (root.localName ?: root.tagName).lowercase()
        return if (rootName == "feed") parseAtom(root, feedUrl) else parseRss(root, feedUrl)
    }

    private fun parseRss(root: Element, feedUrl: String): PodcastFeed {
        val channels = root.getElementsByTagName("channel")
        val channel = if (channels.length > 0) channels.item(0) as Element else root
        val title = childText(channel, "title").ifBlank { "Untitled Podcast" }
        val author = childText(channel, "author")
        val description = childText(channel, "description")
        val feedArtwork = findItunesImage(channel)

        val items = channel.getElementsByTagName("item")
        val episodes = buildList {
            for (i in 0 until items.length) {
                val item = items.item(i) as Element
                val enclosureUrl = findEnclosureUrl(item)
                if (enclosureUrl.isBlank()) continue
                val guid = childText(item, "guid").ifBlank { enclosureUrl }
                add(
                    PodcastEpisode(
                        id = guid,
                        feedUrl = feedUrl,
                        title = childText(item, "title").ifBlank { "Episode ${i + 1}" },
                        description = childText(item, "description").ifBlank { childText(item, "summary") },
                        audioUrl = enclosureUrl,
                        durationSec = parseDurationSec(childText(item, "duration")),
                        publishedAt = childText(item, "pubDate"),
                        artworkUrl = findItunesImage(item).ifBlank { feedArtwork },
                    ),
                )
            }
        }
        return PodcastFeed(feedUrl, title, author, description, feedArtwork, episodes)
    }

    private fun parseAtom(root: Element, feedUrl: String): PodcastFeed {
        val title = childText(root, "title").ifBlank { "Untitled Podcast" }
        val description = childText(root, "subtitle")
        val author = root.getElementsByTagName("author").let { list ->
            if (list.length > 0) childText(list.item(0) as Element, "name") else ""
        }
        val feedArtwork = childText(root, "logo").ifBlank { childText(root, "icon") }
        val entries = root.getElementsByTagName("entry")
        val episodes = buildList {
            for (i in 0 until entries.length) {
                val entry = entries.item(i) as Element
                val audioUrl = findAtomAudioLink(entry)
                if (audioUrl.isBlank()) continue
                val id = childText(entry, "id").ifBlank { audioUrl }
                add(
                    PodcastEpisode(
                        id = id,
                        feedUrl = feedUrl,
                        title = childText(entry, "title").ifBlank { "Episode ${i + 1}" },
                        description = childText(entry, "summary").ifBlank { childText(entry, "content") },
                        audioUrl = audioUrl,
                        publishedAt = childText(entry, "published").ifBlank { childText(entry, "updated") },
                        artworkUrl = findItunesImage(entry).ifBlank { feedArtwork },
                    ),
                )
            }
        }
        return PodcastFeed(feedUrl, title, author, description, feedArtwork, episodes)
    }

    private fun findEnclosureUrl(item: Element): String {
        val enclosures = item.getElementsByTagName("enclosure")
        if (enclosures.length > 0) {
            return (enclosures.item(0) as Element).getAttribute("url").trim()
        }
        return findAtomAudioLink(item)
    }

    private fun findAtomAudioLink(el: Element): String {
        val links = el.getElementsByTagName("link")
        for (i in 0 until links.length) {
            val link = links.item(i) as Element
            val rel = link.getAttribute("rel").lowercase()
            val type = link.getAttribute("type").lowercase()
            if (rel == "enclosure" || type.startsWith("audio/")) {
                val href = link.getAttribute("href").trim()
                if (href.isNotEmpty()) return href
            }
        }
        return ""
    }

    private fun findItunesImage(el: Element): String {
        val nodes = el.childNodes
        for (i in 0 until nodes.length) {
            val n = nodes.item(i)
            if (n.nodeType != Node.ELEMENT_NODE) continue
            val child = n as Element
            val name = (child.localName ?: child.tagName.substringAfter(':')).lowercase()
            if (name == "image") {
                val href = child.getAttribute("href").trim()
                if (href.isNotEmpty()) return href
                val url = childText(child, "url")
                if (url.isNotEmpty()) return url
            }
        }
        return ""
    }

    /** Parse OPML 2.0 outlines into podcast feed subscriptions. */
    fun parseOpml(xml: String): List<OpmlSubscription> {
        val doc = secureDocumentBuilder().parse(InputSource(StringReader(xml.trim())))
        val outlines = doc.getElementsByTagName("outline")
        return buildList {
            for (i in 0 until outlines.length) {
                val el = outlines.item(i) as Element
                val xmlUrl = el.getAttribute("xmlUrl").trim()
                if (xmlUrl.isEmpty()) continue
                val title = el.getAttribute("title").ifBlank { el.getAttribute("text") }.ifBlank { xmlUrl }
                add(OpmlSubscription(title = title, xmlUrl = xmlUrl, htmlUrl = el.getAttribute("htmlUrl").trim()))
            }
        }
    }

    /** Export podcast subscriptions as valid OPML 2.0 XML. */
    fun exportOpml(subscriptions: List<OpmlSubscription>, title: String = "Media Hub Podcasts"): String {
        fun esc(v: String) = v.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
        val body = subscriptions.joinToString("\n") { sub ->
            val html = if (sub.htmlUrl.isNotBlank()) " htmlUrl=\"${esc(sub.htmlUrl)}\"" else ""
            "    <outline type=\"rss\" text=\"${esc(sub.title)}\" title=\"${esc(sub.title)}\" xmlUrl=\"${esc(sub.xmlUrl)}\"$html />"
        }
        return """<?xml version="1.0" encoding="UTF-8"?>
<opml version="2.0">
  <head><title>${esc(title)}</title></head>
  <body>
$body
  </body>
</opml>"""
    }

    /** Convert YouTube Music podcast playlist items into unified [PodcastFeed] episodes. */
    fun fromYouTubePlaylist(
        playlistId: String,
        playlistTitle: String,
        items: List<Map<String, Any?>>,
        author: String = "",
        artworkUrl: String = "",
    ): PodcastFeed {
        val feedUrl = "ytmusic:playlist:$playlistId"
        val episodes = items.mapIndexedNotNull { idx, raw ->
            val vid = raw["id"]?.toString()?.ifBlank { null } ?: raw["videoId"]?.toString()?.ifBlank { null } ?: return@mapIndexedNotNull null
            val epTitle = raw["title"]?.toString()?.ifBlank { null } ?: "Episode ${idx + 1}"
            PodcastEpisode(
                id = "yt:$vid",
                feedUrl = feedUrl,
                title = epTitle,
                description = raw["description"]?.toString().orEmpty(),
                audioUrl = raw["stream_url"]?.toString()?.ifBlank { null } ?: "ytmusic:track:$vid",
                durationSec = (raw["duration_s"] as? Number)?.toLong() ?: (raw["duration"] as? Number)?.toLong() ?: 0L,
                publishedAt = raw["published_at"]?.toString().orEmpty(),
                artworkUrl = raw["artwork_url"]?.toString()?.ifBlank { null } ?: artworkUrl,
            )
        }
        return PodcastFeed(feedUrl, playlistTitle, author, "YouTube Music Podcast Playlist", artworkUrl, episodes)
    }
}
