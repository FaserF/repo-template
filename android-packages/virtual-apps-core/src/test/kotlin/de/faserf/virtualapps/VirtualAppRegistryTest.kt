// SPDX-License-Identifier: MIT
package de.faserf.virtualapps

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VirtualAppRegistryTest {
    @Test
    fun `registry exposes core 15 and 10 active hermes domain virtual apps`() {
        assertEquals(15, VirtualAppRegistry.coreApps.size)
        assertEquals(10, VirtualAppRegistry.hermesDomainApps.size)
        assertEquals(25, VirtualAppRegistry.allApps.size)

        val expectedCore = setOf(
            "settings", "tv_remote", "media", "music", "shorts", "hermes",
            "agents", "integrations", "updates",
            "store", "messaging_hub", "google_home", "virtual_android", "nexscore", "transit",
        )
        assertEquals(expectedCore, VirtualAppRegistry.coreApps.map { it.id }.toSet())
        val shorts = VirtualAppRegistry.findById(VirtualAppRegistry.CORE_SHORTS)!!
        assertTrue(shorts.supportsPhone)
        assertTrue(!shorts.supportsTv)
        assertTrue(shorts.defaultAliasOnPhone)
        assertTrue(!shorts.defaultAliasOnTv)
        val virtualAndroid = VirtualAppRegistry.findById(VirtualAppRegistry.CORE_VIRTUAL_ANDROID)!!
        assertTrue(virtualAndroid.supportsPhone)
        assertTrue(!virtualAndroid.supportsTv)
        assertTrue(!virtualAndroid.enabledByDefault)
        assertTrue(!virtualAndroid.defaultAliasOnPhone && !virtualAndroid.defaultAliasOnTv)
        assertTrue(virtualAndroid.defaultHiddenInLauncher)
        assertTrue(
            VirtualAppRegistry.allApps
                .filterNot { it.id == VirtualAppRegistry.CORE_VIRTUAL_ANDROID }
                .all { it.enabledByDefault },
        )
        val integrations = VirtualAppRegistry.findById(VirtualAppRegistry.CORE_INTEGRATIONS)!!
        assertTrue(integrations.defaultHiddenInLauncher)
        assertTrue(!integrations.defaultAliasOnPhone && !integrations.defaultAliasOnTv)
        assertTrue(!integrations.hasSystemAlias)
        val updates = VirtualAppRegistry.findById(VirtualAppRegistry.CORE_UPDATES)!!
        assertTrue(updates.defaultHiddenInLauncher)
        assertTrue(!updates.defaultAliasOnPhone && !updates.defaultAliasOnTv)
        assertTrue(!updates.hasSystemAlias)
        assertTrue(
            VirtualAppRegistry.allApps
                .filterNot { it.id in setOf(VirtualAppRegistry.CORE_INTEGRATIONS, VirtualAppRegistry.CORE_UPDATES, VirtualAppRegistry.CORE_VIRTUAL_ANDROID, VirtualAppRegistry.HERMES_CODING_FLEET, VirtualAppRegistry.HERMES_TEAM_AGORA) }
                .all { it.defaultAliasOnPhone && !it.defaultHiddenInLauncher },
        )

        val expectedHermes = setOf(
            "chats", "monitor", "automations", "news", "coding_fleet",
            "team_agora", "knowledge_memory", "finance", "omnidesk", "pwa_host",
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
            "integrations" to "faserf-app://settings?section=plugins_updates&tab=installed",
            "updates" to "faserf-app://settings?section=plugins_updates&tab=updates",
            "messaging_hub" to "faserf-app://messaging-hub",
            "google_home" to "faserf-app://google-home",
            "virtual_android" to "faserf-app://virtual-android",
            "coding_fleet" to "faserf-app://agents?tab=coding",
            "team_agora" to "faserf-app://agents?tab=agora",
        )
        all.forEach { app ->
            assertTrue("Manifest ${app.id} errors: ${app.validate()}", app.validate().isEmpty())
            assertEquals(expectedDeepLinks[app.id] ?: "faserf-app://${app.id}", app.deepLinkUri)
            assertTrue("Title too long for 4-col drawer: ${app.title}", app.title.length <= 12)
            assertTrue(app.supportsPhone)
            if (app.id == VirtualAppRegistry.CORE_SHORTS || app.id == VirtualAppRegistry.CORE_VIRTUAL_ANDROID) {
                assertTrue(!app.supportsTv)
            } else {
                assertTrue(app.supportsTv)
            }
        }
    }

    @Test
    fun `lookup resolves canonical ids legacy media aliases and deep links`() {
        assertEquals("monitor", VirtualAppRegistry.findById("control_center")?.id)
        assertEquals("nexscore", VirtualAppRegistry.findById("games_hub")?.id)
        assertNull(VirtualAppRegistry.findById("gameseerr"))
        assertNull(VirtualAppRegistry.findById("game_seerr"))
        assertNull(VirtualAppRegistry.findById("shop_studio"))
        assertEquals("media", VirtualAppRegistry.findById("media_hub")?.id)
        assertEquals("media", VirtualAppRegistry.findById("mediahub")?.id)
        assertEquals("media", VirtualAppRegistry.findById("cinema")?.id)
        assertEquals("media", VirtualAppRegistry.findById("video")?.id)
        assertEquals("media", VirtualAppRegistry.findById("streaming_hub")?.id)
        assertEquals("media", VirtualAppRegistry.findById("streaming-hub")?.id)
        assertEquals("automations", VirtualAppRegistry.findById("routines")?.id)
        assertEquals("automations", VirtualAppRegistry.findById("routine_studio")?.id)
        assertEquals("automations", VirtualAppRegistry.findById("routine-studio")?.id)
        assertEquals("automations", VirtualAppRegistry.findByDeepLink("faserf-app://routine_studio")?.id)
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
        val coding = VirtualAppRegistry.findById("coding_fleet")!!
        val missing = VirtualAppRegistry.resolveAvailability(coding, emptySet(), isOnline = true)
        assertTrue(missing is VirtualAppAvailability.MissingCapability)
        assertEquals("paseo", (missing as VirtualAppAvailability.MissingCapability).capability)
        assertTrue(!missing.isLaunchable)

        val enabled = VirtualAppRegistry.resolveAvailability(coding, setOf("paseo"), isOnline = true)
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
        assertEquals(setOf("finance"), lifestyle.map { it.id }.toSet())
    }

    @Test
    fun `primary media apps and unified media routing resolve legacy aliases and routines`() {
        val mediaApps = VirtualAppRegistry.primaryMediaApps()
        assertEquals(listOf(VirtualAppRegistry.CORE_MEDIA, VirtualAppRegistry.CORE_MUSIC), mediaApps.map { it.id })
        assertEquals("automations", VirtualAppRegistry.routinesApp()?.id)
        assertEquals("automations", VirtualAppRegistry.findByDeepLink("faserf-app://routines")?.id)

        assertTrue(VirtualAppRegistry.isSupersededLegacyMediaId(VirtualAppRegistry.CORE_CINEMA))
        assertTrue(VirtualAppRegistry.isSupersededLegacyMediaId(VirtualAppRegistry.CORE_VIDEO))
        assertTrue(VirtualAppRegistry.isSupersededLegacyMediaId(VirtualAppRegistry.CORE_STREAMING_HUB))
        assertTrue(VirtualAppRegistry.isSupersededLegacyMediaId("media_hub"))
        assertTrue(!VirtualAppRegistry.isSupersededLegacyMediaId(VirtualAppRegistry.CORE_MEDIA))
        assertTrue(!VirtualAppRegistry.isSupersededLegacyMediaId(VirtualAppRegistry.CORE_CINEMA, unifiedModeActive = false))

        val cinemaRoute = VirtualAppRegistry.resolveUnifiedMediaRoute("faserf-app://cinema")!!
        assertEquals(VirtualAppRegistry.CORE_MEDIA, cinemaRoute.targetAppId)
        assertEquals(VirtualAppMediaRouting.SUBTAB_CINEMA, cinemaRoute.initialSubTab)
        assertTrue(cinemaRoute.isLegacyAlias)
        assertEquals("cinema", cinemaRoute.supersededId)

        val videoRoute = VirtualAppRegistry.resolveUnifiedMediaRoute("video")!!
        assertEquals(VirtualAppRegistry.CORE_MEDIA, videoRoute.targetAppId)
        assertEquals(VirtualAppMediaRouting.SUBTAB_VIDEO, videoRoute.initialSubTab)

        val liveTvRoute = VirtualAppRegistry.resolveUnifiedMediaRoute("streaming_hub")!!
        assertEquals(VirtualAppRegistry.CORE_MEDIA, liveTvRoute.targetAppId)
        assertEquals(VirtualAppMediaRouting.SUBTAB_LIVE_TV, liveTvRoute.initialSubTab)

        val explicitTab = VirtualAppRegistry.resolveUnifiedMediaRoute("faserf-app://media?tab=offline")!!
        assertEquals(VirtualAppRegistry.CORE_MEDIA, explicitTab.targetAppId)
        assertEquals("offline", explicitTab.initialSubTab)
        assertTrue(!explicitTab.isLegacyAlias)

        val musicRoute = VirtualAppRegistry.resolveUnifiedMediaRoute("faserf-app://music")!!
        assertEquals(VirtualAppRegistry.CORE_MUSIC, musicRoute.targetAppId)

        val routinesRoute = VirtualAppRegistry.resolveUnifiedMediaRoute("faserf-app://routines")!!
        assertEquals(VirtualAppRegistry.HERMES_AUTOMATIONS, routinesRoute.targetAppId)
        assertEquals("faserf-app://routines", routinesRoute.deepLinkUri)
    }

    @Test
    fun `pluginSlug mappings and activeApps filter by installed enabled and form factor`() {
        assertEquals("media-hub", VirtualAppRegistry.findById(VirtualAppRegistry.CORE_MEDIA)?.pluginSlug)
        assertEquals("tv-remote", VirtualAppRegistry.findById(VirtualAppRegistry.CORE_TV_REMOTE)?.pluginSlug)
        assertEquals("google-home", VirtualAppRegistry.findById(VirtualAppRegistry.CORE_GOOGLE_HOME)?.pluginSlug)
        assertEquals("pwa-apps", VirtualAppRegistry.findById(VirtualAppRegistry.HERMES_PWA_HOST)?.pluginSlug)
        assertEquals("shorts-hub", VirtualAppRegistry.findById(VirtualAppRegistry.CORE_SHORTS)?.pluginSlug)
        assertEquals("jellyfin", VirtualAppRegistry.legacyPluginSlugAliases[VirtualAppRegistry.CORE_CINEMA])

        val activeTv = VirtualAppRegistry.activeApps(
            installedSlugs = setOf("media-hub", "shorts-hub", "pwa-apps"),
            enabledSlugs = setOf("media-hub", "shorts-hub"),
            isTv = true,
        )
        // shorts-hub is phone-only; pwa-apps is not enabled; media-hub backs media + music.
        assertEquals(setOf("media", "music"), activeTv.map { it.id }.toSet())

        val activePhone = VirtualAppRegistry.activeApps(
            installedSlugs = setOf("media-hub", "shorts-hub"),
            enabledSlugs = setOf("media-hub", "shorts-hub"),
            isTv = false,
        )
        assertEquals(setOf("media", "music", "shorts"), activePhone.map { it.id }.toSet())
    }
}
