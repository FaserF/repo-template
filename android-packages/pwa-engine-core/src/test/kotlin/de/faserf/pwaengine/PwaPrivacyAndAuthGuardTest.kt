// SPDX-License-Identifier: MIT
package de.faserf.pwaengine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PwaPrivacyAndAuthGuardTest {
    @Test
    fun blocksKnownTrackersAndAllowsOfficialServices() {
        assertTrue(PwaPrivacyAndAuthGuard.isBlockedHost("www.google-analytics.com"))
        assertTrue(PwaPrivacyAndAuthGuard.isBlockedHost("stats.g.doubleclick.net"))
        assertTrue(PwaPrivacyAndAuthGuard.isBlockedHost("sentry.io"))
        assertTrue(PwaPrivacyAndAuthGuard.isBlockedHost("api.branch.io"))
        assertFalse(PwaPrivacyAndAuthGuard.isBlockedHost("open.spotify.com"))
        assertFalse(PwaPrivacyAndAuthGuard.isBlockedHost("music.youtube.com"))
        assertFalse(PwaPrivacyAndAuthGuard.isBlockedHost("accounts.google.com"))
    }

    @Test
    fun restrictsEmeToTrustedMediaHosts() {
        assertTrue(PwaPrivacyAndAuthGuard.isTrustedEmeHost("open.spotify.com"))
        assertTrue(PwaPrivacyAndAuthGuard.isTrustedEmeHost("music.youtube.com"))
        assertTrue(PwaPrivacyAndAuthGuard.isTrustedEmeHost("www.youtube.com"))
        assertFalse(PwaPrivacyAndAuthGuard.isTrustedEmeHost("evil.example.com"))
    }

    @Test
    fun failureTrackerTriggersAtThresholdAndResetsOnSuccess() {
        val tracker = NativeFailureTracker(suggestThreshold = 2)
        assertFalse(tracker.shouldSuggestEmergencyPwa())
        assertEquals(1, tracker.recordFailure())
        assertFalse(tracker.shouldSuggestEmergencyPwa())
        assertEquals(2, tracker.recordFailure())
        assertTrue(tracker.shouldSuggestEmergencyPwa())
        tracker.recordSuccess()
        assertEquals(0, tracker.failureCount())
        assertFalse(tracker.shouldSuggestEmergencyPwa())
    }

    @Test
    fun pkcePairGeneratesValidVerifierAndChallenge() {
        val pair = PasskeyAuthTabLauncher.generatePkcePair()
        assertTrue(pair.codeVerifier.length >= 43)
        assertTrue(pair.codeChallenge.length >= 43)
        assertTrue(pair.state.length >= 16)
    }

    @Test
    fun emergencyServicesExposeShortsReelsAndTikTokUrlsSafely() {
        val ytShorts = EmergencyMediaService.YOUTUBE_SHORTS
        assertEquals("https://m.youtube.com/shorts", ytShorts.startUrl)
        assertEquals("https://www.youtube.com", ytShorts.cookieDomain)
        assertTrue(ytShorts.loginUrl.startsWith("https://accounts.google.com/"))
        assertFalse(PwaPrivacyAndAuthGuard.isBlockedHost("m.youtube.com"))

        val igReels = EmergencyMediaService.INSTAGRAM_REELS
        assertEquals("https://www.instagram.com/reels/", igReels.startUrl)
        assertEquals("https://www.instagram.com", igReels.cookieDomain)
        assertTrue(igReels.loginUrl.startsWith("https://www.instagram.com/"))
        assertFalse(PwaPrivacyAndAuthGuard.isBlockedHost("www.instagram.com"))

        val tt = EmergencyMediaService.TIKTOK_FEED
        assertEquals("https://www.tiktok.com/foryou", tt.startUrl)
        assertEquals("https://www.tiktok.com", tt.cookieDomain)
        assertTrue(tt.loginUrl.startsWith("https://www.tiktok.com/"))
        assertFalse(PwaPrivacyAndAuthGuard.isBlockedHost("www.tiktok.com"))
    }
}
