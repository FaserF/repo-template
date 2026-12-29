// SPDX-License-Identifier: MIT
package de.faserf.configbackup

import org.json.JSONObject
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Full-payload AES-256-GCM envelope encrypting an entire `LauncherConfigDocument`
 * (including all client secrets). Wire-compatible with Web Crypto `clientBackupCrypto.ts`.
 */
data class EncryptedBackupEnvelope(
    val format: String = FORMAT_ENCRYPTED_V1,
    val schemaVersion: Int = SCHEMA_VERSION_V1,
    val encrypted: Boolean = true,
    val containsSecrets: Boolean = true,
    val createdAtEpochMs: Long = System.currentTimeMillis(),
    val deviceId: String = "default",
    val platform: String = ConfigPlatform.ANDROID_PHONE.wire,
    val alg: String = EncryptedSecretsEnvelope.ALG_AES_GCM,
    val kdf: String = EncryptedSecretsEnvelope.KDF_PBKDF2,
    val iterations: Int = EncryptedSecretsEnvelope.DEFAULT_ITERATIONS,
    val saltB64: String,
    val ivB64: String,
    val ciphertextB64: String,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("format", format)
        .put("schemaVersion", schemaVersion)
        .put("encrypted", encrypted)
        .put("containsSecrets", containsSecrets)
        .put("createdAtEpochMs", createdAtEpochMs)
        .put("deviceId", deviceId)
        .put("platform", platform)
        .put("alg", alg)
        .put("kdf", kdf)
        .put("iterations", iterations)
        .put("saltB64", saltB64)
        .put("ivB64", ivB64)
        .put("ciphertextB64", ciphertextB64)

    companion object {
        const val FORMAT_ENCRYPTED_V1 = "faserf.launcher.config.encrypted"
        const val SCHEMA_VERSION_V1 = 1

        fun fromJson(obj: JSONObject): EncryptedBackupEnvelope {
            val fmt = obj.optString("format")
            require(fmt == FORMAT_ENCRYPTED_V1) { "Unsupported encrypted backup format: $fmt" }
            val schema = obj.optInt("schemaVersion", 0)
            require(schema == SCHEMA_VERSION_V1) { "Unsupported encrypted backup schema version: $schema" }
            val alg = obj.optString("alg")
            val kdf = obj.optString("kdf")
            val iterations = obj.optInt("iterations", 0)
            require(alg == EncryptedSecretsEnvelope.ALG_AES_GCM) { "Unsupported encryption alg: $alg" }
            require(kdf == EncryptedSecretsEnvelope.KDF_PBKDF2) { "Unsupported KDF: $kdf" }
            require(iterations in 100_000..1_000_000) { "Invalid PBKDF2 iterations: $iterations" }
            val salt = obj.optString("saltB64")
            val iv = obj.optString("ivB64")
            val ct = obj.optString("ciphertextB64")
            require(salt.length >= 16 && iv.length >= 12 && ct.length >= 16) {
                "Incomplete encrypted backup envelope"
            }
            return EncryptedBackupEnvelope(
                format = fmt,
                schemaVersion = schema,
                encrypted = obj.optBoolean("encrypted", true),
                containsSecrets = obj.optBoolean("containsSecrets", true),
                createdAtEpochMs = obj.optLong("createdAtEpochMs", 0L),
                deviceId = LauncherConfigCodec.sanitizeDeviceId(obj.optString("deviceId", "default")),
                platform = obj.optString("platform", ConfigPlatform.ANDROID_PHONE.wire),
                alg = alg,
                kdf = kdf,
                iterations = iterations,
                saltB64 = salt,
                ivB64 = iv,
                ciphertextB64 = ct,
            )
        }
    }
}

sealed class DecodedBackupPayload {
    data class Plaintext(val document: LauncherConfigDocument) : DecodedBackupPayload()
    data class Decrypted(
        val document: LauncherConfigDocument,
        val envelope: EncryptedBackupEnvelope,
    ) : DecodedBackupPayload()
    data class LockedEncrypted(val envelope: EncryptedBackupEnvelope) : DecodedBackupPayload()
}

