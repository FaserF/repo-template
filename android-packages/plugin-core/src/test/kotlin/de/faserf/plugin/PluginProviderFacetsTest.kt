// SPDX-License-Identifier: MIT
package de.faserf.plugin

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class PluginProviderFacetsTest {

    @Test
    fun `parses v2 manifest fields and round-trips json`() {
        val yaml = """
            slug: cinema-plus
            name: "Cinema Plus"
            version: "2.1.0"
            schema_version: "2.0"
            builtin: true
            removable: true
            core_protected: false
            default_enabled: false
            kind: media_provider
            category: media
            virtual_app_id: cinema_plus
            platforms:
              - android_tv
              - android_phone
            facets:
              - virtual_app
              - media_catalog
            capabilities:
              - virtual_app
              - cinema_source
              - audio_source
              - smart_home_interface
              - connector_interface
              - widget_provider
              - system_feature
              - pwa_host
        """.trimIndent()

        val manifest = PluginYamlParser.parseManifest(yaml)
        assertEquals("2.0", manifest.schemaVersion)
        assertEquals(PluginKind.MEDIA_PROVIDER, manifest.kind)
        assertEquals(listOf(PluginPlatform.ANDROID_TV, PluginPlatform.ANDROID_PHONE), manifest.platforms)
        assertFalse(manifest.defaultEnabled)
        assertFalse(manifest.coreProtected)
        assertFalse(manifest.isProtected)
        assertEquals("media", manifest.category)
        assertEquals("cinema_plus", manifest.virtualAppId)
        assertEquals(listOf("virtual_app", "media_catalog"), manifest.facets)
        assertTrue(manifest.supportsPlatform(PluginPlatform.ANDROID_TV))
        assertFalse(manifest.supportsPlatform(PluginPlatform.WINDOWS))
        assertEquals(8, manifest.capabilities.size)

        val roundTripped = PluginManifest.fromJson(manifest.toJson())
        assertEquals(manifest.slug, roundTripped.slug)
        assertEquals(manifest.kind, roundTripped.kind)
        assertEquals(manifest.platforms, roundTripped.platforms)
        assertEquals(manifest.defaultEnabled, roundTripped.defaultEnabled)
        assertEquals(manifest.coreProtected, roundTripped.coreProtected)
        assertEquals(manifest.facets, roundTripped.facets)
        assertEquals(manifest.virtualAppId, roundTripped.virtualAppId)
        assertEquals(manifest.category, roundTripped.category)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `rejects unsupported schema version`() {
        PluginYamlParser.parseManifest("slug: bad\nversion: 1.0.0\nschema_version: \"9.9\"")
    }

    @Test
    fun `os capability registry aggregates all 6 composable facets and isolates errors`() = runTest {
        val tmpDir = Files.createTempDirectory("facets-test").toFile()
        try {
            val store = PluginConfigStore(tmpDir)
            val registry = PluginRegistry()
            val fullManifest = PluginManifest(
                slug = "super-plugin",
                name = "Super Plugin",
                version = "2.0.0",
                schemaVersion = "2.0",
                builtin = true,
                removable = true,
                kind = PluginKind.HYBRID,
                platforms = listOf(PluginPlatform.ANDROID_TV, PluginPlatform.ANDROID_PHONE),
            )
            val brokenManifest = PluginManifest(
                slug = "broken-media",
                name = "Broken Media",
                version = "1.0.0",
                kind = PluginKind.MEDIA_PROVIDER,
            )

            registry.register(
                object : LauncherPlugin {
                    override val manifest = fullManifest
                    override suspend fun checkHealth() = PluginHealthReport(manifest.slug, PluginHealthStatus.HEALTHY)
                    override fun virtualAppFacet() = object : VirtualAppContribution {
                        override val appId = "super_app"
                        override val virtualPackage = "de.faserf.virtual.super"
                        override val title = "Super"
                        override val iconKey = "super"
                        override val category = "general"
                        override val supportsTv = true
                        override val supportsPhone = true
                        override val supportsDesktop = false
                        override val supportsWeb = false
                        override val deepLink = "faserf-app://super_app"
                        override suspend fun renderPage(route: String, params: Map<String, String>) =
                            PluginUiPage(route, "Super Home")
                    }
                    override fun mediaCatalogFacet() = object : MediaCatalogProvider {
                        override suspend fun libraries() = listOf(PluginMediaLibrary("lib1", "Movies", "movie", 42))
                        override suspend fun watchNext() = listOf(PluginMediaItem("m1", "lib1", "Horizon"))
                        override suspend fun liveTvChannels() = listOf(PluginLiveChannel("c1", "News One"))
                        override suspend fun search(query: String) = listOf(PluginMediaItem("m2", "lib1", "Hit $query"))
                    }
                    override fun audioSourceFacet() = object : AudioSourceProvider {
                        override suspend fun searchTracks(query: String) =
                            listOf(PluginAudioTrack("t1", "Track $query", "Artist", sourcePlugin = manifest.slug))
                        override suspend fun resolveAudioStream(trackId: String) =
                            PluginAudioStream(trackId, "https://audio.example/stream.mp3")
                    }
                    override fun smartHomeFacet() = object : SmartHomeInterfaceProvider {
                        override suspend fun listEntities(domainFilter: String?) =
                            listOf(PluginSmartHomeEntity("light.desk", "light", "Desk", "on"))
                        override suspend fun callService(
                            domain: String,
                            service: String,
                            entityId: String?,
                            data: Map<String, Any?>,
                        ) = PluginActionResult(true, "called $domain.$service")
                        override suspend fun dashboardPaths() = listOf("/lovelace/home")
                    }
                    override fun connectorFacet() = object : ConnectorInterfaceProvider {
                        override suspend fun summaryCards() = listOf(PluginConnectorCard("k1", "Status", value = "OK"))
                        override suspend fun quickActions() = listOf(PluginQuickAction("qa1", "Sync"))
                        override suspend fun connectorSearch(query: String) =
                            listOf(PluginSearchHit("sh1", manifest.slug, "Conn $query", score = 5.0))
                    }
                    override fun automationFacet() = object : AutomationProvider {
                        override suspend fun triggerSpecs() = listOf(PluginAutomationTriggerSpec("tr1", "Motion"))
                        override suspend fun actionSpecs() = listOf(PluginAutomationActionSpec("ac1", "Flash"))
                        override suspend fun executeAutomationAction(actionId: String, params: Map<String, Any?>) =
                            PluginActionResult(true, "ran $actionId")
                    }
                },
            )
            registry.register(
                object : LauncherPlugin {
                    override val manifest = brokenManifest
                    override suspend fun checkHealth() = PluginHealthReport(manifest.slug, PluginHealthStatus.UNAVAILABLE)
                    override fun mediaCatalogFacet() = object : MediaCatalogProvider {
                        override suspend fun watchNext(): List<PluginMediaItem> = throw IllegalStateException("offline")
                    }
                },
            )

            val os = OsCapabilityRegistry(registry, store)
            assertEquals(1, os.virtualApps(PluginPlatform.ANDROID_TV).size)
            assertEquals(0, os.virtualApps(PluginPlatform.WEB).size)
            assertEquals(1, os.allWatchNext(PluginPlatform.ANDROID_TV).size)
            assertEquals(1, os.allLiveTvChannels(PluginPlatform.ANDROID_TV).size)
            assertEquals(1, os.searchMedia("sky", PluginPlatform.ANDROID_TV).size)
            assertEquals(1, os.searchAudioTracks("jazz", PluginPlatform.ANDROID_TV).size)
            assertEquals(1, os.listAllSmartHomeEntities("light", PluginPlatform.ANDROID_TV).size)
            assertEquals(1, os.allConnectorCards(PluginPlatform.ANDROID_TV).size)
            assertEquals(1, os.allQuickActions(PluginPlatform.ANDROID_TV).size)
            assertEquals(1, os.allTriggerSpecs(PluginPlatform.ANDROID_TV).size)
            assertEquals(1, os.allActionSpecs(PluginPlatform.ANDROID_TV).size)
            assertEquals(1, registry.providersOf<AudioSourceProvider>(store, PluginPlatform.ANDROID_PHONE).size)
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun `sandboxed launcher plugin exposes declared v2 facets from js hooks`() = runTest {
        val manifest = PluginManifest(
            slug = "js-demo",
            name = "JS Demo",
            version = "2.0.0",
            schemaVersion = "2.0",
            facets = listOf(
                PluginFacetNames.VIRTUAL_APP,
                PluginFacetNames.MEDIA_CATALOG,
                PluginFacetNames.AUDIO_SOURCE,
                PluginFacetNames.SMART_HOME,
                PluginFacetNames.CONNECTOR,
                PluginFacetNames.AUTOMATION,
            ),
        )
        val hooksJson = """
            {
              "onVirtualAppPage": { "route": "/home", "title": "JS Page" },
              "onMediaBrowse": { "items": [{ "id": "v1", "title": "Clip 1" }] },
              "onMediaResolveStream": { "url": "https://cdn.example/video.m3u8", "is_live": false },
              "onAudioSearch": { "items": [{ "id": "a1", "title": "Song 1", "artist": "Band" }] },
              "onAudioResolveStream": { "url": "https://cdn.example/song.mp3", "bitrate_kbps": 320 },
              "onSmartHomeEntities": { "entities": [{ "entity_id": "switch.lamp", "name": "Lamp", "state": "off" }] },
              "onSmartHomeCall": { "success": true, "message": "toggled" },
              "onConnectorCards": { "cards": [{ "id": "c1", "title": "Builds", "value": "3 green" }] },
              "onAction": { "success": true, "message": "ok" }
            }
        """.trimIndent()

        val plugin = SandboxedLauncherPlugin(manifest, hooksJson)
        assertNotNull(plugin.virtualAppFacet())
        assertEquals("JS Page", plugin.virtualAppFacet()?.renderPage("/home")?.title)
        assertEquals(1, plugin.mediaCatalogFacet()?.browse("lib")?.size)
        assertEquals("https://cdn.example/video.m3u8", plugin.mediaCatalogFacet()?.resolveStream("v1")?.url)
        assertEquals(1, plugin.audioSourceFacet()?.searchTracks("song")?.size)
        assertEquals(320, plugin.audioSourceFacet()?.resolveAudioStream("a1")?.bitrateKbps)
        assertEquals("switch.lamp", plugin.smartHomeFacet()?.listEntities()?.single()?.entityId)
        assertTrue(plugin.smartHomeFacet()?.callService("switch", "toggle", "switch.lamp")?.success == true)
        assertEquals("3 green", plugin.connectorFacet()?.summaryCards()?.single()?.value)
        assertTrue(plugin.automationFacet()?.executeAutomationAction("ping")?.success == true)
    }
}
