// SPDX-License-Identifier: MIT
package de.faserf.mesh

import de.faserf.mesh.couch.CouchJoinLinkBuilder
import de.faserf.mesh.couch.CouchRole
import de.faserf.mesh.couch.ScopedRoomTokenSigner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CouchMultiplayerTest {
    private val secret = ScopedRoomTokenSigner.generateSecretKey()

    @Test
    fun `validates matching room token and rejects cross-room expiry nonce mismatch and tamper`() {
        val room = ScopedRoomTokenSigner.generateRoomCode()
        assertEquals(5, room.length)
        assertTrue(room.all { it in ScopedRoomTokenSigner.ROOM_CODE_ALPHABET })

        val nonce = ScopedRoomTokenSigner.generateNonce()
        val token = ScopedRoomTokenSigner.sign(secret, room, 2_000L, CouchRole.PLAYER_SEAT.wire, nonce)
        val claims = ScopedRoomTokenSigner.verify(secret, token, room, 1_500L, expectedNonce = nonce)
        assertNotNull(claims)
        assertEquals(room, claims?.roomCode)
        assertEquals("player_seat", claims?.roleScope)

        // Cross-room refusal
        assertNull(ScopedRoomTokenSigner.verify(secret, token, "ZZZZZ", 1_500L, expectedNonce = nonce))
        // Expiry refusal
        assertNull(ScopedRoomTokenSigner.verify(secret, token, room, 2_001L, expectedNonce = nonce))
        // Rotated nonce refusal
        assertNull(ScopedRoomTokenSigner.verify(secret, token, room, 1_500L, expectedNonce = "other"))
        // Wrong secret refusal
        assertNull(ScopedRoomTokenSigner.verify(ScopedRoomTokenSigner.generateSecretKey(), token, room, 1_500L))
        // Tampered role refusal
        val tampered = token.replace("player_seat", "host_stage")
        assertNull(ScopedRoomTokenSigner.verify(secret, tampered, room, 1_500L))
    }

    @Test
    fun `builds canonical join bundle with web deep link and github latest apk url`() {
        val bundle = CouchJoinLinkBuilder.build(
            hubBaseUrl = "https://hub.example.org/",
            roomCode = "ABC23",
            guestToken = "v1.ABC23.9999.player_seat.n1.sig",
            expiresEpochSec = 9999L,
            ownerRepo = "FaserF/smarthome-launcher",
        )
        assertTrue(bundle.webControllerUrl.startsWith("https://hub.example.org/?nexscore_room=ABC23&guest_token="))
        assertTrue(bundle.nativeAppDeepLink.startsWith("faserf-app://nexscore?room=ABC23&guest_token="))
        assertEquals("https://github.com/FaserF/smarthome-launcher/releases/latest", bundle.latestAndroidApkUrl)
        assertEquals("ABC23", bundle.roomCode)
    }
}
