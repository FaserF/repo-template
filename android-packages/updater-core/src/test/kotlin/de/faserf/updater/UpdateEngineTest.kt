// SPDX-License-Identifier: MIT
package de.faserf.updater

import de.faserf.plugin.PluginUpdateActionResult
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateEngineTest {
    @Test
    fun checksProvidersConcurrentlyIsolatesFailuresAndExcludesHaFromExport() = runTest {
        val engine = UpdateEngine(this)
        val okProvider = object : NativeUpdateProvider {
            override val providerId = "update-source-apps"
            override val displayName = "Apps"
            override val categories = listOf(UpdateCategoryMeta(UpdateCategoryIds.APPS, "Apps"))
            override suspend fun checkUpdates(context: UpdateCheckContext) = listOf(
                ManagedUpdateItem("app1", context.deviceId, context.deviceName, title = "App 1", providerId = providerId, hasUpdate = true),
            )
            override suspend fun installUpdate(item: ManagedUpdateItem, backup: Boolean?, version: String?) =
                PluginUpdateActionResult(ok = true, message = "installed ${item.id}")
        }
        val haProvider = object : NativeUpdateProvider {
            override val providerId = HomeAssistantUpdateProvider.PROVIDER_ID
            override val displayName = "Home Assistant"
            override val origin = "homeassistant"
            override val categories = listOf(UpdateCategoryMeta(UpdateCategoryIds.HOME_ASSISTANT, "Home Assistant"))
            override suspend fun checkUpdates(context: UpdateCheckContext) = listOf(
                ManagedUpdateItem(
                    "update.ha_core",
                    HomeAssistantUpdateProvider.HA_DEVICE_ID,
                    "Home Assistant",
                    title = "HA Core",
                    providerId = providerId,
                    categoryId = UpdateCategoryIds.HOME_ASSISTANT,
                    origin = "homeassistant",
                    hasUpdate = true,
                ),
            )
            override suspend fun installUpdate(item: ManagedUpdateItem, backup: Boolean?, version: String?) =
                PluginUpdateActionResult(ok = true, message = "ha backup=$backup")
        }
        val brokenProvider = object : NativeUpdateProvider {
            override val providerId = "broken"
            override val displayName = "Broken"
            override val categories = listOf(UpdateCategoryMeta("broken_cat", "Broken"))
            override suspend fun checkUpdates(context: UpdateCheckContext): List<ManagedUpdateItem> =
                error("boom")
            override suspend fun installUpdate(item: ManagedUpdateItem, backup: Boolean?, version: String?) =
                PluginUpdateActionResult(ok = false, error = "boom")
        }

        engine.registerProvider(okProvider)
        engine.registerProvider(haProvider)
        engine.registerProvider(brokenProvider)

        val all = engine.checkAll(UpdateCheckContext(deviceId = "d1", deviceName = "TV"))
        assertEquals(2, all.size)
        assertTrue(engine.providerErrors.value.containsKey("broken"))

        // Strict loop guard: HA-origin items must never be exported
        val exported = engine.exportableItemsSnapshot()
        assertEquals(1, exported.size)
        assertEquals("app1", exported.first().id)

        val installHa = engine.install(all.first { it.id == "update.ha_core" }, backup = true)
        assertTrue(installHa.ok)
        assertEquals("ha backup=true", installHa.message)

        engine.setProviderEnabled("update-source-apps", false)
        assertFalse(engine.allItems.value.any { it.id == "app1" })
    }
}
