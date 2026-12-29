// SPDX-License-Identifier: MIT
package de.faserf.mediacore.auth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FreeTierContentPolicyTest {
    @Test
    fun detectsSpotifyAndYouTubeTiers() {
        assertEquals(AccountTier.PREMIUM, FreeTierContentPolicy.detectSpotifyTier("premium"))
        assertEquals(AccountTier.FREE, FreeTierContentPolicy.detectSpotifyTier("free"))
        assertEquals(AccountTier.FREE, FreeTierContentPolicy.detectSpotifyTier("open"))
        assertEquals(AccountTier.UNKNOWN, FreeTierContentPolicy.detectSpotifyTier(""))

        assertEquals(AccountTier.PREMIUM, FreeTierContentPolicy.detectYouTubeTier(hasPremiumBadge = true, isSignedIn = true))
        assertEquals(AccountTier.FREE, FreeTierContentPolicy.detectYouTubeTier(hasPremiumBadge = false, isSignedIn = true))
        assertEquals(AccountTier.ANONYMOUS, FreeTierContentPolicy.detectYouTubeTier(hasPremiumBadge = false, isSignedIn = false))
    }

    @Test
    fun skipsPaidCategoriesAndItemsOnFreeAccounts() {
        assertFalse(FreeTierContentPolicy.shouldSyncCategory(PolicyProvider.SPOTIFY, AccountTier.FREE, MediaContentCategory.AUDIOBOOKS))
        assertFalse(FreeTierContentPolicy.shouldSyncCategory(PolicyProvider.SPOTIFY, AccountTier.FREE, MediaContentCategory.PAID_PODCASTS))
        assertFalse(FreeTierContentPolicy.shouldSyncCategory(PolicyProvider.YOUTUBE, AccountTier.FREE, MediaContentCategory.MEMBERS_ONLY))
        assertFalse(FreeTierContentPolicy.shouldSyncCategory(PolicyProvider.YOUTUBE, AccountTier.FREE, MediaContentCategory.PAID_MOVIES_SHOWS))
        assertTrue(FreeTierContentPolicy.shouldSyncCategory(PolicyProvider.SPOTIFY, AccountTier.FREE, MediaContentCategory.PLAYLISTS))
        assertTrue(FreeTierContentPolicy.shouldSyncCategory(PolicyProvider.SPOTIFY, AccountTier.PREMIUM, MediaContentCategory.AUDIOBOOKS))
        assertTrue(FreeTierContentPolicy.shouldSyncCategory(PolicyProvider.JELLYFIN, AccountTier.FREE, MediaContentCategory.AUDIOBOOKS))

        assertFalse(FreeTierContentPolicy.shouldShowItem(PolicyProvider.SPOTIFY, AccountTier.FREE, isGatedEpisode = true))
        assertFalse(FreeTierContentPolicy.shouldShowItem(PolicyProvider.YOUTUBE, AccountTier.FREE, isMembersOnly = true))
        assertTrue(FreeTierContentPolicy.shouldShowItem(PolicyProvider.SPOTIFY, AccountTier.FREE))
        assertTrue(FreeTierContentPolicy.shouldShowItem(PolicyProvider.SPOTIFY, AccountTier.FREE, isAudiobook = true, strictFreeTierFiltering = false))
    }

    @Test
    fun gatesConnectReceiverAndEnhancedBitrateAndSearchTypes() {
        assertFalse(FreeTierContentPolicy.shouldEnableSpotifyConnectReceiver(AccountTier.FREE))
        assertFalse(FreeTierContentPolicy.shouldEnableSpotifyConnectReceiver(AccountTier.ANONYMOUS))
        assertTrue(FreeTierContentPolicy.shouldEnableSpotifyConnectReceiver(AccountTier.PREMIUM))

        assertFalse(FreeTierContentPolicy.shouldShowEnhancedBitrateBadge(AccountTier.FREE))
        assertTrue(FreeTierContentPolicy.shouldShowEnhancedBitrateBadge(AccountTier.PREMIUM))

        val filtered = FreeTierContentPolicy.filterSpotifySearchTypes(listOf("track", "album", "audiobook", "playlist"), AccountTier.FREE)
        assertEquals(listOf("track", "album", "playlist"), filtered)
    }
}
