// SPDX-License-Identifier: MIT
package de.faserf.automation

import org.json.JSONArray
import org.json.JSONObject
import java.nio.charset.StandardCharsets

/** Ciphertext container produced by caller-supplied AEAD encryption (e.g. AES-256-GCM). */
data class EncryptedRoutinePayload(
    val ciphertextBase64: String,
    val nonceBase64: String,
    val algorithm: String = RoutineFleetSyncCodec.DEFAULT_ENCRYPTION_ALG,
)

/**
 * Signed/encrypted Fleet Routine Sync envelope carrying routine definitions, monotonic
 * revision, origin device identifier, and sync timestamp.
 */
data class RoutineFleetSyncEnvelope(
    val schemaVersion: Int = RoutineFleetSyncCodec.SCHEMA_VERSION,
    val revision: Long,
    val originDevice: String,
    val timestampMs: Long,
    val rules: List<AutomationRule> = emptyList(),
    val encryptedPayload: EncryptedRoutinePayload? = null,
    val keyId: String = "",
)

/**
 * JSON envelope codec for plaintext and end-to-end encrypted Fleet Routine Sync across
 * Phone, TV, Home Assistant, and Hermes nodes. Pure-JVM with zero Android dependencies.
 */
object RoutineFleetSyncCodec {
    const val SCHEMA_VERSION = 1
    const val DEFAULT_ENCRYPTION_ALG = "AES-256-GCM"

    fun encodeEnvelope(envelope: RoutineFleetSyncEnvelope): String {
        require(envelope.revision >= 0L) { "revision must be >= 0" }
        require(envelope.originDevice.isNotBlank()) { "originDevice must not be blank" }
        require(envelope.timestampMs > 0L) { "timestampMs must be > 0" }

        val obj = JSONObject()
            .put("schema_version", envelope.schemaVersion)
            .put("revision", envelope.revision)
            .put("origin_device", envelope.originDevice.trim())
            .put("timestamp_ms", envelope.timestampMs)

        if (envelope.keyId.isNotBlank()) {
            obj.put("key_id", envelope.keyId.trim())
        }
        val enc = envelope.encryptedPayload
        if (enc != null) {
            obj.put("encrypted", true)
            obj.put(
                "cipher",
                JSONObject()
                    .put("alg", enc.algorithm.ifBlank { DEFAULT_ENCRYPTION_ALG })
                    .put("nonce", enc.nonceBase64)
                    .put("ciphertext", enc.ciphertextBase64),
            )
        } else {
            obj.put("encrypted", false)
            obj.put("rules", JSONArray(AutomationRuleCodec.encodeRules(envelope.rules)))
        }
        return obj.toString()
    }

    fun decodeEnvelope(rawJson: String): Result<RoutineFleetSyncEnvelope> = runCatching {
        require(rawJson.isNotBlank()) { "Envelope JSON is blank" }
        val obj = JSONObject(rawJson)
        val version = obj.optInt("schema_version", 0)
        require(version >= 1) { "Unsupported schema_version: $version" }
        val revision = obj.optLong("revision", -1L)
        require(revision >= 0L) { "Invalid revision: $revision" }
        val originDevice = obj.optString("origin_device").trim()
        require(originDevice.isNotEmpty()) { "Missing origin_device" }
        val timestampMs = obj.optLong("timestamp_ms", 0L)
        require(timestampMs > 0L) { "Invalid timestamp_ms: $timestampMs" }

        val keyId = obj.optString("key_id").trim()
        val encrypted = obj.optBoolean("encrypted", false)
        if (encrypted) {
            val cipherObj = obj.optJSONObject("cipher") ?: error("Missing cipher object in encrypted envelope")
            val alg = cipherObj.optString("alg", DEFAULT_ENCRYPTION_ALG).trim()
            val nonce = cipherObj.optString("nonce").trim()
            val ciphertext = cipherObj.optString("ciphertext").trim()
            require(nonce.isNotEmpty() && ciphertext.isNotEmpty()) { "Encrypted envelope missing nonce or ciphertext" }
            RoutineFleetSyncEnvelope(
                schemaVersion = version,
                revision = revision,
                originDevice = originDevice,
                timestampMs = timestampMs,
                rules = emptyList(),
                encryptedPayload = EncryptedRoutinePayload(
                    ciphertextBase64 = ciphertext,
                    nonceBase64 = nonce,
                    algorithm = alg,
                ),
                keyId = keyId,
            )
        } else {
            val rulesRaw = obj.optJSONArray("rules")?.toString().orEmpty()
            val rules = if (rulesRaw.isBlank()) emptyList() else AutomationRuleCodec.decodeRules(rulesRaw)
            RoutineFleetSyncEnvelope(
                schemaVersion = version,
                revision = revision,
                originDevice = originDevice,
                timestampMs = timestampMs,
                rules = rules,
                encryptedPayload = null,
                keyId = keyId,
            )
        }
    }

    /**
     * Serializes [rules] as UTF-8 JSON, encrypts them with caller-supplied [encryptor],
     * and wraps them in a versioned Fleet Routine Sync envelope.
     */
    fun encodeEncryptedEnvelope(
        revision: Long,
        originDevice: String,
        timestampMs: Long,
        rules: List<AutomationRule>,
        keyId: String = "",
        encryptor: (plaintextUtf8: ByteArray) -> EncryptedRoutinePayload,
    ): String {
        val plaintext = AutomationRuleCodec.encodeRules(rules).toByteArray(StandardCharsets.UTF_8)
        val encrypted = encryptor(plaintext)
        return encodeEnvelope(
            RoutineFleetSyncEnvelope(
                schemaVersion = SCHEMA_VERSION,
                revision = revision,
                originDevice = originDevice,
                timestampMs = timestampMs,
                rules = emptyList(),
                encryptedPayload = encrypted,
                keyId = keyId,
            ),
        )
    }

    /**
     * Decodes a Fleet Routine Sync envelope and decrypts its rules payload using [decryptor].
     * If the envelope is unencrypted, returns its rules directly.
     */
    fun decodeEncryptedEnvelope(
        rawJson: String,
        decryptor: (payload: EncryptedRoutinePayload, keyId: String) -> ByteArray,
    ): Result<RoutineFleetSyncEnvelope> = decodeEnvelope(rawJson).mapCatching { envelope ->
        val encrypted = envelope.encryptedPayload ?: return@mapCatching envelope
        val plainBytes = decryptor(encrypted, envelope.keyId)
        val plainJson = String(plainBytes, StandardCharsets.UTF_8)
        val decodedRules = AutomationRuleCodec.decodeRules(plainJson)
        envelope.copy(rules = decodedRules)
    }
}
