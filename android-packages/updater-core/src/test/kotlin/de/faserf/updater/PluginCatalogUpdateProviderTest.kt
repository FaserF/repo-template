// SPDX-License-Identifier: MIT
package de.faserf.updater

import de.faserf.plugin.LauncherPlugin
import de.faserf.plugin.PluginConfigStore
import de.faserf.plugin.PluginHealthReport
import de.faserf.plugin.PluginHealthStatus
import de.faserf.plugin.PluginManifest
import de.faserf.plugin.PluginRegistry
import de.faserf.plugin.PluginUpdateActionResult
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class PluginCatalogUpdateProviderTest {
    @Test
    fun emitsManagedItemsWithVersionComparisonAndDelegatesInstall() = runTest {
        var installedId: String? = null
        val provider = PluginCatalogUpdateProvider(
            checkCatalog = {
                listOf(
                    InstalledPluginSnapshot(
                        slug = "weather-plus",
                        name = "Weather Plus",
                        installedVersion = "1.0.0",
                        latestVersion = "1.2.0",
                        changelogMarkdown = "## 1.2.0\n- Radar overlay",
                    ),
                    InstalledPluginSnapshot(
                        slug = "clock-core",
                        name = "Clock Core",
                        installedVersion = "2.0.0",
                        latestVersion = "2.0.0",
                        isBuiltin = true,
                    ),
                )
            },
            onInstall = { item, _, _ ->
                installedId = item.id
                PluginUpdateActionResult(ok = true, message = "Updated ${item.packageName}")
            },
            clockMs = { 1234L },
        )

        val items = provider.checkUpdates(UpdateCheckContext(deviceId = "tv-1", deviceName = "Living Room TV"))
        assertEquals(2, items.size)

        val weather = items.first { it.id == "plugin:weather-plus" }
        assertEquals(UpdateTargetKind.LAUNCHER_PLUGINS, weather.kind)
        assertEquals(UpdateCategoryIds.PLUGINS, weather.categoryId)
        assertEquals(PluginCatalogUpdateProvider.PROVIDER_ID, weather.providerId)
        assertTrue(weather.hasUpdate)
        assertEquals(InstallPhase.AVAILABLE, weather.phase)
        assertEquals("weather-plus", weather.metadata[PluginCatalogUpdateProvider.METADATA_PLUGIN_SLUG])
        assertEquals("false", weather.metadata[PluginCatalogUpdateProvider.METADATA_IS_BUILTIN])

        val clock = items.first { it.id == "plugin:clock-core" }
        assertFalse(clock.hasUpdate)
        assertEquals("Built-in", clock.sourceLabel)
        assertEquals("true", clock.metadata[PluginCatalogUpdateProvider.METADATA_IS_BUILTIN])

        val installResult = provider.installUpdate(weather)
        assertTrue(installResult.ok)
        assertEquals("plugin:weather-plus", installedId)
        assertEquals("## 1.2.0\n- Radar overlay", provider.fetchReleaseNotes(weather))
    }

    @Test
    fun fromRegistryChecksInstalledPluginsOnly() = runTest {
        val dir = Files.createTempDirectory("plugin_upd_test").toFile()
        try {
            val registry = PluginRegistry()
            val store = PluginConfigStore(dir)
            val m1 = PluginManifest(slug = "alpha", name = "Alpha", version = "1.0.0", builtin = false, removable = true)
            val m2 = PluginManifest(slug = "beta", name = "Beta", version = "1.0.0", builtin = false, removable = true)
            registry.register(stubPlugin(m1))
            registry.register(stubPlugin(m2))
            store.save(m1, enabled = true, options = emptyMap(), installed = true)
            store.save(m2, enabled = false, options = emptyMap(), installed = false)

            val provider = PluginCatalogUpdateProvider.fromRegistry(
                registry = registry,
                configStore = store,
                latestLookup = { slug, _ ->
                    if (slug == "alpha") InstalledPluginSnapshot(slug, "Alpha", "1.0.0", latestVersion = "1.1.0") else null
                },
            )
            val items = provider.checkUpdates(UpdateCheckContext())
            assertEquals(1, items.size)
            assertEquals("plugin:alpha", items.single().id)
            assertTrue(items.single().hasUpdate)
        } finally {
            dir.deleteRecursively()
        }
    }

    private fun stubPlugin(manifest: PluginManifest): LauncherPlugin = object : LauncherPlugin {
        override val manifest: PluginManifest = manifest
        override suspend fun checkHealth(): PluginHealthReport =
            PluginHealthReport(manifest.slug, PluginHealthStatus.HEALTHY)
    }
}
