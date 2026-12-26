// SPDX-License-Identifier: MIT
package de.faserf.minios

import de.faserf.plugin.AudioSourceProvider
import de.faserf.plugin.ConnectorInterfaceProvider
import de.faserf.plugin.LauncherPlugin
import de.faserf.plugin.MediaCatalogProvider
import de.faserf.plugin.PluginAudioTrack
import de.faserf.plugin.PluginAvailability
import de.faserf.plugin.PluginCapability
import de.faserf.plugin.PluginConfigStore
import de.faserf.plugin.PluginHealthReport
import de.faserf.plugin.PluginHealthStatus
import de.faserf.plugin.PluginKind
import de.faserf.plugin.PluginManifest
import de.faserf.plugin.PluginMediaItem
import de.faserf.plugin.PluginPlatform
import de.faserf.plugin.PluginPlatformMode
import de.faserf.plugin.PluginSearchHit
import de.faserf.plugin.VirtualAppContribution
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class MiniOsKernelTest {

    private fun testPlugins(): List<LauncherPlugin> = listOf(
        object : LauncherPlugin {
            override val manifest = PluginManifest(
                slug = "core-os",
                name = "Core OS",
                version = "2.0.0",
                schemaVersion = "2.0",
                builtin = true,
                removable = false,
                coreProtected = true,
                kind = PluginKind.SYSTEM_FEATURE,
                platforms = PluginPlatform.entries,
            )
            override suspend fun checkHealth() = PluginHealthReport(manifest.slug, PluginHealthStatus.HEALTHY)
        },
        object : LauncherPlugin {
            override val manifest = PluginManifest(
                slug = "media-hub",
                name = "Media Hub",
                version = "2.0.0",
                schemaVersion = "2.0",
                builtin = true,
                removable = true,
                coreProtected = false,
                kind = PluginKind.MEDIA_PROVIDER,
                virtualAppId = "media",
                platforms = listOf(PluginPlatform.ANDROID_TV, PluginPlatform.ANDROID_PHONE),
                capabilities = listOf(PluginCapability.SEARCH_PROVIDER, PluginCapability.CINEMA_SOURCE, PluginCapability.AUDIO_SOURCE),
            )
            override suspend fun checkHealth() = PluginHealthReport(manifest.slug, PluginHealthStatus.HEALTHY)
            override suspend fun search(query: String) =
                listOf(PluginSearchHit("h1", manifest.slug, "Show $query", score = 90.0))
            override fun mediaCatalogFacet() = object : MediaCatalogProvider {
                override suspend fun search(query: String) = listOf(PluginMediaItem("m1", "movies", "Film $query"))
            }
            override fun audioSourceFacet() = object : AudioSourceProvider {
                override suspend fun searchTracks(query: String) = listOf(PluginAudioTrack("a1", "Track $query"))
            }
            override fun virtualAppFacet() = object : VirtualAppContribution {
                override val appId = "media"
                override val virtualPackage = "de.faserf.virtual.media"
                override val title = "Media"
                override val iconKey = "media"
                override val category = "media"
                override val supportsTv = true
                override val supportsPhone = true
                override val supportsDesktop = false
                override val supportsWeb = false
                override val deepLink = "faserf-app://media"
            }
        },
        object : LauncherPlugin {
            override val manifest = PluginManifest(
                slug = "shorts-hub",
                name = "Shorts",
                version = "2.0.0",
                schemaVersion = "2.0",
                builtin = true,
                removable = true,
                kind = PluginKind.VIRTUAL_APP,
                platforms = listOf(PluginPlatform.ANDROID_PHONE),
                requiresPlugins = listOf("missing-dep"),
            )
            override suspend fun checkHealth() = PluginHealthReport(manifest.slug, PluginHealthStatus.HEALTHY)
        },
        object : LauncherPlugin {
            override val manifest = PluginManifest(
                slug = "broken-connector",
                name = "Broken Connector",
                version = "1.0.0",
                kind = PluginKind.INTERFACE,
                capabilities = listOf(PluginCapability.CONNECTOR_INTERFACE, PluginCapability.SEARCH_PROVIDER),
            )
            override suspend fun checkHealth() = PluginHealthReport(manifest.slug, PluginHealthStatus.UNAVAILABLE)
            override suspend fun search(query: String): List<PluginSearchHit> = throw IllegalStateException("timeout")
            override fun connectorFacet() = object : ConnectorInterfaceProvider {
                override suspend fun connectorSearch(query: String): List<PluginSearchHit> =
                    throw IllegalStateException("conn down")
            }
        },
    )

    @Test
    fun `kernel boots filters platform enforces protection and supports soft-uninstall reinstall`() {
        val tmpDir = Files.createTempDirectory("minios-kernel-test").toFile()
        try {
            val store = PluginConfigStore(tmpDir)
            val kernel = MiniOsKernel(platform = MiniOsPlatform.ANDROID_TV, configStore = store, clockMs = { 42_000L })

            val report = kernel.boot(testPlugins())
            assertEquals(MiniOsPlatform.ANDROID_TV, report.platform)
            assertEquals(4, report.registeredCount)
            assertEquals(3, report.activeCount) // shorts-hub filtered out on TV
            assertEquals(1, report.protectedCount)
            assertEquals(1, report.platformFilteredCount)
            assertEquals(42_000L, report.bootTimestampMs)
            assertTrue(kernel.state.value.booted)
            assertEquals(listOf("media"), kernel.state.value.virtualApps.map { it.appId })

            // Core-protected plugin cannot be disabled or soft-uninstalled.
            assertTrue(kernel.softUninstall("core-os").isFailure)
            assertTrue(kernel.setEnabled("core-os", false).isFailure)

            // Removable official built-in can be soft-uninstalled & reinstalled.
            assertTrue(kernel.softUninstall("media-hub").isSuccess)
            assertFalse("media-hub" in kernel.state.value.activePluginSlugs)
            assertTrue(kernel.virtualApps().isEmpty())

            assertTrue(kernel.reinstall("media-hub").isSuccess)
            assertTrue("media-hub" in kernel.state.value.activePluginSlugs)
            assertEquals(1, kernel.virtualApps().size)

            // Per-platform disable override hides media-hub on TV without affecting phone.
            assertTrue(kernel.setPlatformEnabled("media-hub", MiniOsPlatform.ANDROID_TV, false).isSuccess)
            assertFalse("media-hub" in kernel.state.value.activePluginSlugs)
            assertTrue(store.isEffectivelyActive(kernel.registry.get("media-hub")!!.manifest, MiniOsPlatform.ANDROID_PHONE))
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun `universal search fans out across facets and isolates failing plugins`() = runTest {
        val tmpDir = Files.createTempDirectory("minios-search-test").toFile()
        try {
            val kernel = MiniOsKernel(platform = MiniOsPlatform.ANDROID_PHONE, configStore = PluginConfigStore(tmpDir))
            val report = kernel.boot(testPlugins())
            assertTrue(report.unmetDependencies.containsKey("shorts-hub"))

            val result = kernel.universalSearch("matrix")
            assertEquals(1, result.hits.size)
            assertEquals("Show matrix", result.hits.single().title)
            assertEquals(1, result.mediaHits.size)
            assertEquals("Film matrix", result.mediaHits.single().title)
            assertEquals(1, result.audioHits.size)
            assertEquals("Track matrix", result.audioHits.single().title)
            assertTrue(result.errors.containsKey("broken-connector"))
            assertTrue(result.errors.containsKey("broken-connector:connector"))
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun `surfaces expose v2 rollout metadata and applyPresetDefaults respects overrides and protection`() {
        val tmpDir = Files.createTempDirectory("minios-preset-test").toFile()
        try {
            val core = object : LauncherPlugin {
                override val manifest = PluginManifest(
                    slug = "core-shell",
                    name = "Core Shell",
                    version = "2.0.0",
                    schemaVersion = "2.0",
                    builtin = true,
                    removable = false,
                    coreProtected = true,
                    kind = PluginKind.SYSTEM_FEATURE,
                    availability = PluginAvailability.DEFAULT_ON,
                    presetDefaults = mapOf("minimal_standalone" to false, "faserf_default" to true),
                    platforms = PluginPlatform.entries,
                )
                override suspend fun checkHealth() = PluginHealthReport(manifest.slug, PluginHealthStatus.HEALTHY)
            }
            val relay = object : LauncherPlugin {
                override val manifest = PluginManifest(
                    slug = "remote-bridge",
                    name = "Remote Bridge",
                    version = "2.0.0",
                    schemaVersion = "2.0",
                    builtin = true,
                    removable = true,
                    defaultEnabled = false,
                    availability = PluginAvailability.OPT_IN,
                    kind = PluginKind.INTERFACE,
                    platforms = listOf(PluginPlatform.ANDROID_TV, PluginPlatform.WEB),
                    platformCapabilities = mapOf(
                        PluginPlatform.ANDROID_TV to PluginPlatformMode.NATIVE,
                        PluginPlatform.WEB to PluginPlatformMode.REMOTE_RELAY,
                    ),
                    presetDefaults = mapOf("minimal_standalone" to false, "default" to false, "faserf_default" to true),
                    companionRequirements = listOf("homeassistant"),
                )
                override suspend fun checkHealth() = PluginHealthReport(manifest.slug, PluginHealthStatus.HEALTHY)
            }
            val store = PluginConfigStore(tmpDir)
            val kernel = MiniOsKernel(platform = MiniOsPlatform.WEB, configStore = store)
            kernel.boot(listOf(core, relay))

            val relaySurface = kernel.state.value.surfaces.first { it.slug == "remote-bridge" }
            assertEquals(PluginPlatformMode.REMOTE_RELAY, relaySurface.platformMode)
            assertEquals(PluginAvailability.OPT_IN, relaySurface.availability)
            assertEquals(listOf("homeassistant"), relaySurface.companionRequirements)

            // Persist an explicit override for remote-bridge = false before applying faserf_default without overwrite.
            assertTrue(kernel.setEnabled("remote-bridge", false).isSuccess)
            val firstCount = kernel.applyPresetDefaults("faserf_default", overwriteExisting = false)
            assertEquals(1, firstCount) // core-shell updated; remote-bridge skipped due to persisted override
            assertFalse("remote-bridge" in kernel.state.value.activePluginSlugs)

            // Overwrite applies faserf_default to both.
            val secondCount = kernel.applyPresetDefaults("faserf_default", overwriteExisting = true)
            assertEquals(2, secondCount)
            assertTrue("remote-bridge" in kernel.state.value.activePluginSlugs)

            // minimal_standalone cannot disable coreProtected core-shell.
            val thirdCount = kernel.applyPresetDefaults("minimal_standalone", overwriteExisting = true)
            assertEquals(1, thirdCount)
            assertTrue("core-shell" in kernel.state.value.activePluginSlugs)
            assertFalse("remote-bridge" in kernel.state.value.activePluginSlugs)
        } finally {
            tmpDir.deleteRecursively()
        }
    }
}
