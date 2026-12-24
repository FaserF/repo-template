package de.faserf.cast.crypto

import de.faserf.cast.model.CastServerAccess
import de.faserf.cast.model.CastServerKind
import de.faserf.cast.protocol.CastDirection
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CastCryptoTest {
    @Test
    fun encryptDecryptRoundTripAndReplayProtection() {
        val key = CastCrypto.randomBytes(CastCrypto.KEY_BYTES)
        val payload = "cast-control-payload-v1".toByteArray(Charsets.UTF_8)

        val frame1 = CastCrypto.encryptFrame(key, payload, CastDirection.SENDER_TO_RECEIVER.wire, sequence = 1L)
        val decrypted1 = CastCrypto.decryptFrame(key, frame1, CastDirection.SENDER_TO_RECEIVER.wire, minExclusiveSequence = 0L)

        assertEquals(CastDirection.SENDER_TO_RECEIVER.wire, decrypted1.direction)
        assertEquals(1L, decrypted1.sequence)
        assertArrayEquals(payload, decrypted1.payload)

        // Replay of sequence 1 must be rejected.
        assertThrowsSecurity {
            CastCrypto.decryptFrame(key, frame1, CastDirection.SENDER_TO_RECEIVER.wire, minExclusiveSequence = 1L)
        }
    }

    @Test
    fun decryptRejectsTamperedCiphertextHeaderDirectionAndWrongKey() {
        val key = CastCrypto.randomBytes(CastCrypto.KEY_BYTES)
        val wrongKey = CastCrypto.randomBytes(CastCrypto.KEY_BYTES)
        val payload = "secret-media-handoff".toByteArray(Charsets.UTF_8)
        val frame = CastCrypto.encryptFrame(key, payload, CastDirection.SENDER_TO_RECEIVER.wire, sequence = 5L)

        // Tamper ciphertext byte.
        val tamperedCipher = frame.copyOf()
        tamperedCipher[tamperedCipher.lastIndex] = (tamperedCipher.last().toInt() xor 0x01).toByte()
        assertThrowsSecurity {
            CastCrypto.decryptFrame(key, tamperedCipher, CastDirection.SENDER_TO_RECEIVER.wire, minExclusiveSequence = 0L)
        }

        // Tamper sequence header (AAD).
        val tamperedHeader = frame.copyOf()
        tamperedHeader[CastCrypto.HEADER_BYTES - 1] = 0x7F
        assertThrowsSecurity {
            CastCrypto.decryptFrame(key, tamperedHeader, CastDirection.SENDER_TO_RECEIVER.wire, minExclusiveSequence = 0L)
        }

        // Wrong direction.
        assertThrowsSecurity {
            CastCrypto.decryptFrame(key, frame, CastDirection.RECEIVER_TO_SENDER.wire, minExclusiveSequence = 0L)
        }

        // Wrong key.
        assertThrowsSecurity {
            CastCrypto.decryptFrame(wrongKey, frame, CastDirection.SENDER_TO_RECEIVER.wire, minExclusiveSequence = 0L)
        }

        // Truncated frame.
        assertThrowsSecurity {
            CastCrypto.decryptFrame(key, frame.copyOf(10), CastDirection.SENDER_TO_RECEIVER.wire, minExclusiveSequence = 0L)
        }
    }

    @Test
    fun hkdfDerivesDistinctDirectionalSessionKeys() {
        val secret = CastCrypto.randomBytes(32)
        val salt = CastCrypto.randomBytes(32)
        val keysA = CastCrypto.deriveSessionKeys(secret, salt)
        val keysB = CastCrypto.deriveSessionKeys(secret, salt)

        assertEquals(keysA, keysB)
        assertFalse(keysA.senderToReceiverKey.contentEquals(keysA.receiverToSenderKey))
        assertNotEquals(keysA.toString(), keysA.senderToReceiverKey.decodeToString())
        assertTrue(keysA.toString().contains("REDACTED"))
    }

    @Test
    fun serverAccessAndPairedPeerRedactSecretsInToString() {
        val secretToken = "ultra-secret-media-token-9911"
        val access = CastServerAccess(
            kind = CastServerKind.JELLYFIN,
            serverId = "srv-1",
            name = "Living Room Server",
            baseUrls = listOf("http://media.local:8096", "https://media.example.org"),
            token = secretToken,
            userId = "user-42",
            userName = "Alex",
            deviceId = "dev-9",
        )
        assertFalse(access.toString().contains(secretToken))
        assertTrue(access.toString().contains("REDACTED"))
        assertEquals(access, CastServerAccess.fromJson(access.toJson()))

        val peerSecret = CastCrypto.encodeBase64(CastCrypto.randomBytes(32))
        val peer = CastPairedPeer("peer-1", "Phone", peerSecret, pairedAtMs = 1000L)
        assertFalse(peer.toString().contains(peerSecret))
        assertTrue(peer.toString().contains("REDACTED"))
    }

    @Test
    fun jsonFilePairedPeerStorePersistsReloadsAndRemoves() {
        val dir = Files.createTempDirectory("cast-peer-store-test").toFile()
        val file = File(dir, "peers.json")
        try {
            val store1 = JsonFileCastPairedPeerStore(file)
            val peer = CastPairedPeer(
                peerId = "phone-abc",
                peerName = "Test Phone",
                sharedSecretBase64 = CastCrypto.encodeBase64(CastCrypto.randomBytes(32)),
                pairedAtMs = 1234L,
                lastSeenMs = 1234L,
            )
            store1.upsert(peer)
            store1.touch("phone-abc", 5678L)
            store1.flush()

            val store2 = JsonFileCastPairedPeerStore(file)
            val reloaded = store2.get("phone-abc")
            assertEquals("Test Phone", reloaded?.peerName)
            assertEquals(5678L, reloaded?.lastSeenMs)

            assertTrue(store2.remove("phone-abc"))
            assertNull(JsonFileCastPairedPeerStore(file).get("phone-abc"))
        } finally {
            file.delete()
            dir.delete()
        }
    }

    private fun assertThrowsSecurity(block: () -> Unit) {
        var threw = false
        try {
            block()
        } catch (e: SecurityException) {
            threw = true
        }
        assertTrue("Expected SecurityException to be thrown", threw)
    }
}
