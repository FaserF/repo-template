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
}
