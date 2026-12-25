// SPDX-License-Identifier: MIT
package de.faserf.updater

import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class FaserfGithubGatewayTest {
    @get:Rule
    val tempDir = TemporaryFolder()

    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun gateway(clock: () -> Long = { 1_000L }): FaserfGithubGateway {
        val base = server.url("/").toString().trimEnd('/')
        val cacheStore = UpdateCacheStore(tempDir.newFile("update-cache-${System.nanoTime()}.json"))
        val client = OkHttpClient.Builder().build()
        val repo = UpdateRepository(cache = cacheStore, client = client, clockSec = clock)
        return FaserfGithubGateway(
            updateRepository = repo,
            cacheFile = tempDir.newFile("gw-cache-${System.nanoTime()}.json"),
            client = client,
            defaultTtlSeconds = 300L,
            apiBaseUrl = base,
            webBaseUrl = base,
            rawBaseUrl = base,
            clockSec = clock,
        )
    }

    @Test
    fun etag304ReusesCachedBodyWithoutLosingContent() = runTest {
        var now = 1_000L
        val gw = gateway { now }
        val targetUrl = server.url("/repos/FaserF/example/raw/config.json").toString()

        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("ETag", "\"etag-v1\"")
                .setBody("""{"ok":true}"""),
        )
        server.enqueue(
            MockResponse()
                .setResponseCode(304)
                .setHeader("ETag", "\"etag-v1\""),
        )

        val first = gw.fetchRawText(targetUrl)
        assertNotNull(first)
        assertEquals(200, first!!.httpCode)
        assertFalse(first.fromCache)
        assertEquals("\"etag-v1\"", first.etag)
        assertEquals("""{"ok":true}""", first.body)
        server.takeRequest()

        now += 600L // past TTL, must revalidate with If-None-Match
        val second = gw.fetchRawText(targetUrl)
        assertNotNull(second)
        assertEquals(304, second!!.httpCode)
        assertTrue(second.fromCache)
        assertEquals("""{"ok":true}""", second.body)

        val req2 = server.takeRequest()
        assertEquals("\"etag-v1\"", req2.getHeader("If-None-Match"))
    }

    @Test
    fun rateLimit429FallsBackToAtomAndRawChangelog() = runTest {
        val gw = gateway()

        // 1. Releases API returns 429
        server.enqueue(MockResponse().setResponseCode(429).setHeader("Retry-After", "120"))
        // 2. Atom feed succeeds
        val atomXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <feed xmlns="http://www.w3.org/2005/Atom">
              <entry>
                <title>v2.1.0</title>
                <updated>2026-12-20T10:15:00Z</updated>
                <link rel="alternate" href="https://github.com/FaserF/example/releases/tag/v2.1.0"/>
              </entry>
            </feed>
        """.trimIndent()
        server.enqueue(MockResponse().setResponseCode(200).setBody(atomXml))
        // 3. Raw CHANGELOG.md succeeds with notes for v2.1.0
        val changelog = """
            # Changelog

            ## [2.1.0] - 2026-12-20
            ### Features
            - Unified 5-pillar settings menu
            - Calming soundscape engine
        """.trimIndent()
        server.enqueue(MockResponse().setResponseCode(200).setBody(changelog))

        val notes = gw.fetchInstalledVersionChangelog("FaserF/example", "2.1.0")
        assertEquals("2.1.0", notes.versionName)
        assertEquals("2026-12-20", notes.releaseDate)
        assertEquals(UpdateSource.ATOM, notes.source)
        assertTrue(notes.markdown.contains("Unified 5-pillar settings menu"))
    }

    @Test
    fun rateLimit403AtomOnlyExtractsReleaseDateAndLink() = runTest {
        val gw = gateway()

        server.enqueue(MockResponse().setResponseCode(403).setHeader("X-RateLimit-Remaining", "0"))
        val atomXml = """
            <feed xmlns="http://www.w3.org/2005/Atom">
              <entry>
                <title>Release v1.4.2</title>
                <updated>2026-11-30T08:00:00Z</updated>
                <link rel="alternate" href="https://github.com/FaserF/example/releases/tag/v1.4.2"/>
              </entry>
            </feed>
        """.trimIndent()
        server.enqueue(MockResponse().setResponseCode(200).setBody(atomXml))
        server.enqueue(MockResponse().setResponseCode(404))

        val releases = gw.fetchReleases("FaserF/example", force = true)
        assertEquals(1, releases.size)
        assertEquals("v1.4.2", releases.first().tagName)

        val notes = gw.fetchInstalledVersionChangelog("FaserF/example", "1.4.2")
        assertEquals("2026-11-30", notes.releaseDate)
        assertEquals(UpdateSource.ATOM, notes.source)
        assertTrue(notes.releaseUrl.orEmpty().endsWith("/releases/tag/v1.4.2"))
    }

    @Test
    fun installedVersionChangelogExtractsExactApiReleaseAndFallsBackToBundled() = runTest {
        val gw = gateway()
        val apiJson = """
            [
              {
                "tag_name": "v3.0.0",
                "name": "v3.0.0",
                "prerelease": false,
                "draft": false,
                "published_at": "2026-12-25T09:30:00Z",
                "html_url": "https://github.com/FaserF/example/releases/tag/v3.0.0",
                "body": "### Added\n- Future release"
              },
              {
                "tag_name": "v2.9.1",
                "name": "v2.9.1",
                "prerelease": false,
                "draft": false,
                "published_at": "2026-12-10T12:00:00Z",
                "html_url": "https://github.com/FaserF/example/releases/tag/v2.9.1",
                "body": "### Fixed\n- Installed version hotfix"
              }
            ]
        """.trimIndent()
        server.enqueue(MockResponse().setResponseCode(200).setBody(apiJson))

        val matched = gw.fetchInstalledVersionChangelog("FaserF/example", "2.9.1")
        assertEquals("2026-12-10", matched.releaseDate)
        assertEquals(UpdateSource.API, matched.source)
        assertTrue(matched.markdown.contains("Installed version hotfix"))
        assertFalse(matched.markdown.contains("Future release"))

        // Offline bundled fallback when API, Atom, and raw fail
        val offlineGw = gateway()
        server.enqueue(MockResponse().setResponseCode(503))
        server.enqueue(MockResponse().setResponseCode(503))
        server.enqueue(MockResponse().setResponseCode(503))
        val bundled = """
            ## [2.8.0] - 2026-10-01
            - Offline bundled note
        """.trimIndent()
        val offlineNotes = offlineGw.fetchInstalledVersionChangelog(
            ownerRepo = "FaserF/example",
            versionName = "2.8.0",
            bundledChangelogMarkdown = bundled,
        )
        assertEquals("2026-10-01", offlineNotes.releaseDate)
        assertEquals(UpdateSource.CACHE, offlineNotes.source)
        assertTrue(offlineNotes.markdown.contains("Offline bundled note"))
    }

    @Test
    fun githubLinksVerifyOwnerRepoAndRejectSpoofedUrls() {
        assertEquals("https://github.com/FaserF/repo-template", FaserfGithubLinks.repoUrl("FaserF/repo-template"))
        assertEquals(
            "https://api.github.com/repositories/12345/releases/latest",
            FaserfGithubLinks.repoIdLatestReleaseApiUrl(12345L),
        )
        assertEquals(
            "https://raw.githubusercontent.com/FaserF/repo-template/main/plugin.json",
            FaserfGithubLinks.pluginManifestUrl("FaserF/repo-template", "plugin.json"),
        )
        assertTrue(
            FaserfGithubLinks.verifyTrustedAssetUrl(
                "https://github.com/FaserF/repo-template/releases/download/v1.0.0/app.apk",
                "FaserF/repo-template",
            ),
        )
        assertFalse(
            FaserfGithubLinks.verifyTrustedAssetUrl(
                "https://github.com/OtherUser/repo-template/releases/download/v1.0.0/app.apk",
                "FaserF/repo-template",
            ),
        )
        assertFalse(
            FaserfGithubLinks.verifyTrustedAssetUrl(
                "http://github.com/FaserF/repo-template/releases/download/v1.0.0/app.apk",
                "FaserF/repo-template",
            ),
        )
        assertFalse(
            FaserfGithubLinks.verifyTrustedAssetUrl(
                "https://evil.example/FaserF/repo-template/app.apk",
                "FaserF/repo-template",
            ),
        )
    }
}
