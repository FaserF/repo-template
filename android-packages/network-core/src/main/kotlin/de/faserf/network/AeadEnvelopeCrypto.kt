// SPDX-License-Identifier: MIT
package de.faserf.network

import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Pure-JVM AES-256-GCM envelope ciphertext payload (12-byte IV, 128-bit authentication tag).
 */
data class AeadEnvelope(
    val ivBase64: String,
    val ciphertextBase64: String,
    val algorithm: String = AeadEnvelopeCrypto.ALGORITHM,
)

/**
 * Shared pure-JVM AEAD (`AES/GCM/NoPadding`) encryption and RFC 5869 `HKDF-SHA256` key derivation
 * helper reused across plugin secret sync and fleet routine sync codecs.
 */
object AeadEnvelopeCrypto {
    const val ALGORITHM = "AES-256-GCM"
    private const val CIPHER_TRANSFORM = "AES/GCM/NoPadding"
    private const val HMAC_ALGO = "HmacSHA256"
    const val KEY_LENGTH_BYTES = 32
    const val GCM_IV_BYTES = 12
    const val GCM_TAG_BITS = 128
    private val secureRandom = SecureRandom()

    /** Encrypts [plaintext] with [keyBytes] (16/24/32 bytes) and optional [aad]. */
    fun encrypt(
        keyBytes: ByteArray,
        plaintext: ByteArray,
        aad: ByteArray? = null,
    ): AeadEnvelope {
        require(keyBytes.size == KEY_LENGTH_BYTES) { "Expected $KEY_LENGTH_BYTES-byte AES-256 key, got ${keyBytes.size}" }
        val iv = ByteArray(GCM_IV_BYTES).also { secureRandom.nextBytes(it) }
        val cipher = Cipher.getInstance(CIPHER_TRANSFORM)
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
        if (aad != null && aad.isNotEmpty()) cipher.updateAAD(aad)
        val ciphertext = cipher.doFinal(plaintext)
        val encoder = Base64.getEncoder()
        return AeadEnvelope(
            ivBase64 = encoder.encodeToString(iv),
            ciphertextBase64 = encoder.encodeToString(ciphertext),
            algorithm = ALGORITHM,
        )
    }

    /** Decrypts and authenticates [envelope] with [keyBytes] and optional [aad]. */
    fun decrypt(
        keyBytes: ByteArray,
        envelope: AeadEnvelope,
        aad: ByteArray? = null,
    ): ByteArray {
        require(keyBytes.size == KEY_LENGTH_BYTES) { "Expected $KEY_LENGTH_BYTES-byte AES-256 key, got ${keyBytes.size}" }
        val decoder = Base64.getDecoder()
        val iv = decoder.decode(envelope.ivBase64)
        require(iv.size == GCM_IV_BYTES) { "Invalid GCM IV length: ${iv.size}" }
        val ciphertext = decoder.decode(envelope.ciphertextBase64)
        val cipher = Cipher.getInstance(CIPHER_TRANSFORM)
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
        if (aad != null && aad.isNotEmpty()) cipher.updateAAD(aad)
        return cipher.doFinal(ciphertext)
    }

    /** Derives [outputLength] bytes using RFC 5869 HKDF-SHA256. */
    fun hkdfSha256(
        ikm: ByteArray,
        salt: ByteArray,
        info: ByteArray,
        outputLength: Int = KEY_LENGTH_BYTES,
    ): ByteArray {
        val prk = hmacSha256(salt, ikm)
        val okm = ByteArray(outputLength)
        var t = ByteArray(0)
        var offset = 0
        var counter: Byte = 1
        while (offset < outputLength) {
            val mac = Mac.getInstance(HMAC_ALGO)
            mac.init(SecretKeySpec(prk, HMAC_ALGO))
            mac.update(t)
            mac.update(info)
            mac.update(counter)
            t = mac.doFinal()
            val copyLen = minOf(t.size, outputLength - offset)
            System.arraycopy(t, 0, okm, offset, copyLen)
            offset += copyLen
            counter = (counter + 1).toByte()
        }
        return okm
    }

    private fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray {
        val mac = Mac.getInstance(HMAC_ALGO)
        mac.init(SecretKeySpec(key, HMAC_ALGO))
        return mac.doFinal(data)
    }
}
