// SPDX-License-Identifier: MIT
package de.faserf.updater

import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class MorphePortalSourceTest {
    private lateinit var server: MockWebServer
    private lateinit var source: MorphePortalSource

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        source = MorphePortalSource()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun parseCatalogSupportsDualKeysAndAppId() {
        val json = """
            {
              "apps": [
                {
                  "app_id": "yt-morphe",
                  "name": "YouTube Morphe",
                  "app_name": "youtube",
                  "url": "/api/v1/morphe/download/yt.apk",
                  "version": "21.40.1"
                },
                {
                  "name": null,
                  "app_name": "youtube-music",
                  "download_url": "https://cdn.example.org/music.apk",
                  "url": "/ignored-fallback.apk",
                  "version_name": "8.10.2"
                }
              ]
            }
        """.trimIndent()
        val parsed = MorphePortalSource.parseCatalogJson(json, "https://hub.example.org")
        assertEquals(2, parsed.apps.size)

        val first = parsed.apps[0]
        assertEquals("yt-morphe", first.appId)
        assertEquals("YouTube Morphe", first.appName)
        assertEquals("app.morphe.android.youtube", first.packageName)
        assertEquals("https://hub.example.org/api/v1/morphe/download/yt.apk", first.downloadUrl)
        assertEquals("21.40.1", first.versionName)

        val second = parsed.apps[1]
        assertEquals("", second.appId)
        assertEquals("youtube-music", second.appName)
        assertEquals("https://cdn.example.org/music.apk", second.downloadUrl)
        assertEquals("8.10.2", second.versionName)
    }

    @Test
    fun triggerRebuildUsesHubEndpointAndSendsExpectedPayload() = runTest {
        server.enqueue(MockResponse().setResponseCode(202).setBody("""{"ok":true}"""))
        val base = server.url("").toString().trimEnd('/')

        val result = source.triggerRebuild(
            portalBaseUrl = base,
            feedToken = "tok-123",
            targetApps = "youtube",
            forceFullRebuild = true,
            skipDeploy = false,
            appId = "yt-morphe",
        )

        assertTrue(result.isSuccess)
        assertEquals(1, server.requestCount)
        val req = server.takeRequest()
        assertEquals("POST", req.method)
        assertEquals("/api/v1/morphe/run", req.path)
        assertEquals("tok-123", req.getHeader("X-Feed-Token"))
        val body = JSONObject(req.body.readUtf8())
        assertEquals("yt-morphe", body.getString("app_id"))
        assertEquals("youtube", body.getString("target_apps"))
        assertEquals(true, body.getBoolean("force_full_rebuild"))
        assertEquals(false, body.getBoolean("skip_deploy"))
    }

    @Test
    fun triggerRebuildAvoidsDoubleMorphePrefix() = runTest {
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"ok":true}"""))
        val hubScoped = server.url("/api/v1/morphe").toString().trimEnd('/')

        val result = source.triggerRebuild(portalBaseUrl = hubScoped, appId = "yt-morphe")

        assertTrue(result.isSuccess)
        assertEquals(1, server.requestCount)
        assertEquals("/api/v1/morphe/run", server.takeRequest().path)
    }

    @Test
    fun triggerRebuildFallsBackToLegacyOn404() = runTest {
        server.enqueue(MockResponse().setResponseCode(404))
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"ok":true}"""))
        val base = server.url("").toString().trimEnd('/')

        val result = source.triggerRebuild(portalBaseUrl = base, targetApps = "music")

        assertTrue(result.isSuccess)
        assertEquals(2, server.requestCount)
        assertEquals("/api/v1/morphe/run", server.takeRequest().path)
        val legacyReq = server.takeRequest()
        assertEquals("/api/run", legacyReq.path)
        val body = JSONObject(legacyReq.body.readUtf8())
        assertEquals("", body.getString("app_id"))
        assertEquals("music", body.getString("target_apps"))
    }

    @Test
    fun triggerRebuildDoesNotFallbackOnNon404Error() = runTest {
        server.enqueue(MockResponse().setResponseCode(403))
        val base = server.url("").toString().trimEnd('/')

        val result = source.triggerRebuild(portalBaseUrl = base)

        assertTrue(result.isFailure)
        assertEquals(1, server.requestCount)
        assertEquals("/api/v1/morphe/run", server.takeRequest().path)
        assertTrue(result.exceptionOrNull()!!.message!!.contains("HTTP 403"))
    }

    @Test
    fun triggerRebuildRespectsExplicitLegacyAndHubFlags() = runTest {
        server.enqueue(MockResponse().setResponseCode(200))
        server.enqueue(MockResponse().setResponseCode(404))
        val base = server.url("").toString().trimEnd('/')

        assertTrue(source.triggerRebuild(portalBaseUrl = base, useHubApi = false).isSuccess)
        assertEquals("/api/run", server.takeRequest().path)

        val hubOnly = source.triggerRebuild(portalBaseUrl = base, useHubApi = true)
        assertTrue(hubOnly.isFailure)
        assertEquals(2, server.requestCount)
        assertEquals("/api/v1/morphe/run", server.takeRequest().path)
    }

    @Test
    fun resolveRebuildUrlsHandlesSubpathAndPrefixBoundary() {
        assertEquals(
            "https://host/sub/api/v1/morphe/run" to "https://host/sub/api/run",
            MorphePortalSource.resolveRebuildUrls("https://host/sub/api/v1/morphe/"),
        )
        assertEquals(
            "https://host/api/v1/morphe-legacy/api/v1/morphe/run" to "https://host/api/v1/morphe-legacy/api/run",
            MorphePortalSource.resolveRebuildUrls("https://host/api/v1/morphe-legacy"),
        )
    }

    @Test
    fun parseCatalogCapturesBuildSignatureAndFallsBackToMorpheSubpath() = runTest {
        server.enqueue(MockResponse().setResponseCode(404))
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """
                {
                  "apps": [
                    {
                      "name": "youtube",
                      "package_name": "app.morphe.android.youtube",
                      "version_name": "20.14.43",
                      "sha256": "sha256:abcdef",
                      "patch_version": "5.12.0",
                      "url": "/download/yt.apk"
                    }
                  ]
                }
                """.trimIndent(),
            ),
        )
        val base = server.url("").toString().trimEnd('/')
        val res = source.fetchCatalog(base)
        assertTrue(res.isSuccess)
        assertEquals(2, server.requestCount)
        assertEquals("/api/v1/catalog.json", server.takeRequest().path)
        assertEquals("/api/v1/morphe/catalog.json", server.takeRequest().path)
        val app = res.getOrThrow().apps.single()
        assertEquals("5.12.0", app.buildSignature)
        assertEquals("abcdef", app.sha256)
        assertEquals("$base/download/yt.apk", app.downloadUrl)
    }
}
