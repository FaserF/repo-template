// SPDX-License-Identifier: MIT
package de.faserf.pwaengine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PwaManifestFetcherTest {

    @Test
    fun parseManifestJson_resolvesFieldsRelativeUrlsAndVersion() {
        val manifest = """
            {
              "name": "Example Studio",
              "short_name": "Studio",
              "version": "2.4.1",
              "start_url": "/app/?source=pwa",
              "scope": "/app/",
              "theme_color": "#0af",
              "background_color": "#101828",
              "display": "standalone",
              "description": "Creative workspace &amp; tools",
              "icons": [
                { "src": "/icons/icon-192.png", "sizes": "192x192", "type": "image/png" },
                { "src": "/icons/icon.svg", "sizes": "any", "type": "image/svg+xml" },
                { "src": "/icons/icon-512.webp", "sizes": "256x256 512x512", "type": "image/webp" },
                { "src": "/icons/icon-512.png", "sizes": "512x512", "type": "image/png", "purpose": "any maskable" }
              ]
            }
        """.trimIndent()

        val parsed = PwaManifestFetcher.parseManifestJson(
            json = manifest,
            pageUrl = "https://example.org/home",
            baseIconFallback = "https://example.org/fallback.png",
            manifestUrl = "https://example.org/static/manifest.webmanifest",
        )

        assertEquals("Example Studio", parsed.name)
        assertEquals("Studio", parsed.shortName)
        assertEquals("2.4.1", parsed.version)
        assertEquals("https://example.org/app/?source=pwa", parsed.startUrl)
        assertEquals("https://example.org/app/", parsed.scopeUrl)
        assertEquals("#00AAFF", parsed.themeColorHex)
        assertEquals("#101828", parsed.backgroundColorHex)
        assertEquals("standalone", parsed.displayMode)
        assertEquals("https://example.org/icons/icon-512.png", parsed.iconUrl)
        assertEquals(4, parsed.icons.size)
    }

    @Test
    fun parseManifestJson_supportsVersionNameAndFallback() {
        val withVersionName = """{ "name": "Demo", "version_name": " 3.0.0-beta " }"""
        val parsedWithVersionName = PwaManifestFetcher.parseManifestJson(withVersionName, "https://example.org/")
        assertEquals("3.0.0-beta", parsedWithVersionName.version)
        assertNull(parsedWithVersionName.iconUrl)

        val withoutVersion = """{ "name": "NoVer", "display": "invalid-mode" }"""
        val parsedFallback = PwaManifestFetcher.parseManifestJson(
            withoutVersion,
            "https://example.org/",
            baseIconFallback = "https://example.org/apple-touch.png",
        )
        assertEquals(InstalledPwa.DEFAULT_VERSION, parsedFallback.version)
        assertEquals("standalone", parsedFallback.displayMode)
        assertEquals("https://example.org/apple-touch.png", parsedFallback.iconUrl)
    }

    @Test
    fun resolveUrl_handlesRelativeProtocolAndAbsoluteUrls() {
        val base = "https://example.org/portal/index.html"
        assertEquals("https://example.org/icons/app.png", PwaManifestFetcher.resolveUrl(base, "/icons/app.png"))
        assertEquals("https://example.org/portal/manifest.json", PwaManifestFetcher.resolveUrl(base, "manifest.json"))
        assertEquals("https://cdn.example.org/a.png", PwaManifestFetcher.resolveUrl(base, "//cdn.example.org/a.png"))
        assertEquals("https://other.example.com/start", PwaManifestFetcher.resolveUrl(base, "https://other.example.com/start"))
    }

    @Test
    fun extractHtmlMetadata_handlesQuotesOrderAndEntities() {
        val html = """
            <!doctype html>
            <html>
              <head>
                <title>News &amp; Weather</title>
                <meta content="#223344" name="theme-color" />
                <meta name='application-name' content='Daily Hub'>
                <meta name="description" content="Latest updates">
                <link href="/app.webmanifest" rel="manifest">
                <link sizes="180x180" rel="apple-touch-icon" href="/icons/apple-180.png">
                <link rel="icon" type="image/png" sizes="32x32" href="/favicon-32.png">
                <link rel="icon" type="image/png" sizes="192x192" href="/favicon-192.png">
              </head>
            </html>
        """.trimIndent()

        val meta = PwaManifestFetcher.extractHtmlMetadata(html, "https://example.org/news/")
        assertEquals("News & Weather", meta.title)
        assertEquals("Daily Hub", meta.applicationName)
        assertEquals("Latest updates", meta.description)
        assertEquals("#223344", meta.themeColorHex)
        assertEquals("https://example.org/app.webmanifest", meta.manifestUrl)
        assertEquals("https://example.org/icons/apple-180.png", meta.appleTouchIconUrl)
        assertEquals("https://example.org/favicon-192.png", meta.iconUrl)
    }

    @Test
    fun pwaIdFromUrl_isDeterministicAndSafe() {
        val id1 = PwaManifestFetcher.pwaIdFromUrl("https://EXAMPLE.org/")
        val id2 = PwaManifestFetcher.pwaIdFromUrl("example.org")
        val id3 = PwaManifestFetcher.pwaIdFromUrl("https://example.org/other")

        assertEquals(id1, id2)
        assertNotEquals(id1, id3)
        assertTrue(id1.matches(Regex("^[0-9a-f]{16}$")))
    }

    @Test
    fun installedPwaJson_roundTripsVersionAndTimestamps() {
        val original = InstalledPwa(
            id = "0123456789abcdef",
            name = "Example App",
            shortName = "Example",
            startUrl = "https://example.org/",
            scopeUrl = "https://example.org/",
            themeColorHex = "#112233",
            installedAtMs = 1_700_000_000_000L,
            version = "1.8.2",
            lastUpdatedMs = 1_700_005_000_000L,
        )
        val restored = InstalledPwa.fromJson(original.toJson())
        assertEquals(original, restored)
    }
}
