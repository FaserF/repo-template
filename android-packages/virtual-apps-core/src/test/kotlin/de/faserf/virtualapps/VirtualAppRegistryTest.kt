// SPDX-License-Identifier: MIT
package de.faserf.virtualapps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VirtualAppRegistryTest {
    @Test
    fun `registry exposes core 11 and 12 hermes domain virtual apps`() {
        assertEquals(11, VirtualAppRegistry.coreApps.size)
        assertEquals(12, VirtualAppRegistry.hermesDomainApps.size)
        assertEquals(23, VirtualAppRegistry.allApps.size)

        val expectedCore = setOf(
            "settings", "tv_remote", "media", "music", "hermes",
            "agents", "integrations", "updates",
            "store", "messaging_hub", "google_home",
        )
        assertEquals(expectedCore, VirtualAppRegistry.coreApps.map { it.id }.toSet())
        assertTrue(VirtualAppRegistry.allApps.all { it.enabledByDefault && it.defaultAliasOnPhone })

        val expectedHermes = setOf(
            "chats", "monitor", "automations", "news", "coding_fleet",
            "team_agora", "knowledge_memory", "finance", "gameseerr",
            "shop_studio", "omnidesk", "pwa_host",
        )
        assertEquals(expectedHermes, VirtualAppRegistry.hermesDomainApps.map { it.id }.toSet())
    }

    @Test
    fun `all manifests are valid with unique ids packages aliases deep links and short drawer titles`() {
        val all = VirtualAppRegistry.allApps
        assertEquals(all.size, all.map { it.id }.toSet().size)
        assertEquals(all.size, all.map { it.virtualPackage }.toSet().size)
        assertEquals(all.size, all.map { it.aliasClassName }.toSet().size)
        assertEquals(all.size, all.map { it.deepLinkUri }.toSet().size)

        val expectedDeepLinks = mapOf(
            "messaging_hub" to "faserf-app://messaging-hub",
            "google_home" to "faserf-app://google-home",
        )
        all.forEach { app ->
            assertTrue("Manifest ${app.id} errors: ${app.validate()}", app.validate().isEmpty())
            assertEquals(expectedDeepLinks[app.id] ?: "faserf-app://${app.id}", app.deepLinkUri)
            assertTrue("Title too long for 4-col drawer: ${app.title}", app.title.length <= 12)
            assertTrue(app.supportsPhone)
            assertTrue(app.supportsTv)
        }
    }

    @Test
    fun `lookup resolves canonical ids legacy media aliases and deep links`() {
        assertEquals("monitor", VirtualAppRegistry.findById("control_center")?.id)
        assertEquals("gameseerr", VirtualAppRegistry.findById("game_seerr")?.id)
        assertEquals("media", VirtualAppRegistry.findById("media_hub")?.id)
        assertEquals("media", VirtualAppRegistry.findById("cinema")?.id)
        assertEquals("media", VirtualAppRegistry.findById("video")?.id)
        assertEquals("media", VirtualAppRegistry.findById("streaming_hub")?.id)
        assertEquals("agents", VirtualAppRegistry.findById("agy")?.id)
        assertEquals("de.faserf.virtual.hermes.agy", VirtualAppRegistry.findById("agents")?.virtualPackage)
        assertEquals("music", VirtualAppRegistry.findById("music")?.id)
        assertEquals("tv_remote", VirtualAppRegistry.findByDeepLink("faserf-app://tv_remote?tab=apps")?.id)
        assertEquals("store", VirtualAppRegistry.findByDeepLink("faserf-app://store")?.id)
        assertEquals("media", VirtualAppRegistry.findByDeepLink("faserf-app://cinema")?.id)
        assertEquals("media", VirtualAppRegistry.findByDeepLink("faserf-app://video")?.id)
        assertEquals("media", VirtualAppRegistry.findByDeepLink("faserf-app://streaming-hub")?.id)
        assertEquals("messaging_hub", VirtualAppRegistry.findByDeepLink("faserf-app://messaging-hub")?.id)
        assertEquals("google_home", VirtualAppRegistry.findByDeepLink("faserf-app://google-home")?.id)
        assertNull(VirtualAppRegistry.findByDeepLink("https://example.com/tv_remote"))
        assertNotNull(VirtualAppRegistry.findById("pwa_host"))
    }

    @Test
    fun `capability and offline gating return exact availability states`() {
        val gameSeerr = VirtualAppRegistry.findById("gameseerr")!!
        val missing = VirtualAppRegistry.resolveAvailability(gameSeerr, emptySet(), isOnline = true)
        assertTrue(missing is VirtualAppAvailability.MissingCapability)
        assertEquals("gameseerr", (missing as VirtualAppAvailability.MissingCapability).capability)
        assertTrue(!missing.isLaunchable)

        val enabled = VirtualAppRegistry.resolveAvailability(gameSeerr, setOf("gameseerr"), isOnline = true)
        assertEquals(VirtualAppAvailability.Available, enabled)

        val chats = VirtualAppRegistry.findById("chats")!!
        val offline = VirtualAppRegistry.resolveAvailability(chats, emptySet(), isOnline = false)
        assertTrue(offline is VirtualAppAvailability.OfflineLimited)
        assertTrue(offline.isLaunchable)
    }

    @Test
    fun `search filters by query category and form factor`() {
        val hits = VirtualAppRegistry.search("desk", isTv = true)
        assertEquals(listOf("omnidesk"), hits.map { it.id })

        val lifestyle = VirtualAppRegistry.search("", isTv = false, category = VirtualAppCategory.HERMES_LIFESTYLE)
        assertEquals(setOf("finance", "gameseerr", "shop_studio"), lifestyle.map { it.id }.toSet())
    }
}
