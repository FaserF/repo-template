// SPDX-License-Identifier: MIT
package de.faserf.common

import org.json.JSONObject
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.math.abs

/**
 * Pure-JVM AES-256-GCM + RFC 5869 HKDF-SHA256 payload codec for sensitive MQTT topics
 * (Phone Link RPC/events, Handoff, Clipboard, per-device Hermes alerts/commands).
 * Wire envelope matches `server/common/mqtt_crypto.py` byte-for-byte.
 */
object MqttPayloadCrypto {
    const val ALGORITHM = "AES-256-GCM"
    const val ENVELOPE_VERSION = 1
    const val HKDF_SALT = "cevlon-mqtt-aead-v1"
    const val DEFAULT_MAX_SKEW_MS = 300_000L

    private const val CIPHER_TRANSFORM = "AES/GCM/NoPadding"
    private const val HMAC_ALGO = "HmacSHA256"
    private const val KEY_LENGTH_BYTES = 32
    private const val GCM_IV_BYTES = 12
    private const val GCM_TAG_BITS = 128
    private val secureRandom = SecureRandom()

    /** Derives a 256-bit AES key scoped to [topic] via RFC 5869 HKDF-SHA256. */
    fun deriveKey(token: String, topic: String): ByteArray {
        require(token.isNotBlank()) { "MQTT encryption token must not be blank" }
        require(topic.isNotBlank()) { "MQTT topic must not be blank" }
        return hkdfSha256(
            ikm = token.toByteArray(Charsets.UTF_8),
            salt = HKDF_SALT.toByteArray(Charsets.UTF_8),
            info = topic.toByteArray(Charsets.UTF_8),
            outputLength = KEY_LENGTH_BYTES,
        )
    }

    /** Encrypts [plaintextJson] bound to [topic] as AAD with timestamp replay metadata. */
    fun encryptEnvelope(
        token: String,
        topic: String,
        plaintextJson: String,
        nowMs: Long = System.currentTimeMillis(),
    ): String {
        val key = deriveKey(token, topic)
        val iv = ByteArray(GCM_IV_BYTES).also { secureRandom.nextBytes(it) }
        val cipher = Cipher.getInstance(CIPHER_TRANSFORM)
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
        cipher.updateAAD(topic.toByteArray(Charsets.UTF_8))
        val ct = cipher.doFinal(plaintextJson.toByteArray(Charsets.UTF_8))
        val enc = Base64.getEncoder()
        return JSONObject()
            .put("v", ENVELOPE_VERSION)
            .put("alg", ALGORITHM)
            .put("iv", enc.encodeToString(iv))
            .put("ct", enc.encodeToString(ct))
            .put("ts", nowMs)
            .toString()
    }

    /**
     * Decrypts and verifies [envelopeJson] bound to [topic] as AAD.
     * Returns `null` on invalid format, authentication failure, wrong topic, or replay skew.
     */
    fun decryptEnvelope(
        token: String,
        topic: String,
        envelopeJson: String,
        nowMs: Long = System.currentTimeMillis(),
        maxSkewMs: Long = DEFAULT_MAX_SKEW_MS,
    ): String? {
        if (token.isBlank() || topic.isBlank()) return null
        return runCatching {
            val obj = JSONObject(envelopeJson)
            if (obj.optInt("v", -1) != ENVELOPE_VERSION) return null
            if (obj.optString("alg") != ALGORITHM) return null
            val ts = obj.optLong("ts", 0L)
            if (ts <= 0L || abs(nowMs - ts) > maxSkewMs) return null
            val dec = Base64.getDecoder()
            val iv = dec.decode(obj.getString("iv"))
            if (iv.size != GCM_IV_BYTES) return null
            val ct = dec.decode(obj.getString("ct"))
            val key = deriveKey(token, topic)
            val cipher = Cipher.getInstance(CIPHER_TRANSFORM)
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
            cipher.updateAAD(topic.toByteArray(Charsets.UTF_8))
            String(cipher.doFinal(ct), Charsets.UTF_8)
        }.getOrNull()
    }

    fun isEncryptedEnvelope(payload: String): Boolean {
        val trimmed = payload.trim()
        if (!trimmed.startsWith("{")) return false
        return runCatching {
            val obj = JSONObject(trimmed)
            obj.optInt("v", -1) == ENVELOPE_VERSION &&
                obj.optString("alg") == ALGORITHM &&
                obj.has("iv") &&
                obj.has("ct")
        }.getOrDefault(false)
    }

    internal fun hkdfSha256(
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
