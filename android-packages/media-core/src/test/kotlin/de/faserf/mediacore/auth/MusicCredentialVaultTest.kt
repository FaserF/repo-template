// SPDX-License-Identifier: MIT
package de.faserf.mediacore.auth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicCredentialVaultTest {
    @Test
    fun roundTripsSpotifyAndYouTubeSessions() {
        val vault = MusicCredentialVault(InMemoryCredentialStorage())
        val sp = SpotifySessionData(
            spDc = "AQD-test-sp-dc-token-value",
            accessToken = "BQC-access",
            expiresAtEpochMs = System.currentTimeMillis() + 3_600_000L,
            displayName = "Tester",
            isPremium = true,
        )
        vault.saveSpotify(sp)
        val loadedSp = vault.readSpotify()
        assertNotNull(loadedSp)
        assertEquals(sp.spDc, loadedSp!!.spDc)
        assertTrue(loadedSp.isAccessTokenValid)
        assertTrue(loadedSp.isPremium)

        val yt = YouTubeSessionData(
            accessToken = "ya29.test",
            refreshToken = "1//refresh",
            expiresAtEpochMs = System.currentTimeMillis() + 3_600_000L,
            pageIdToken = "brand-page-1",
            cookieHeader = "SAPISID=abc123; LOGIN_INFO=xyz",
            displayName = "YT Tester",
        )
        vault.saveYouTube(yt)
        val loadedYt = vault.readYouTube()
        assertNotNull(loadedYt)
        assertEquals("brand-page-1", loadedYt!!.pageIdToken)
        assertEquals("abc123", vault.extractSapisid(loadedYt.cookieHeader))
    }

    @Test
    fun privacyDefaultsAreConservativeAndSurviveSignOut() {
        val vault = MusicCredentialVault(InMemoryCredentialStorage())
        val defaults = vault.readPrivacy()
        assertFalse(defaults.incognitoMode)
        assertFalse(defaults.allowScrobbling)
        assertFalse(defaults.allowHubSync)

        vault.updatePrivacy { it.copy(incognitoMode = true, allowExternalLyrics = false) }
        vault.saveLibrespotCredsBlob("""{"username":"u","credentials":"b"}""")
        vault.signOutAll()

        assertNull(vault.readSpotify())
        assertNull(vault.readYouTube())
        assertNull(vault.readLibrespotCredsBlob())
        assertTrue(vault.readPrivacy().incognitoMode)
        assertFalse(vault.readPrivacy().allowExternalLyrics)
    }

    @Test
    fun expiredAccessTokenReportsInvalid() {
        val sp = SpotifySessionData(spDc = "ok", accessToken = "old", expiresAtEpochMs = System.currentTimeMillis() - 1_000L)
        assertTrue(sp.hasSession)
        assertFalse(sp.isAccessTokenValid)
    }
}
