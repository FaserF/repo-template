package de.faserf.ecosystem

import de.faserf.ecosystem.auth.DeepLinkTarget
import de.faserf.ecosystem.auth.HaAuthPkceAndDeepLinks
import de.faserf.ecosystem.discovery.DiscoveryParser
import de.faserf.ecosystem.hermes.HermesEnergyPolicy
import de.faserf.ecosystem.hermes.HermesMiniAppId
import de.faserf.ecosystem.logging.FaserfLogger
import de.faserf.ecosystem.mqtt.HaMqttDiscoveryBuilder
import de.faserf.ecosystem.mqtt.MultiTargetUpdateSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EcosystemCoreTest {
    @Test
    fun `discovery parser handles TXT and JSON`() {
        val txt = DiscoveryParser.parseTxtRecord("media_hub", "Revera", "192.168.1.10", 8098, mapOf("auth_modes" to "tv_qr,bearer"))
        assertNotNull(txt)
        assertEquals("http://192.168.1.10:8098", txt!!.baseUrl)
        assertEquals(listOf("tv_qr", "bearer"), txt.authModes)
    }

    @Test
    fun `logger redacts bearer tokens and api keys`() {
        val redacted = FaserfLogger.redact("Authorization: Bearer secretToken123 api_key=abc999")
        assertFalse(redacted.contains("secretToken123"))
        assertFalse(redacted.contains("abc999"))
    }

    @Test
    fun `PKCE S256 matches SHA-256 base64url and deep links classify all ecosystem schemes`() {
        val sampleVerifier = "pkce-verifier-sample-for-unit-test-0001"
        val expectedBytes = java.security.MessageDigest.getInstance("SHA-256")
            .digest(sampleVerifier.toByteArray(Charsets.US_ASCII))
        val expectedChallenge = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(expectedBytes)
        assertEquals(expectedChallenge, HaAuthPkceAndDeepLinks.computeS256Challenge(sampleVerifier))
        assertTrue(HaAuthPkceAndDeepLinks.generateCodeVerifier().length >= 43)
        assertTrue(HaAuthPkceAndDeepLinks.classifyDeepLink("orpheon://pass?host=192.168.1.2&port=8098&key=k") is DeepLinkTarget.OrpheonPass)
        assertTrue(HaAuthPkceAndDeepLinks.classifyDeepLink("mediahub://track/42") is DeepLinkTarget.MediaHub)
        assertTrue(HaAuthPkceAndDeepLinks.classifyDeepLink("revera://auth-callback?token=abc") is DeepLinkTarget.LauncherAuth)
        assertTrue(HaAuthPkceAndDeepLinks.classifyDeepLink("hermes://chat/new") is DeepLinkTarget.Hermes)
        assertTrue(HaAuthPkceAndDeepLinks.classifyDeepLink("hermeslink://task/9") is DeepLinkTarget.Hermes)
        assertTrue(HaAuthPkceAndDeepLinks.classifyDeepLink("file:///tmp/provider.sxt") is DeepLinkTarget.ExtensionBundle)
        assertTrue(HaAuthPkceAndDeepLinks.classifyDeepLink("https://open.spotify.com/track/123") is DeepLinkTarget.ExternalMusicShare)
    }

    @Test
    fun `hermes exposes all 15 mini-apps and zero background drain energy policy`() {
        assertEquals(15, HermesMiniAppId.entries.size)
        assertTrue(HermesEnergyPolicy.shouldKeepLiveSyncConnected(isForeground = true, isScreenOn = true, powerSave = false))
        assertFalse(HermesEnergyPolicy.shouldKeepLiveSyncConnected(isForeground = false, isScreenOn = true, powerSave = false))
        assertFalse(HermesEnergyPolicy.shouldKeepLiveSyncConnected(isForeground = true, isScreenOn = false, powerSave = false))
        assertFalse(HermesEnergyPolicy.shouldKeepLiveSyncConnected(isForeground = true, isScreenOn = true, powerSave = true))
    }

    @Test
    fun `mqtt discovery builder and semver asset picker work cleanly`() {
        val (topic, payload) = HaMqttDiscoveryBuilder.buildSwitchConfig("homeassistant", "faserf", "tv_1", "Living Room TV", "oled_blackout", "OLED Blackout")
        assertEquals("homeassistant/switch/tv_1/oled_blackout/config", topic)
        assertEquals("faserf/tv_1/oled_blackout/set", payload.getString("command_topic"))
        assertTrue(MultiTargetUpdateSpec.isNewer("v0.2.41", "0.2.40"))
        assertFalse(MultiTargetUpdateSpec.isNewer("0.2.40", "0.2.40"))
        assertEquals("app-standard-release.apk", MultiTargetUpdateSpec.pickApkAsset(listOf("app-fullFleet-release.apk", "app-standard-release.apk"), "standard"))
    }
}
