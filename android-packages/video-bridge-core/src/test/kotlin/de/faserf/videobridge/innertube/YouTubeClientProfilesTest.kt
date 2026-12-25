// SPDX-License-Identifier: MIT
package de.faserf.videobridge.innertube

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class YouTubeClientProfilesTest {

    @Test
    fun catalogProvidesAtLeast21UniqueProfilesWithRequiredIdentities() {
        val profiles = YouTubeClientProfiles.all
        assertTrue("Expected at least 21 profiles, got ${profiles.size}", profiles.size >= 21)
        assertEquals(profiles.size, profiles.map { it.id }.toSet().size)

        val requiredIds = listOf(
            "TVHTML5",
            "TVHTML5_SIMPLY",
            "TV_EMBED",
            "WEB",
            "WEB_EMBED",
            "WEB_CREATOR",
            "WEB_REMIX",
            "WEB_SAFARI",
            "MWEB",
            "ANDROID",
            "ANDROID_VR",
            "ANDROID_MUSIC",
            "IOS",
            "IOS_MUSIC",
            "VISIONOS",
        )
        for (id in requiredIds) {
            val profile = YouTubeClientProfiles.byId(id)
            assertNotNull("Missing profile $id", profile)
            assertTrue(profile!!.clientName.isNotBlank())
            assertTrue(profile.clientVersion.isNotBlank())
            assertTrue(profile.userAgent.isNotBlank())
            assertTrue(profile.referer.startsWith("https://"))
            assertTrue(profile.signatureTimestamp > 0)
        }
    }

    @Test
    fun buildHeadersIncludesVisitorDataAndRespectsOAuthCapability() {
        val tvHeaders = YouTubeClientProfiles.TVHTML5.buildHeaders(
            visitorData = "Cgt2aXNpdG9yMTIz",
            authorization = "Bearer token-abc",
            extraHeaders = mapOf("X-Custom-Trace" to "1"),
        )
        assertEquals("7", tvHeaders["X-YouTube-Client-Name"])
        assertEquals(YouTubeClientProfiles.TVHTML5.clientVersion, tvHeaders["X-YouTube-Client-Version"])
        assertEquals("Cgt2aXNpdG9yMTIz", tvHeaders["X-Goog-Visitor-Id"])
        assertEquals("Bearer token-abc", tvHeaders["Authorization"])
        assertEquals("https://www.youtube.com/tv", tvHeaders["Referer"])
        assertEquals("1", tvHeaders["X-Custom-Trace"])

        val vrHeaders = YouTubeClientProfiles.ANDROID_VR.buildHeaders(
            visitorData = "Cgt2aXNpdG9yOTk5",
            authorization = "Bearer should-be-omitted",
        )
        assertEquals("28", vrHeaders["X-YouTube-Client-Name"])
        assertEquals("Cgt2aXNpdG9yOTk5", vrHeaders["X-Goog-Visitor-Id"])
        assertFalse(vrHeaders.containsKey("Authorization"))
    }

    @Test
    fun buildContextJsonPopulatesClientAndEmbedFields() {
        val embedJson = YouTubeClientProfiles.TV_EMBED.buildContextJson(
            hl = "de",
            gl = "DE",
            visitorData = "CgtdGVzdA==",
            utcOffsetMinutes = 60,
        )
        assertTrue(embedJson.contains(""""clientName":"TVHTML5_SIMPLY_EMBEDDED_PLAYER""""))
        assertTrue(embedJson.contains(""""clientScreen":"EMBED""""))
        assertTrue(embedJson.contains(""""hl":"de""""))
        assertTrue(embedJson.contains(""""gl":"DE""""))
        assertTrue(embedJson.contains(""""visitorData":"CgtdGVzdA==""""))
        assertTrue(embedJson.contains(""""thirdParty":{"embedUrl":"https://www.youtube.com/"}"""))

        val visionJson = YouTubeClientProfiles.VISIONOS.buildContextJson()
        assertTrue(visionJson.contains(""""clientName":"VISIONOS""""))
        assertTrue(visionJson.contains(""""osName":"visionOS""""))
        assertFalse(visionJson.contains("thirdParty"))
    }

    @Test
    fun lookupIsCaseInsensitiveAndFallbackChainsAreOrdered() {
        assertEquals(YouTubeClientProfiles.ANDROID_VR, YouTubeClientProfiles.byId("android_vr"))
        assertNull(YouTubeClientProfiles.byId("UNKNOWN_PROFILE"))

        val unauthChain = YouTubeClientProfiles.playbackFallbackOrder(authenticated = false)
        assertEquals(YouTubeClientProfiles.ANDROID_VR, unauthChain.first())
        assertTrue(unauthChain.any { it == YouTubeClientProfiles.VISIONOS })

        val authChain = YouTubeClientProfiles.playbackFallbackOrder(authenticated = true)
        assertEquals(YouTubeClientProfiles.TVHTML5, authChain.first())
        assertTrue(authChain.first().supportsOAuth)
    }
}
