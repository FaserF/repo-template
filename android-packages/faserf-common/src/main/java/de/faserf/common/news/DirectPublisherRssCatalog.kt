// SPDX-License-Identifier: MIT
package de.faserf.common.news

import java.net.URI
import java.util.Locale

data class DirectRssSource(
    val id: String,
    val name: String,
    val url: String,
    val topic: NewsTopic,
    val accentHex: String,
)

/**
 * Curated high-quality direct publisher RSS 2.0 / Atom feeds with real `media:content` /
 * `enclosure` imagery and direct article URLs (zero Google News redirect wrappers).
 */
object DirectPublisherRssCatalog {
    private val deSources = listOf(
        DirectRssSource("tagesschau_top", "Tagesschau", "https://www.tagesschau.de/infoservices/alle-meldungen-100~rss2.xml", NewsTopic.TOP, "#38BDF8"),
        DirectRssSource("spiegel_top", "DER SPIEGEL", "https://www.spiegel.de/schlagzeilen/index.rss", NewsTopic.TOP, "#EF4444"),
        DirectRssSource("zeit_top", "ZEIT ONLINE", "https://newsfeed.zeit.de/index", NewsTopic.TOP, "#A78BFA"),
        DirectRssSource("sz_top", "Süddeutsche Zeitung", "https://rss.sueddeutsche.de/rss/Topthemen", NewsTopic.TOP, "#3B82F6"),
        DirectRssSource("heise_tech", "heise online", "https://www.heise.de/rss/heise-atom.xml", NewsTopic.TECHNOLOGY, "#60A5FA"),
        DirectRssSource("golem_tech", "Golem.de", "https://rss.golem.de/rss.php?feed=RSS2.0", NewsTopic.TECHNOLOGY, "#22D3EE"),
        DirectRssSource("caschy_tech", "Caschys Blog", "https://stadt-bremerhaven.de/feed/", NewsTopic.TECHNOLOGY, "#34D399"),
        DirectRssSource("tagesschau_world", "Tagesschau Ausland", "https://www.tagesschau.de/ausland/index~rss2.xml", NewsTopic.WORLD, "#A78BFA"),
        DirectRssSource("spiegel_world", "SPIEGEL Ausland", "https://www.spiegel.de/ausland/index.rss", NewsTopic.WORLD, "#F87171"),
        DirectRssSource("tagesschau_biz", "Tagesschau Wirtschaft", "https://www.tagesschau.de/wirtschaft/index~rss2.xml", NewsTopic.BUSINESS, "#34D399"),
        DirectRssSource("spiegel_biz", "SPIEGEL Wirtschaft", "https://www.spiegel.de/wirtschaft/index.rss", NewsTopic.BUSINESS, "#10B981"),
        DirectRssSource("spektrum_sci", "Spektrum.de", "https://www.spektrum.de/alias/rss/spektrum-de-rss-feed/996406", NewsTopic.SCIENCE, "#22D3EE"),
        DirectRssSource("tagesschau_sci", "Tagesschau Wissen", "https://www.tagesschau.de/wissen/index~rss2.xml", NewsTopic.SCIENCE, "#06B6D4"),
        DirectRssSource("sportschau", "Sportschau", "https://www.sportschau.de/index~rss2.xml", NewsTopic.SPORTS, "#F59E0B"),
        DirectRssSource("spiegel_kultur", "SPIEGEL Kultur", "https://www.spiegel.de/kultur/index.rss", NewsTopic.ENTERTAINMENT, "#F472B6"),
        DirectRssSource("spiegel_gesundheit", "SPIEGEL Gesundheit", "https://www.spiegel.de/gesundheit/index.rss", NewsTopic.HEALTH, "#4ADE80"),
        DirectRssSource("tagesschau_inland", "Tagesschau Inland", "https://www.tagesschau.de/inland/index~rss2.xml", NewsTopic.LOCAL, "#FB923C"),
    )

    private val enSources = listOf(
        DirectRssSource("bbc_top", "BBC News", "https://feeds.bbci.co.uk/news/rss.xml", NewsTopic.TOP, "#EF4444"),
        DirectRssSource("npr_top", "NPR", "https://feeds.npr.org/1001/rss.xml", NewsTopic.TOP, "#38BDF8"),
        DirectRssSource("guardian_world", "The Guardian", "https://www.theguardian.com/world/rss", NewsTopic.WORLD, "#60A5FA"),
        DirectRssSource("bbc_world", "BBC World", "https://feeds.bbci.co.uk/news/world/rss.xml", NewsTopic.WORLD, "#A78BFA"),
        DirectRssSource("arstechnica", "Ars Technica", "https://feeds.arstechnica.com/arstechnica/index", NewsTopic.TECHNOLOGY, "#FB923C"),
        DirectRssSource("theverge", "The Verge", "https://www.theverge.com/rss/index.xml", NewsTopic.TECHNOLOGY, "#E879F9"),
        DirectRssSource("techcrunch", "TechCrunch", "https://techcrunch.com/feed/", NewsTopic.TECHNOLOGY, "#34D399"),
        DirectRssSource("bbc_biz", "BBC Business", "https://feeds.bbci.co.uk/news/business/rss.xml", NewsTopic.BUSINESS, "#10B981"),
        DirectRssSource("sciencedaily", "ScienceDaily", "https://www.sciencedaily.com/rss/top/science.xml", NewsTopic.SCIENCE, "#22D3EE"),
        DirectRssSource("bbc_sci", "BBC Science", "https://feeds.bbci.co.uk/news/science_and_environment/rss.xml", NewsTopic.SCIENCE, "#06B6D4"),
        DirectRssSource("espn", "ESPN", "https://www.espn.com/espn/rss/news", NewsTopic.SPORTS, "#F59E0B"),
        DirectRssSource("bbc_ent", "BBC Entertainment", "https://feeds.bbci.co.uk/news/entertainment_and_arts/rss.xml", NewsTopic.ENTERTAINMENT, "#F472B6"),
        DirectRssSource("bbc_health", "BBC Health", "https://feeds.bbci.co.uk/news/health/rss.xml", NewsTopic.HEALTH, "#4ADE80"),
        DirectRssSource("bbc_local", "BBC UK", "https://feeds.bbci.co.uk/news/uk/rss.xml", NewsTopic.LOCAL, "#FB923C"),
    )

    fun feedsFor(topic: NewsTopic, langCode: String): List<DirectRssSource> {
        val pool = if (langCode.lowercase(Locale.ROOT).startsWith("de")) deSources else enSources
        val matched = pool.filter { it.topic == topic }
        return if (matched.isNotEmpty()) matched else pool.filter { it.topic == NewsTopic.TOP }.take(2)
    }

    fun allForLanguage(langCode: String): List<DirectRssSource> =
        if (langCode.lowercase(Locale.ROOT).startsWith("de")) deSources else enSources

    fun faviconUrlFor(articleUrl: String): String {
        val host = runCatching { URI(articleUrl.trim()).host.orEmpty() }.getOrDefault("")
            .removePrefix("www.")
            .lowercase(Locale.ROOT)
        if (host.isBlank() || host.contains("news.google.com")) return ""
        return "https://www.google.com/s2/favicons?domain=$host&sz=64"
    }

    fun topicAccentHex(topicId: String): String =
        NewsTopic.fromId(topicId)?.defaultAccentHex ?: "#38BDF8"

    fun estimateReadMinutes(title: String, summary: String): Int {
        val words = ("$title $summary").trim().split(Regex("\\s+")).count { it.isNotBlank() }
        return (words / 180).coerceAtLeast(2)
    }
}
