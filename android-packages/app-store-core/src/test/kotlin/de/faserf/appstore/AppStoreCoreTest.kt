// SPDX-License-Identifier: MIT
package de.faserf.appstore

import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class AppStoreCoreTest {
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

    @Test
    fun playMarketUriBuilderGeneratesValidUrisAndFallbacks() {
        assertEquals("market://details?id=org.videolan.vlc", PlayMarketUriBuilder.detailsUri("org.videolan.vlc"))
        assertEquals(
            "https://play.google.com/store/apps/details?id=org.videolan.vlc",
            PlayMarketUriBuilder.detailsWebUrl("org.videolan.vlc"),
        )
        assertEquals(
            "market://search?q=jellyfin+tv&c=apps&cat=media",
            PlayMarketUriBuilder.searchUri("jellyfin tv", StoreCategory.MEDIA),
        )
        assertEquals(
            "market://apps/collection/topselling_free",
            PlayMarketUriBuilder.collectionUri("topselling_free"),
        )
        assertEquals(2, PlayMarketUriBuilder.detailsCandidates("com.netflix.ninja").size)
        assertFalse(PlayMarketUriBuilder.isValidPackageId("bad pkg; rm -rf /"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun playMarketUriBuilderRejectsInvalidPackageId() {
        PlayMarketUriBuilder.detailsUri("not a package")
    }

    @Test
    fun curatedCatalogFiltersByPlatformAndCategory() {
        val tvStreaming = CuratedStoreCatalog.forPlatform(StorePlatform.ANDROID_TV, StoreCategory.STREAMING)
        assertTrue(tvStreaming.any { it.id == "com.netflix.ninja" })
        assertTrue(tvStreaming.none { it.id == "com.netflix.mediaclient" })

        val desktopMessaging = CuratedStoreCatalog.forPlatform(StorePlatform.WINDOWS_DESKTOP, StoreCategory.MESSAGING)
        assertTrue(desktopMessaging.any { it.wingetId == "Telegram.TelegramDesktop" })

        val hits = CuratedStoreCatalog.search("jellyfin", StorePlatform.ANDROID_TV)
        assertEquals("org.jellyfin.androidtv", hits.first().id)
        assertTrue(CuratedStoreCatalog.entries.all { !it.iconUrl.isNullOrBlank() })
        assertTrue(CuratedStoreCatalog.entries.all { it.iconUrl!!.startsWith("https://") })
    }

    @Test
    fun fdroidClientUsesSearchAppsEndpointAndEnrichesPackageMetadata() = runTest {
        // 1) search.f-droid.org/api/search_apps response (package ID derived from url, no versionCode yet)
        server.enqueue(
            MockResponse().setBody(
                """
                {
                  "apps": [
                    {
                      "name": "VLC",
                      "summary": "Media player",
                      "icon": "https://f-droid.org/repo/icons/org.videolan.vlc.png",
                      "url": "https://f-droid.org/en/packages/org.videolan.vlc/"
                    }
                  ]
                }
                """.trimIndent(),
            ),
        )
        // 2) Enrichment call to /api/v1/packages/org.videolan.vlc
        server.enqueue(
            MockResponse().setBody(
                """
                {
                  "name": "VLC",
                  "suggestedVersionCode": 13060000,
                  "packages": [
                    { "versionName": "3.6.0", "versionCode": 13060000, "hash": "hash-search" }
                  ]
                }
                """.trimIndent(),
            ),
        )
        // 3) Direct packageDetails() call
        server.enqueue(
            MockResponse().setBody(
                """
                {
                  "name": "VLC",
                  "suggestedVersionCode": 13060001,
                  "packages": [
                    { "versionName": "3.6.1", "versionCode": 13060001, "hash": "abc123" }
                  ]
                }
                """.trimIndent(),
            ),
        )

        val base = server.url("/").toString().trimEnd('/')
        val client = FDroidApiClient(baseUrl = base, searchBaseUrl = base)
        val search = client.search("vlc").getOrThrow()
        assertEquals(1, search.size)
        assertEquals("org.videolan.vlc", search.first().id)
        assertEquals("3.6.0", search.first().versionName)
        assertEquals(13060000L, search.first().versionCode)
        assertEquals("$base/repo/org.videolan.vlc_13060000.apk", search.first().downloadUrl)
        assertEquals("https://f-droid.org/repo/icons/org.videolan.vlc.png", search.first().iconUrl)
        assertEquals("hash-search", search.first().sha256)

        val searchReq = server.takeRequest()
        assertEquals("/api/search_apps?q=vlc", searchReq.path)
        val enrichReq = server.takeRequest()
        assertEquals("/api/v1/packages/org.videolan.vlc", enrichReq.path)

        val details = client.packageDetails("org.videolan.vlc").getOrThrow()
        assertNotNull(details)
        assertEquals("3.6.1", details!!.versionName)
        assertEquals("abc123", details.sha256)
    }

    @Test
    fun githubReleasesClientSelectsPlatformAppropriateAsset() = runTest {
        val body = """
            {
              "tag_name": "v0.18.0",
              "name": "Jellyfin Android TV",
              "html_url": "https://github.com/jellyfin/jellyfin-androidtv/releases/tag/v0.18.0",
              "body": "Performance improvements\nBug fixes",
              "assets": [
                { "name": "app-arm64.apk", "browser_download_url": "https://example.invalid/app-arm64.apk", "size": 42000 },
                { "name": "setup-x64.exe", "browser_download_url": "https://example.invalid/setup-x64.exe", "size": 84000 }
              ]
            }
        """.trimIndent()
        server.enqueue(MockResponse().setBody(body))
        server.enqueue(MockResponse().setBody(body))

        val client = GitHubReleasesClient(apiBaseUrl = server.url("/").toString().trimEnd('/'))
        val tv = client.latestRelease("jellyfin/jellyfin-androidtv", StorePlatform.ANDROID_TV).getOrThrow()
        assertEquals("0.18.0", tv?.versionName)
        assertEquals("https://example.invalid/app-arm64.apk", tv?.downloadUrl)

        val win = client.latestRelease("jellyfin/jellyfin-androidtv", StorePlatform.WINDOWS_DESKTOP).getOrThrow()
        assertEquals("https://example.invalid/setup-x64.exe", win?.downloadUrl)
    }

    @Test
    fun remoteInstallProtocolRoundTripsCommandsAndAcks() {
        val cmd = RemoteInstallProtocol.RemoteInstallCommand(
            commandId = "cmd-42",
            action = RemoteInstallProtocol.ACTION_INSTALL,
            appId = "org.jellyfin.androidtv",
            backend = StoreBackend.GITHUB_RELEASES,
            title = "Jellyfin TV",
            versionCode = 180L,
            versionName = "0.18.0",
            downloadUrl = "https://example.invalid/jf.apk",
            targetDeviceId = "living-room-tv",
            preferSilent = true,
        )
        val decoded = RemoteInstallProtocol.decodeCommand(RemoteInstallProtocol.encodeCommand(cmd)).getOrThrow()
        assertEquals(cmd.commandId, decoded.commandId)
        assertEquals(StoreBackend.GITHUB_RELEASES, decoded.backend)
        assertEquals("org.jellyfin.androidtv", decoded.toInstallRequest().appId)

        val ack = RemoteInstallProtocol.RemoteInstallAck(
            commandId = "cmd-42",
            appId = "org.jellyfin.androidtv",
            state = InstallState.COMPLETED,
            message = "Installed silently",
            deviceId = "living-room-tv",
            progressPct = 100,
        )
        val decodedAck = RemoteInstallProtocol.decodeAck(RemoteInstallProtocol.encodeAck(ack)).getOrThrow()
        assertEquals(InstallState.COMPLETED, decodedAck.state)
        assertEquals(100, decodedAck.progressPct)
    }

    @Test
    fun configRequiresBothEnableFlagAndTosForGplayApi() {
        assertFalse(AppStoreConfig(enableGplayApi = true, gplayApiTosAccepted = false).isGplayApiPermitted)
        assertFalse(AppStoreConfig(enableGplayApi = false, gplayApiTosAccepted = true).isGplayApiPermitted)
        assertTrue(AppStoreConfig(enableGplayApi = true, gplayApiTosAccepted = true).isGplayApiPermitted)
    }

    @Test
    fun hasUpdateUsesSemVerOrderingAndVersionCodePrecedence() {
        assertTrue(isNewerVersion("1.2.1", "1.2.0"))
        assertTrue(isNewerVersion("v2.0.0", "1.9.9"))
        assertTrue(isNewerVersion("1.0.0", "1.0.0-beta.1"))
        assertTrue(isNewerVersion("1.0.0-beta.2", "1.0.0-beta.1"))
        assertFalse(isNewerVersion("1.2.0", "v1.2.0"))
        assertFalse(isNewerVersion("0.5.6", "0.8.9-dev0"))
        assertFalse(isNewerVersion("1.0.0-rc.1", "1.0.0"))

        val olderRemote = StoreAppListing(
            id = "org.example.app",
            title = "Example",
            backend = StoreBackend.GITHUB_RELEASES,
            versionName = "0.5.6",
            installedVersionName = "0.8.9-dev0",
        )
        assertFalse(olderRemote.hasUpdate)

        val newerCode = olderRemote.copy(versionCode = 20L, installedVersionCode = 19L)
        assertTrue(newerCode.hasUpdate)

        val olderCode = olderRemote.copy(versionName = "9.9.9", versionCode = 18L, installedVersionCode = 19L)
        assertFalse(olderCode.hasUpdate)
    }
}
