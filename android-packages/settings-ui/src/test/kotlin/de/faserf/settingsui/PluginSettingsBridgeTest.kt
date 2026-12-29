// SPDX-License-Identifier: MIT
package de.faserf.settingsui

import de.faserf.plugin.LauncherPlugin
import de.faserf.plugin.LauncherPluginHost
import de.faserf.plugin.PluginConfigStore
import de.faserf.plugin.PluginHealthReport
import de.faserf.plugin.PluginHealthStatus
import de.faserf.plugin.PluginManifest
import de.faserf.plugin.PluginOptionSpec
import de.faserf.plugin.PluginOptionType
import de.faserf.plugin.PluginRegistry
import de.faserf.plugin.PluginSettingsContribution
import de.faserf.plugin.PluginSettingsMountMode
import de.faserf.plugin.PluginSettingsPlacement
import de.faserf.plugin.PluginSettingsProvider
import de.faserf.plugin.PluginUiAction
import de.faserf.plugin.PluginUiNode
import de.faserf.plugin.PluginUiStat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class PluginSettingsBridgeTest {
    @Test
    fun autoMapperConvertsAllOptionTypesAndNamespacesIds() {
        val dir = Files.createTempDirectory("ps_bridge_mapper").toFile()
        try {
            val store = PluginConfigStore(dir)
            val manifest = PluginManifest(
                slug = "demo-plug",
                name = "Demo Plug",
                version = "1.0.0",
                schema = linkedMapOf(
                    "enabled_flag" to PluginOptionSpec("enabled_flag", PluginOptionType.BOOL, defaultValue = true),
                    "mode" to PluginOptionSpec("mode", PluginOptionType.LIST, choices = listOf("a", "b"), defaultValue = "a"),
                    "tags" to PluginOptionSpec("tags", PluginOptionType.LIST, defaultValue = listOf("one", "two")),
                    "refresh_sec" to PluginOptionSpec("refresh_sec", PluginOptionType.INT, min = 5.0, max = 60.0, defaultValue = 15),
                    "endpoint" to PluginOptionSpec("endpoint", PluginOptionType.URL, defaultValue = "https://example.invalid"),
                    "api_token" to PluginOptionSpec("api_token", PluginOptionType.PASSWORD),
                ),
            )
            val entries = PluginSettingsAutoMapper.mapSchema(manifest, store)
            assertEquals(6, entries.size)
            assertTrue(entries.all { it.id.startsWith("plugin:demo-plug:") })

            val toggle = entries[0] as SettingsEntry.Toggle
            assertTrue(toggle.checked)
            toggle.onCheckedChange(false)
            assertEquals(false, store.getResolvedOptions(manifest)["enabled_flag"])

            val choice = entries[1] as SettingsEntry.SingleChoice
            assertEquals("a", choice.selectedId)
            choice.onSelect("b")
            assertEquals("b", store.getResolvedOptions(manifest)["mode"])

            val list = entries[2] as SettingsEntry.ListInput
            assertEquals(listOf("one", "two"), list.values)
            list.onValuesChange(listOf("one", "three"))
            assertEquals(listOf("one", "three"), store.getResolvedOptions(manifest)["tags"])

            val slider = entries[3] as SettingsEntry.SliderStep
            assertEquals(15f, slider.value)
            slider.onValueChange(30f)
            assertEquals(30, store.getResolvedOptions(manifest)["refresh_sec"])

            val text = entries[4] as SettingsEntry.TextInput
            assertEquals("https://example.invalid", text.value)
            text.onValueChange("https://updated.invalid")
            assertEquals("https://updated.invalid", store.getResolvedOptions(manifest)["endpoint"])

            val secret = entries[5] as SettingsEntry.SecretInput
            assertFalse(secret.isConfigured)
            secret.onSecretChange("s3cr3t-value")
            assertEquals("s3cr3t-value", store.getSecret("demo-plug", "api_token"))
            secret.onClear?.invoke()
            assertNull(store.getSecret("demo-plug", "api_token"))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun aggregatorEnforcesTrustPolicyAndSupportsAllThreeTiers() {
        val dir = Files.createTempDirectory("ps_bridge_agg").toFile()
        try {
            val store = PluginConfigStore(dir)
            val registry = PluginRegistry()
            val invokedActions = mutableListOf<String>()

            // Community plugin trying to hijack os_settings + SECTION mount + order 1
            val communityManifest = PluginManifest(
                slug = "comm-weather",
                name = "Community Weather",
                version = "1.0.0",
                builtin = false,
                removable = true,
                settingsPlacement = PluginSettingsPlacement(
                    targetGroup = "os_settings",
                    mountMode = PluginSettingsMountMode.SECTION,
                    order = 1,
                ),
                settingsUi = listOf(
                    PluginUiNode.StatRow(listOf(PluginUiStat("Temp", "21°C"))),
                    PluginUiNode.ActionRow(listOf(PluginUiAction("refresh", "Refresh", primary = true))),
                ),
            )
            // Built-in plugin contributing a Tier 3 custom slot SECTION
            val builtinManifest = PluginManifest(
                slug = "core-hub",
                name = "Core Hub",
                version = "2.0.0",
                builtin = true,
                removable = false,
                coreProtected = true,
            )
            val builtinFacet = object : PluginSettingsProvider {
                override fun placement() = PluginSettingsPlacement(
                    targetGroup = "plugins_updates",
                    mountMode = PluginSettingsMountMode.SECTION,
                    order = 10,
                    title = "Core Hub Settings",
                )
                override fun buildSettingsContributions(host: LauncherPluginHost) = listOf(
                    PluginSettingsContribution(
                        id = "custom_panel",
                        pluginSlug = "core-hub",
                        placement = placement(),
                        title = "Core Hub Panel",
                        customSlotId = "core_hub_slot",
                    ),
                )
            }

            registry.register(stubPlugin(communityManifest))
            registry.register(stubPlugin(builtinManifest, builtinFacet))

            val baseSchema = SettingsSchema(
                sections = listOf(
                    SettingsSection(id = "os_settings", title = "System", groups = emptyList()),
                    SettingsSection(id = "connections", title = "Connections", groups = emptyList()),
                ),
            )
            val merged = PluginSettingsAggregator.mergeIntoSchema(
                baseSchema = baseSchema,
                registry = registry,
                configStore = store,
                host = fakeHost(),
                onAction = { slug, actionId, _ -> invokedActions += "$slug:$actionId" },
            )

            // Community plugin was forced off os_settings -> connections, downgraded SECTION -> SUBPAGE, badged "Plugin"
            val osSection = merged.sections.first { it.id == "os_settings" }
            assertTrue(osSection.groups.isEmpty())

            val connSection = merged.sections.first { it.id == "connections" }
            val commGroup = connSection.groups.first { it.isCommunityPlugin }
            val subPage = commGroup.entries.single() as SettingsEntry.SubPage
            assertEquals("Plugin", subPage.badge?.label)
            val subEntries = subPage.groups.single().entries
            assertEquals(2, subEntries.size)
            val refreshAction = subEntries.last() as SettingsEntry.Action
            refreshAction.onClick()
            assertEquals(listOf("comm-weather:refresh"), invokedActions)

            // Built-in plugin kept its top-level SECTION and custom slot
            val coreSection = merged.sections.firstOrNull { it.pluginSlug == "core-hub" }
            assertNotNull(coreSection)
            assertFalse(coreSection!!.isCommunityPlugin)
            val slot = coreSection.groups.single().entries.single() as SettingsEntry.CustomSlot
            assertEquals("core_hub_slot", slot.slotKey)

            // Search discovers dynamically mounted plugin entries
            val hits = SettingsSearchEngine.search(merged, "core_hub_slot", SettingsFormFactor.PHONE)
            assertTrue(hits.any { it.entry is SettingsEntry.CustomSlot })
            val commHits = SettingsSearchEngine.search(merged, "Refresh", SettingsFormFactor.PHONE)
            assertTrue(commHits.any { it.entry.id == "plugin:comm-weather:action_refresh" })
        } finally {
            dir.deleteRecursively()
        }
    }

    private fun stubPlugin(
        manifest: PluginManifest,
        facet: PluginSettingsProvider? = null,
    ): LauncherPlugin = object : LauncherPlugin {
        override val manifest: PluginManifest = manifest
        override suspend fun checkHealth(): PluginHealthReport =
            PluginHealthReport(manifest.slug, PluginHealthStatus.HEALTHY)
        override fun settingsFacet(): PluginSettingsProvider? = facet
    }

    private fun fakeHost(): LauncherPluginHost = object : LauncherPluginHost {
        override fun getOption(slug: String, key: String): Any? = null
        override fun getOptions(slug: String): Map<String, Any?> = emptyMap()
        override fun getSecret(slug: String, key: String): String? = null
        override suspend fun httpGet(slug: String, url: String, headers: Map<String, String>) =
            Result.success("")
        override fun log(slug: String, level: String, message: String) = Unit
    }
}
