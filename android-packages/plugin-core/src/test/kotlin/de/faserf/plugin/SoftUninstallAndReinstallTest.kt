// SPDX-License-Identifier: MIT
package de.faserf.plugin

import de.faserf.plugin.sync.PluginFleetSyncEngine
import de.faserf.plugin.sync.PluginSyncKind
import de.faserf.plugin.sync.PluginSyncLedger
import de.faserf.plugin.sync.PluginSyncRecord
import de.faserf.plugin.sync.SyncActionType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class SoftUninstallAndReinstallTest {

    private val coreLockedManifest = PluginManifest(
        slug = "core-settings",
        name = "Settings",
        version = "2.0.0",
        schemaVersion = "2.0",
        builtin = true,
        removable = false,
        coreProtected = true,
    )

    private val removableBuiltinManifest = PluginManifest(
        slug = "jellyfin",
        name = "Jellyfin",
        version = "2.0.0",
        schemaVersion = "2.0",
        builtin = true,
        removable = true,
        coreProtected = false,
        defaultEnabled = true,
        platforms = listOf(PluginPlatform.ANDROID_TV, PluginPlatform.ANDROID_PHONE, PluginPlatform.WINDOWS),
        options = mapOf("server_url" to "https://media.example.org"),
        secrets = listOf("api_key"),
    )

    @Test
    fun `removable official builtin can be soft-uninstalled and reinstalled preserving secrets and options`() {
        val tmpDir = Files.createTempDirectory("soft-uninstall-test").toFile()
        try {
            val vault = InMemoryPluginSecretVault()
            val store = PluginConfigStore(tmpDir, vault)
            val registry = PluginRegistry()
            registry.register(StubPlugin(coreLockedManifest))
            registry.register(StubPlugin(removableBuiltinManifest))

            store.save(
                manifest = removableBuiltinManifest,
                enabled = true,
                options = mapOf("server_url" to "https://custom.example.org", "api_key" to "tok-123"),
            )

            // Core-protected plugin cannot be uninstalled or soft-uninstalled.
            assertTrue(coreLockedManifest.isProtected)
            assertTrue(registry.uninstall("core-settings").isFailure)
            assertTrue(registry.softUninstall("core-settings", store).isFailure)

            // Official removable built-in is NOT protected and supports soft-uninstall + reinstall.
            assertFalse(removableBuiltinManifest.isProtected)
            val uninstalled = registry.softUninstall("jellyfin", store).getOrThrow()
            assertFalse(uninstalled.installed)
            assertFalse(uninstalled.enabled)
            assertFalse(store.isEffectivelyActive(removableBuiltinManifest, PluginPlatform.ANDROID_TV))
            assertTrue(registry.activePlugins(store).none { it.manifest.slug == "jellyfin" })

            // Secrets & options remain preserved across soft-uninstall.
            assertEquals("tok-123", vault.getSecret("jellyfin", "api_key"))
            assertEquals("https://custom.example.org", store.getResolvedOptions(removableBuiltinManifest)["server_url"])

            val reinstalled = registry.reinstall("jellyfin", store).getOrThrow()
            assertTrue(reinstalled.installed)
            assertTrue(reinstalled.enabled)
            assertTrue(store.isEffectivelyActive(removableBuiltinManifest, PluginPlatform.ANDROID_TV))
            assertEquals("tok-123", vault.getSecret("jellyfin", "api_key"))
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun `platform overrides and legacy config json without installed field behave correctly`() {
        val tmpDir = Files.createTempDirectory("platform-override-test").toFile()
        try {
            val store = PluginConfigStore(tmpDir)
            // Legacy JSON file without `installed` or `platform_overrides`.
            store.configFile("jellyfin").writeText(
                """{"slug":"jellyfin","enabled":true,"options":{"server_url":"https://legacy.example.org"}}""",
                Charsets.UTF_8,
            )
            val loaded = store.load(removableBuiltinManifest)
            assertTrue(loaded.installed)
            assertTrue(loaded.platformOverrides.isEmpty())

            store.setPlatformEnabled(removableBuiltinManifest, PluginPlatform.WINDOWS, false)
            assertTrue(store.isEffectivelyActive(removableBuiltinManifest, PluginPlatform.ANDROID_TV))
            assertFalse(store.isEffectivelyActive(removableBuiltinManifest, PluginPlatform.WINDOWS))
            assertFalse(store.isEffectivelyActive(removableBuiltinManifest, PluginPlatform.WEB))
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun `fleet sync handles builtin soft-uninstall tombstone reinstall and platform overrides`() {
        val engine = PluginFleetSyncEngine()
        val local = PluginSyncRecord(
            slug = "jellyfin",
            kind = PluginSyncKind.BUILTIN,
            version = "2.0.0",
            installed = true,
            enabled = true,
            platformOverrides = mapOf("android_tv" to true),
            updatedAtEpochMs = 1_000L,
        )
        val roundTripped = PluginSyncRecord.fromJson(local.toJson())
        assertEquals(mapOf("android_tv" to true), roundTripped.platformOverrides)

        val remoteSoftUninstall = local.copy(
            installed = false,
            enabled = false,
            deletedAtEpochMs = 2_000L,
            updatedAtEpochMs = 2_000L,
        )
        val uninstallDecision = engine.reconcile(
            PluginSyncLedger(records = mapOf("jellyfin" to local)),
            PluginSyncLedger(records = mapOf("jellyfin" to remoteSoftUninstall)),
        ).single()
        assertEquals(SyncActionType.UNINSTALL_FROM_REMOTE, uninstallDecision.action)

        val remoteReinstall = local.copy(
            installed = true,
            enabled = true,
            platformOverrides = mapOf("windows" to false),
            updatedAtEpochMs = 3_000L,
        )
        val reinstallDecision = engine.reconcile(
            PluginSyncLedger(records = mapOf("jellyfin" to remoteSoftUninstall)),
            PluginSyncLedger(records = mapOf("jellyfin" to remoteReinstall)),
        ).single()
        assertEquals(SyncActionType.INSTALL_FROM_REMOTE, reinstallDecision.action)
        assertEquals(mapOf("windows" to false), reinstallDecision.targetRecord?.platformOverrides)

        val stateUpdateDecision = engine.reconcile(
            PluginSyncLedger(records = mapOf("jellyfin" to local)),
            PluginSyncLedger(
                records = mapOf(
                    "jellyfin" to local.copy(
                        enabled = false,
                        platformOverrides = mapOf("android_tv" to false),
                        updatedAtEpochMs = 4_000L,
                    ),
                ),
            ),
        ).single()
        assertEquals(SyncActionType.UPDATE_STATE_FROM_REMOTE, stateUpdateDecision.action)
        assertFalse(stateUpdateDecision.targetRecord!!.enabled)
        assertEquals(mapOf("android_tv" to false), stateUpdateDecision.targetRecord.platformOverrides)
    }

    private class StubPlugin(override val manifest: PluginManifest) : LauncherPlugin {
        override suspend fun checkHealth() = PluginHealthReport(manifest.slug, PluginHealthStatus.HEALTHY)
    }
}