object FullBackupEnvelopeCodec {
    private const val SALT_BYTES = 16
    private const val IV_BYTES = 12
    private const val KEY_BITS = 256
    private const val TAG_BITS = 128
    private const val MIN_PASSPHRASE_LEN = 6

    private val rng = SecureRandom()

    fun encryptDocument(
        doc: LauncherConfigDocument,
        passphrase: String,
        iterations: Int = EncryptedSecretsEnvelope.DEFAULT_ITERATIONS,
    ): EncryptedBackupEnvelope {
        require(passphrase.length >= MIN_PASSPHRASE_LEN) {
            "Passphrase must be at least $MIN_PASSPHRASE_LEN characters"
        }
        require(iterations in 100_000..1_000_000) { "Invalid PBKDF2 iterations: $iterations" }
        val salt = ByteArray(SALT_BYTES).also(rng::nextBytes)
        val iv = ByteArray(IV_BYTES).also(rng::nextBytes)
        val key = deriveKey(passphrase, salt, iterations)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
        val plaintext = LauncherConfigCodec.encode(doc, pretty = false).toByteArray(Charsets.UTF_8)
        val ciphertext = cipher.doFinal(plaintext)
        val enc = Base64.getEncoder()
        val hasSecrets = doc.secrets != null || doc.secretsEnc != null || SecretCrypto.hasRawSecrets(doc.sections)
        return EncryptedBackupEnvelope(
            containsSecrets = hasSecrets,
            createdAtEpochMs = doc.meta.exportedAtEpochMs,
            deviceId = doc.meta.deviceId,
            platform = doc.meta.platform.wire,
            iterations = iterations,
            saltB64 = enc.encodeToString(salt),
            ivB64 = enc.encodeToString(iv),
            ciphertextB64 = enc.encodeToString(ciphertext),
        )
    }

    fun decryptDocument(
        envelope: EncryptedBackupEnvelope,
        passphrase: String,
    ): LauncherConfigDocument {
        require(passphrase.isNotEmpty()) { "Passphrase is required to decrypt backup" }
        val dec = Base64.getDecoder()
        val salt = dec.decode(envelope.saltB64)
        val iv = dec.decode(envelope.ivB64)
        val ct = dec.decode(envelope.ciphertextB64)
        val key = deriveKey(passphrase, salt, envelope.iterations)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
        val plaintext = cipher.doFinal(ct)
        return LauncherConfigCodec.decode(String(plaintext, Charsets.UTF_8))
    }

    fun isEncryptedEnvelope(rawJson: String): Boolean {
        val trimmed = rawJson.trimStart()
        if (!trimmed.startsWith("{")) return false
        return runCatching {
            JSONObject(rawJson).optString("format") == EncryptedBackupEnvelope.FORMAT_ENCRYPTED_V1
        }.getOrDefault(false)
    }

    fun parseEnvelope(rawJson: String): EncryptedBackupEnvelope =
        EncryptedBackupEnvelope.fromJson(JSONObject(rawJson))

    fun decodeAny(rawJson: String, passphrase: String? = null): DecodedBackupPayload {
        if (isEncryptedEnvelope(rawJson)) {
            val env = parseEnvelope(rawJson)
            if (passphrase.isNullOrBlank()) {
                return DecodedBackupPayload.LockedEncrypted(env)
            }
            return DecodedBackupPayload.Decrypted(decryptDocument(env, passphrase), env)
        }
        return DecodedBackupPayload.Plaintext(LauncherConfigCodec.decode(rawJson))
    }

    private fun deriveKey(passphrase: String, salt: ByteArray, iterations: Int): SecretKeySpec {
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val spec = PBEKeySpec(passphrase.toCharArray(), salt, iterations, KEY_BITS)
        return try {
            SecretKeySpec(factory.generateSecret(spec).encoded, "AES")
        } finally {
            spec.clearPassword()
        }
    }
}
