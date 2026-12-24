// SPDX-License-Identifier: MIT
package de.faserf.plugin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PluginDependenciesTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun parsesRequiresPluginsAndAlias() {
        val yaml = """
            slug: antigravity
            name: Antigravity Agents
            version: 1.0.0
            requires_plugins:
              - homeassistant
            dependencies:
              - homeassistant
              - media-hub
        """.trimIndent()
        val manifest = PluginYamlParser.parseManifest(yaml)
        assertEquals(listOf("homeassistant", "media-hub"), manifest.requiresPlugins)
        assertEquals(
            "homeassistant",
            manifest.toJson().getJSONArray("requires_plugins").getString(0),
        )
    }

    @Test
    fun evaluatesMissingDisabledAndExtraChecks() {
        val store = PluginConfigStore(tempFolder.newFolder("cfg"))
        val registry = PluginRegistry()
        val agyManifest = PluginManifest(
            slug = "antigravity",
            name = "Antigravity Agents",
            version = "1.0.0",
            builtin = true,
            removable = false,
            requiresPlugins = listOf("homeassistant"),
        )
        registry.register(FakePlugin(agyManifest))
        val missing = registry.evaluateDependencies("antigravity", store)
        assertEquals(1, missing.size)
        assertTrue(missing.first().contains("homeassistant"))

        val haManifest = PluginManifest(
            slug = "homeassistant",
            name = "Home Assistant",
            version = "1.0.0",
            builtin = true,
            removable = false,
            options = mapOf("enabled" to false),
        )
        registry.register(FakePlugin(haManifest))
        store.setEnabled(haManifest, false)
        val disabled = registry.evaluateDependencies("antigravity", store)
        assertEquals(1, disabled.size)
        assertTrue(disabled.first().contains("enabled"))

        store.setEnabled(haManifest, true)
        val unconfigured = registry.evaluateDependencies("antigravity", store) { dep ->
            if (dep == "homeassistant") "Configure Home Assistant URL & token" else null
        }
        assertEquals(listOf("Configure Home Assistant URL & token"), unconfigured)

        val ok = registry.evaluateDependencies("antigravity", store) { null }
        assertTrue(ok.isEmpty())
    }

    private class FakePlugin(override val manifest: PluginManifest) : LauncherPlugin {
        override suspend fun checkHealth(): PluginHealthReport =
            PluginHealthReport(manifest.slug, PluginHealthStatus.HEALTHY)
    }
}
