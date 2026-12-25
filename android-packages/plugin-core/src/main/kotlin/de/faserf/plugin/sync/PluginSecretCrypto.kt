// SPDX-License-Identifier: MIT
package de.faserf.plugin.sync

import de.faserf.network.AeadEnvelope
import de.faserf.network.AeadEnvelopeCrypto
import org.json.JSONObject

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
 * End-to-end encryption helper for synced plugin secrets, backed by [AeadEnvelopeCrypto].
 * Key derivation: `HKDF-SHA256(ikm = launcherLoginToken, salt = "faserf-plugin-secrets-v1", info = slug)`.
 * Cipher: `AES/GCM/NoPadding` with a 12-byte random IV and 128-bit authentication tag.
 */
object PluginSecretCrypto {
    private const val SALT = "faserf-plugin-secrets-v1"

    /** Derives a 256-bit AES key scoped to a single plugin [slug] via RFC 5869 HKDF-SHA256. */
    fun deriveKey(launcherLoginToken: String, slug: String): ByteArray {
        val ikm = launcherLoginToken.trim()
        val cleanSlug = slug.trim()
        require(ikm.isNotEmpty()) { "launcherLoginToken must not be blank" }
        require(cleanSlug.isNotEmpty()) { "slug must not be blank" }
        return hkdfSha256(
            ikm = ikm.toByteArray(Charsets.UTF_8),
            salt = SALT.toByteArray(Charsets.UTF_8),
            info = cleanSlug.toByteArray(Charsets.UTF_8),
            outputLength = AeadEnvelopeCrypto.KEY_LENGTH_BYTES,
        )
    }

    /** Encrypts [secrets] into an authenticated AES-256-GCM envelope bound to [slug] via AAD. */
    fun encrypt(
        launcherLoginToken: String,
        slug: String,
        secrets: Map<String, String>,
    ): EncryptedSecretBlob {
        val keyBytes = deriveKey(launcherLoginToken, slug)
        val payloadJson = JSONObject().apply {
            secrets.forEach { (k, v) -> put(k, v) }
        }.toString().toByteArray(Charsets.UTF_8)
        val envelope = AeadEnvelopeCrypto.encrypt(
            keyBytes = keyBytes,
            plaintext = payloadJson,
            aad = slug.trim().toByteArray(Charsets.UTF_8),
        )
        return EncryptedSecretBlob(
            version = EncryptedSecretBlob.ENVELOPE_VERSION,
            ivBase64 = envelope.ivBase64,
            ciphertextBase64 = envelope.ciphertextBase64,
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
        val plaintext = AeadEnvelopeCrypto.decrypt(
            keyBytes = keyBytes,
            envelope = AeadEnvelope(ivBase64 = blob.ivBase64, ciphertextBase64 = blob.ciphertextBase64),
            aad = slug.trim().toByteArray(Charsets.UTF_8),
        )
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
    ): ByteArray = AeadEnvelopeCrypto.hkdfSha256(ikm, salt, info, outputLength)
}
