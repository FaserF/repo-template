// SPDX-License-Identifier: MIT
package de.faserf.common.news

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DirectPublisherRssCatalogTest {
    @Test
    fun providesDirectPublisherFeedsWithoutGoogleNewsWrappers() {
        val deTop = DirectPublisherRssCatalog.feedsFor(NewsTopic.TOP, "de")
        assertTrue(deTop.isNotEmpty())
        assertTrue(deTop.none { it.url.contains("news.google.com") })

        val enTech = DirectPublisherRssCatalog.feedsFor(NewsTopic.TECHNOLOGY, "en")
        assertTrue(enTech.isNotEmpty())
        assertTrue(enTech.none { it.url.contains("news.google.com") })
    }

    @Test
    fun computesFaviconAndExtractsOgImage() {
        val fav = DirectPublisherRssCatalog.faviconUrlFor("https://www.tagesschau.de/inland/story-100.html")
        assertTrue(fav.contains("tagesschau.de"))
        assertEquals("", DirectPublisherRssCatalog.faviconUrlFor("https://news.google.com/rss/articles/abc"))

        val html = """
            <html><head>
              <meta property="og:image" content="https://images.example.org/hero.jpg?w=1200&amp;q=80" />
            </head><body></body></html>
        """.trimIndent()
        assertEquals("https://images.example.org/hero.jpg?w=1200&q=80", NewsImageEnricher.extractMetaImageUrl(html))
        assertFalse(NewsImageEnricher.extractMetaImageUrl("<meta property=\"og:image\" content=\"https://example.org/favicon.ico\"/>").isNotEmpty())
    }
}
