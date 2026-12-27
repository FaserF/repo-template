// SPDX-License-Identifier: MIT
package de.faserf.mesh.couch

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

data class ScopedTokenClaims(
    val roomCode: String,
    val expiresEpochSec: Long,
    val roleScope: String,
    val nonce: String,
    val hmacBase64Url: String,
)

/**
 * Pure-JVM constant-time HMAC-SHA256 signer and verifier for room-scoped guest tokens.
 * Wire format (1:1 parity with Python `faserf_addon_sdk.couch_multiplayer`):
 * `v1.<roomCode>.<expiresEpochSec>.<roleScope>.<nonce>.<hmacBase64Url>`
 */
object ScopedRoomTokenSigner {
    const val ROOM_CODE_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
    const val ROOM_CODE_LENGTH = 5
    private const val HMAC_ALG = "HmacSHA256"
    private const val MIN_SECRET_BYTES = 16
    private val rng = SecureRandom()
    private val b64Encoder = Base64.getUrlEncoder().withoutPadding()
    private val b64Decoder = Base64.getUrlDecoder()

    fun generateRoomCode(): String = buildString(ROOM_CODE_LENGTH) {
        repeat(ROOM_CODE_LENGTH) {
            append(ROOM_CODE_ALPHABET[rng.nextInt(ROOM_CODE_ALPHABET.length)])
        }
    }

    fun generateNonce(bytes: Int = 12): String {
        val buf = ByteArray(bytes.coerceAtLeast(8))
        rng.nextBytes(buf)
        return b64Encoder.encodeToString(buf)
    }

    fun generateSecretKey(bytes: Int = 32): ByteArray {
        val buf = ByteArray(bytes.coerceAtLeast(MIN_SECRET_BYTES))
        rng.nextBytes(buf)
        return buf
    }

    fun sign(
        secretKey: ByteArray,
        roomCode: String,
        expiresEpochSec: Long,
        roleScope: String,
        nonce: String,
    ): String {
        require(secretKey.size >= MIN_SECRET_BYTES) { "secretKey must be at least $MIN_SECRET_BYTES bytes" }
        val cleanRoom = roomCode.trim().uppercase()
        require(cleanRoom.isNotEmpty() && !cleanRoom.contains('.')) { "Invalid roomCode" }
        require(roleScope.isNotBlank() && !roleScope.contains('.')) { "Invalid roleScope" }
        require(nonce.isNotBlank() && !nonce.contains('.')) { "Invalid nonce" }
        val macB64 = computeMacB64(secretKey, "$cleanRoom.$expiresEpochSec.$roleScope.$nonce")
        return "v1.$cleanRoom.$expiresEpochSec.$roleScope.$nonce.$macB64"
    }

    fun verify(
        secretKey: ByteArray,
        token: String,
        expectedRoomCode: String,
        nowEpochSec: Long,
        expectedNonce: String? = null,
    ): ScopedTokenClaims? {
        if (secretKey.size < MIN_SECRET_BYTES || !token.startsWith("v1.")) return null
        val parts = token.substring(3).split('.')
        if (parts.size != 5) return null
        val (roomCode, expiresStr, roleScope, nonce, providedMac) = parts
        val cleanExpected = expectedRoomCode.trim().uppercase()
        if (roomCode != cleanExpected) return null
        val expires = expiresStr.toLongOrNull() ?: return null
        if (expires < nowEpochSec) return null
        if (expectedNonce != null && nonce != expectedNonce) return null
        if (roleScope.isBlank() || nonce.isBlank() || providedMac.isBlank()) return null

        val providedBytes = runCatching { b64Decoder.decode(providedMac) }.getOrNull() ?: return null
        val expectedBytes = computeMacBytes(secretKey, "$roomCode.$expiresStr.$roleScope.$nonce")
        if (!MessageDigest.isEqual(providedBytes, expectedBytes)) return null
        return ScopedTokenClaims(roomCode, expires, roleScope, nonce, providedMac)
    }

    private fun computeMacBytes(secretKey: ByteArray, message: String): ByteArray {
        val mac = Mac.getInstance(HMAC_ALG)
        mac.init(SecretKeySpec(secretKey, HMAC_ALG))
        return mac.doFinal(message.toByteArray(Charsets.UTF_8))
    }

    private fun computeMacB64(secretKey: ByteArray, message: String): String =
        b64Encoder.encodeToString(computeMacBytes(secretKey, message))
}
