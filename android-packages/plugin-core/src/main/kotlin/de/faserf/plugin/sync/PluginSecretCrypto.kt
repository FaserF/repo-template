// SPDX-License-Identifier: MIT
package de.faserf.plugin.sync

import org.json.JSONObject
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Versioned AES-256-GCM encrypted plugin secret payload for zero-knowledge fleet sync.
 */
data class EncryptedSecretBlob(
    val version: Int = ENVELOPE_VERSION,
    val ivBase64: String,
    val ciphertextBase64: String,
) {
    fun toCompactString(): String = "v$version:$ivBase64:$ciphertextBase64"

    companion object {
        const val ENVELOPE_VERSION = 1

        fun fromCompactString(raw: String): EncryptedSecretBlob {
            val parts = raw.trim().split(":")
            require(parts.size == 3 && parts[0].startsWith("v")) {
                "Invalid encrypted secret blob format"
            }
            val version = parts[0].removePrefix("v").toIntOrNull()
                ?: throw IllegalArgumentException("Invalid envelope version in secret blob")
            require(version == ENVELOPE_VERSION) { "Unsupported secret blob version: $version" }
            return EncryptedSecretBlob(
                version = version,
                ivBase64 = parts[1],
                ciphertextBase64 = parts[2],
            )
        }
    }
}

/**
 * End-to-end encryption helper for synced plugin secrets.
 * Key derivation: `HKDF-SHA256(ikm = launcherLoginToken, salt = "faserf-plugin-secrets-v1", info = slug)`.
 * Cipher: `AES/GCM/NoPadding` with a 12-byte random IV and 128-bit authentication tag.
 */
object PluginSecretCrypto {
    private const val SALT = "faserf-plugin-secrets-v1"
    private const val HMAC_ALGO = "HmacSHA256"
    private const val KEY_LENGTH_BYTES = 32
    private const val GCM_IV_BYTES = 12
    private const val GCM_TAG_BITS = 128
    private val secureRandom = SecureRandom()

    /**
     * Derives a 256-bit AES key scoped to a single plugin [slug] via RFC 5869 HKDF-SHA256.
     */
    fun deriveKey(launcherLoginToken: String, slug: String): ByteArray {
        val ikm = launcherLoginToken.trim()
        val cleanSlug = slug.trim()
        require(ikm.isNotEmpty()) { "launcherLoginToken must not be blank" }
        require(cleanSlug.isNotEmpty()) { "slug must not be blank" }
        return hkdfSha256(
            ikm = ikm.toByteArray(Charsets.UTF_8),
            salt = SALT.toByteArray(Charsets.UTF_8),
            info = cleanSlug.toByteArray(Charsets.UTF_8),
            outputLength = KEY_LENGTH_BYTES,
        )
    }

    /**
     * Encrypts [secrets] into an authenticated AES-256-GCM envelope bound to [slug] via AAD.
     */
    fun encrypt(
        launcherLoginToken: String,
        slug: String,
        secrets: Map<String, String>,
    ): EncryptedSecretBlob {
        val keyBytes = deriveKey(launcherLoginToken, slug)
        val iv = ByteArray(GCM_IV_BYTES).also { secureRandom.nextBytes(it) }
        val payloadJson = JSONObject().apply {
            secrets.forEach { (k, v) -> put(k, v) }
        }.toString().toByteArray(Charsets.UTF_8)

        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
        cipher.updateAAD(slug.trim().toByteArray(Charsets.UTF_8))
        val ciphertext = cipher.doFinal(payloadJson)

        val encoder = Base64.getEncoder()
        return EncryptedSecretBlob(
            version = EncryptedSecretBlob.ENVELOPE_VERSION,
            ivBase64 = encoder.encodeToString(iv),
            ciphertextBase64 = encoder.encodeToString(ciphertext),
        )
    }

    /**
     * Decrypts and verifies [blob] using [launcherLoginToken] and [slug].
     * Throws `AEADBadTagException` if ciphertext, IV, token, or slug was tampered with.
     */
    fun decrypt(
        launcherLoginToken: String,
        slug: String,
        blob: EncryptedSecretBlob,
    ): Map<String, String> {
        require(blob.version == EncryptedSecretBlob.ENVELOPE_VERSION) {
            "Unsupported secret blob version: ${blob.version}"
        }
        val keyBytes = deriveKey(launcherLoginToken, slug)
        val decoder = Base64.getDecoder()
        val iv = decoder.decode(blob.ivBase64)
        require(iv.size == GCM_IV_BYTES) { "Invalid GCM IV length: ${iv.size}" }
        val ciphertext = decoder.decode(blob.ciphertextBase64)

        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
        cipher.updateAAD(slug.trim().toByteArray(Charsets.UTF_8))
        val plaintext = cipher.doFinal(ciphertext)

        val obj = JSONObject(String(plaintext, Charsets.UTF_8))
        return buildMap {
            for (key in obj.keys()) {
                put(key, obj.optString(key, ""))
            }
        }
    }

    /** Convenience helper encrypting directly to compact `v1:<iv>:<ct>` string format. */
    fun encryptCompact(launcherLoginToken: String, slug: String, secrets: Map<String, String>): String =
        encrypt(launcherLoginToken, slug, secrets).toCompactString()

    /** Convenience helper decrypting from compact `v1:<iv>:<ct>` string format. */
    fun decryptCompact(launcherLoginToken: String, slug: String, compactBlob: String): Map<String, String> =
        decrypt(launcherLoginToken, slug, EncryptedSecretBlob.fromCompactString(compactBlob))

    internal fun hkdfSha256(
        ikm: ByteArray,
        salt: ByteArray,
        info: ByteArray,
        outputLength: Int,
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
