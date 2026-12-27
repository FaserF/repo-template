// SPDX-License-Identifier: MIT
package de.faserf.plugin

import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateSourceFacetTest {
    private fun manifest(facets: List<String>, capabilities: List<PluginCapability> = emptyList()) = PluginManifest(
        slug = "test-updater",
        name = "Test Updater",
        version = "1.0.0",
        category = "custom_apps",
        facets = facets,
        capabilities = capabilities,
        kind = PluginKind.UPDATE_SOURCE,
    )

    @Test
    fun sandboxedPluginExposesUpdateSourceFacetWhenDeclared() = runTest {
        val script = """
            function onUpdateCheck(ctx) {
                return {
                    items: [{
                        id: "demo_pkg",
                        title: "Demo App",
                        installed_version: "1.0.0",
                        latest_version: "1.1.0",
                        has_update: true
                    }]
                };
            }
            function onUpdateInstall(ctx) {
                return { ok: true, message: "Installed " + ctx.item_id };
            }
            function onUpdateSkip(ctx) {
                return { ok: true, message: "Skipped " + ctx.item_id };
            }
            function onUpdateClearSkip(ctx) {
                return { ok: true, message: "Cleared " + ctx.item_id };
            }
            function onUpdateCancel(ctx) {
                return { ok: true, message: "Cancelled " + ctx.item_id };
            }
            function onUpdateReleaseNotes(ctx) {
                return { markdown: "## 1.1.0\n- Fixed bug" };
            }
        """.trimIndent()

        val plugin = SandboxedLauncherPlugin(manifest(listOf(PluginFacetNames.UPDATE_SOURCE)), script)
        val facet = plugin.updateSourceFacet()
        assertNotNull(facet)
        assertEquals("test-updater", facet!!.providerId)
        assertEquals("custom_apps", facet.defaultCategoryId)

        val items = facet.checkUpdates("{}")
        assertEquals(1, items.size)
        assertEquals("demo_pkg", JSONObject(items.first()).getString("id"))

        val installRes = facet.installUpdate("demo_pkg", "{\"backup\":true}")
        assertTrue(installRes.ok)
        assertEquals("Installed demo_pkg", installRes.message)

        assertTrue(facet.skipUpdate("demo_pkg").ok)
        assertTrue(facet.clearSkip("demo_pkg").ok)
        assertTrue(facet.cancelUpdate("demo_pkg").ok)
        assertEquals("## 1.1.0\n- Fixed bug", facet.fetchReleaseNotes("demo_pkg"))
    }

    @Test
    fun sandboxedPluginOmitsUpdateSourceFacetWhenUndeclared() {
        val plugin = SandboxedLauncherPlugin(
            manifest(emptyList()).copy(kind = PluginKind.MEDIA_PROVIDER),
            "function onSearch() { return { items: [] }; }",
        )
        assertNull(plugin.updateSourceFacet())
    }
}
