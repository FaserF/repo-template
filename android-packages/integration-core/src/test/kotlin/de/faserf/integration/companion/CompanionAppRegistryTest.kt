// SPDX-License-Identifier: MIT
package de.faserf.integration.companion

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CompanionAppRegistryTest {

    @Test
    fun catalogContainsAll24UniqueSpecs() {
        val specs = CompanionAppCatalog.specs
        assertEquals(24, specs.size)
        val ids = specs.map { it.id }
        assertEquals(ids.size, ids.toSet().size)
        val expected = setOf(
            "ares", "telegram", "whatsapp", "youtube", "yt_music",
            "antigravity", "bitwarden", "google_calendar", "google_clock",
            "google_files", "google_gemini", "google_news", "google_maps",
            "mydealz", "reddit", "shielddns_pwa", "aegisbot_pwa", "home_assistant",
            "finance_hub", "drillisch", "wikijs_pwa", "paperless_pwa", "komodo_pwa", "omniroute_pwa",
        )
        assertEquals(expected, ids.toSet())
    }

    @Test
    fun revancedAndMorpheHavePriorityOverStockYouTubeAndMusic() {
        val yt = CompanionAppCatalog.findById("youtube")!!
        val stockYtIndex = yt.packageCandidates.indexOf("com.google.android.youtube")
        assertTrue(yt.packageCandidates.indexOf("org.smarttube.stable") in 0 until stockYtIndex)
        assertTrue(yt.packageCandidates.indexOf("app.revanced.android.youtube") in 0 until stockYtIndex)
        assertTrue(yt.packageCandidates.indexOf("app.morphe.android.youtube") in 0 until stockYtIndex)

        val ytm = CompanionAppCatalog.findById("yt_music")!!
        val stockYtmIndex = ytm.packageCandidates.indexOf("com.google.android.apps.youtube.music")
        assertTrue(ytm.packageCandidates.indexOf("app.revanced.android.apps.youtube.music") in 0 until stockYtmIndex)
        assertTrue(ytm.packageCandidates.indexOf("app.morphe.android.apps.youtube.music") in 0 until stockYtmIndex)
        assertTrue(ytm.packageCandidates.indexOf("com.google.android.youtube.tvmusic") in 0 until stockYtmIndex)
    }

    @Test
    fun findByPackageMatchesNativeAndModifiedPackages() {
        assertEquals("home_assistant", CompanionAppCatalog.findByPackage("io.homeassistant.companion.android")?.id)
        assertEquals("youtube", CompanionAppCatalog.findByPackage("app.revanced.android.youtube")?.id)
        assertEquals("yt_music", CompanionAppCatalog.findByPackage("app.morphe.android.apps.youtube.music")?.id)
        assertEquals("telegram", CompanionAppCatalog.findByPackage("org.thunderdog.challegram")?.id)
        assertEquals("ares", CompanionAppCatalog.findByPackage("com.hermesagent.hermes_android")?.id)
        assertNull(CompanionAppCatalog.findByPackage("com.example.nonexistent"))
    }

    @Test
    fun findByPwaMatchesShieldDnsAndAegisBot() {
        assertEquals("shielddns_pwa", CompanionAppCatalog.findByPwa("pwa_1", "ShieldDNS", "")?.id)
        assertEquals("shielddns_pwa", CompanionAppCatalog.findByPwa("dns", "My Shield-DNS", "")?.id)
        assertEquals("aegisbot_pwa", CompanionAppCatalog.findByPwa("bot_1", "AegisBot", "")?.id)
        assertEquals("aegisbot_pwa", CompanionAppCatalog.findByPwa("x", "Monitor", "https://aegis-bot.example")?.id)
        assertNull(CompanionAppCatalog.findByPwa("notes", "Standard Notes", "https://app.standardnotes.com"))
    }

    @Test
    fun buildSearchUriEncodesSpacesAndSpecialChars() {
        val yt = CompanionAppCatalog.findById("youtube")!!
        assertEquals(
            "https://www.youtube.com/results?search_query=pixel+10+pro",
            CompanionAppCatalog.buildSearchUri(yt, "  pixel 10 pro  "),
        )
        val mydealz = CompanionAppCatalog.findById("mydealz")!!
        assertEquals(
            "https://www.mydealz.de/search?q=usb+c+hub",
            CompanionAppCatalog.buildSearchUri(mydealz, "usb c hub"),
        )
        val bw = CompanionAppCatalog.findById("bitwarden")!!
        assertNull(CompanionAppCatalog.buildSearchUri(bw, "test"))
    }

    @Test
    fun noPrivateDomainsOrTailscaleIpsInCatalog() {
        val serialized = CompanionAppCatalog.specs.toString().lowercase()
        assertFalse(serialized.contains("fabiseitz.de"))
        assertFalse(serialized.contains("tailnet"))
        assertFalse(serialized.contains("100.64."))
        assertFalse(serialized.contains("192.168."))
        val shield = CompanionAppCatalog.findById("shielddns_pwa")!!
        assertTrue(shield.isPwa)
        assertNull(shield.installUrl)
        assertNotNull(shield.quickActions.firstOrNull { it.internalRoute == "private_dns" })
    }
}
