// SPDX-License-Identifier: MIT
package de.faserf.pwaengine

import de.faserf.plugin.PluginHealthStatus
import de.faserf.plugin.PluginKind
import de.faserf.plugin.PluginPlatform
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GenericPwaLauncherPluginTest {

    @Test
    fun `plugin manifest adheres to v2 removable system feature standard`() {
        val plugin = GenericPwaLauncherPlugin { emptyList() }
        val manifest = plugin.manifest
        assertEquals("pwa-apps", manifest.slug)
        assertEquals("2.0", manifest.schemaVersion)
        assertEquals(PluginKind.SYSTEM_FEATURE, manifest.kind)
        assertTrue(manifest.builtin)
        assertTrue(manifest.removable)
        assertFalse(manifest.coreProtected)
        assertFalse(manifest.isProtected)
        assertTrue(manifest.defaultEnabled)
        assertEquals(PluginPlatform.entries, manifest.platforms)
    }

    @Test
    fun `virtual app facet renders installed pwas and starter templates`() = runTest {
        val sample = InstalledPwa(
            id = "ha-01",
            name = "Home Panel",
            shortName = "Home",
            startUrl = "https://panel.example.org/",
            scopeUrl = "https://panel.example.org/",
            lastUpdatedMs = 1_000L,
        )
        val plugin = GenericPwaLauncherPlugin { listOf(sample) }

        assertEquals(PluginHealthStatus.HEALTHY, plugin.checkHealth().status)
        assertEquals(1, plugin.homeShelves().single().items.size)
        assertEquals(1, plugin.search("panel").size)

        val page = plugin.virtualAppFacet().renderPage("/home")
        assertEquals("Web Apps", page?.title)
        assertEquals("1 installed", page?.subtitle)
        assertEquals(4, GenericPwaLauncherPlugin.STARTER_TEMPLATES.size)

        val ids = GenericPwaLauncherPlugin.STARTER_TEMPLATES.map { it.id }.toSet()
        assertEquals(setOf("home-assistant", "nextcloud", "jellyfin-web", "vaultwarden"), ids)
    }

    @Test
    fun `template instantiation and fleet sync json codec round-trip with LWW merge`() {
        val tpl = GenericPwaLauncherPlugin.STARTER_TEMPLATES.first { it.id == "nextcloud" }
        val local = GenericPwaLauncherPlugin.instantiateTemplate(
            template = tpl,
            url = "https://cloud.example.org/",
            id = "nc-1",
            nowMs = 1_000L,
        )
        val remoteNewer = local.copy(name = "My Cloud", lastUpdatedMs = 2_000L)
        val remoteOnly = InstalledPwa(
            id = "vw-1",
            name = "Vault",
            shortName = "Vault",
            startUrl = "https://vault.example.org/",
            scopeUrl = "https://vault.example.org/",
            lastUpdatedMs = 1_500L,
        )

        val exported = GenericPwaLauncherPlugin.exportPwasJson(listOf(local, remoteOnly))
        val imported = GenericPwaLauncherPlugin.importPwasJson(exported)
        assertEquals(2, imported.size)

        val merged = GenericPwaLauncherPlugin.mergePwas(listOf(local), listOf(remoteNewer, remoteOnly))
        assertEquals(2, merged.size)
        assertEquals("My Cloud", merged.first { it.id == "nc-1" }.name)
        assertEquals("Vault", merged.first { it.id == "vw-1" }.name)
    }
}
