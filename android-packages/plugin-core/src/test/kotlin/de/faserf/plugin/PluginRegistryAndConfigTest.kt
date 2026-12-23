// SPDX-License-Identifier: MIT
package de.faserf.plugin

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class PluginRegistryAndConfigTest {
    private val builtinManifest = PluginManifest(
        slug = "media-hub",
        name = "Media Hub",
        version = "1.0.0",
        builtin = true,
        removable = false,
        engine = "native:media-hub",
        capabilities = listOf(PluginCapability.HOME_SHELVES, PluginCapability.SEARCH_PROVIDER),
        options = mapOf("enabled" to true, "audio_quality_kbps" to 320),
        secrets = listOf("api_token"),
    )

    private val thirdPartyManifest = PluginManifest(
        slug = "custom-feed",
        name = "Custom Feed",
        version = "0.2.0",
        builtin = false,
        removable = true,
        capabilities = listOf(PluginCapability.HOME_SHELVES),
    )

    @Test
    fun `registry protects builtin plugins and allows removing third-party plugins`() = runTest {
        val registry = PluginRegistry()
        registry.register(
            object : LauncherPlugin {
                override val manifest = builtinManifest
                override suspend fun checkHealth() = PluginHealthReport(manifest.slug, PluginHealthStatus.HEALTHY, "ok")
                override suspend fun homeShelves() = listOf(
                    PluginShelf("s1", "Recent", listOf(PluginShelfItem("i1", "Track"))),
                )
                override suspend fun search(query: String) = listOf(
                    PluginSearchHit("h1", manifest.slug, "Hit for $query", score = 10.0),
                )
            },
        )
        registry.register(
            object : LauncherPlugin {
                override val manifest = thirdPartyManifest
                override suspend fun checkHealth() = throw IllegalStateException("boom")
            },
        )

        assertTrue(registry.uninstall("media-hub").isFailure)
        assertTrue(registry.contains("media-hub"))
        assertEquals(1, registry.listBuiltin().size)
        assertEquals(1, registry.listRemovable().size)

        val health = registry.healthCheckAll()
        assertEquals(PluginHealthStatus.HEALTHY, health["media-hub"]?.status)
        assertEquals(PluginHealthStatus.UNAVAILABLE, health["custom-feed"]?.status)
        assertEquals(1, registry.collectHomeShelves().size)
        assertEquals(1, registry.searchAll("alpha").size)

        assertTrue(registry.uninstall("custom-feed").isSuccess)
        assertFalse(registry.contains("custom-feed"))
    }

    @Test
    fun `config store separates secrets, exports without secrets by default, and migrates once`() {
        val tmpDir = Files.createTempDirectory("plugin-cfg-test").toFile()
        try {
            val vault = InMemoryPluginSecretVault()
            val store = PluginConfigStore(tmpDir, vault)

            assertTrue(
                store.migrateLegacyCredentials(
                    builtinManifest,
                    legacyOptions = mapOf("audio_quality_kbps" to 192),
                    legacySecrets = mapOf("api_token" to "secret-xyz"),
                ),
            )
            // Second run must be an idempotent no-op.
            assertFalse(
                store.migrateLegacyCredentials(
                    builtinManifest,
                    legacyOptions = mapOf("audio_quality_kbps" to 128),
                    legacySecrets = mapOf("api_token" to "other-secret"),
                ),
            )

            assertEquals("secret-xyz", vault.getSecret("media-hub", "api_token"))
            assertEquals(192, store.getResolvedOptions(builtinManifest)["audio_quality_kbps"])
            assertFalse(store.configFile("media-hub").readText().contains("secret-xyz"))

            val redactedExport = store.exportConfigJson("media-hub", builtinManifest, includeSecrets = false)
            assertFalse(redactedExport.contains("secret-xyz"))

            val fullExport = store.exportConfigJson("media-hub", builtinManifest, includeSecrets = true)
            assertTrue(fullExport.contains("secret-xyz"))

            store.savePersonalization(
                builtinManifest,
                PluginPersonalizationOverride(slug = "media-hub", titleOverride = "My Music", accentColorHex = "#00C2FF"),
            )
            val reset = store.resetToDefaults(builtinManifest, clearSecrets = false)
            assertEquals(320, reset.options["audio_quality_kbps"])
            assertNull(reset.personalization)
            assertEquals("secret-xyz", vault.getSecret("media-hub", "api_token"))

            val freshVault = InMemoryPluginSecretVault()
            val freshStore = PluginConfigStore(tmpDir, freshVault)
            freshStore.importConfigJson(builtinManifest, fullExport)
            assertEquals("secret-xyz", freshVault.getSecret("media-hub", "api_token"))
        } finally {
            tmpDir.deleteRecursively()
        }
    }
}
