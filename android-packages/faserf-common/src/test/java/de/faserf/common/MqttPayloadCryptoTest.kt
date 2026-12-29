// SPDX-License-Identifier: MIT
package de.faserf.common

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class MqttPayloadCryptoTest {
    private val token = "hub-test-token-12345"
    private val topic = "cevlon/device/phone1/link/rpc_req"
    private val nowMs = 1_700_000_000_000L

    @Test
    fun encryptAndDecryptRoundTripMatchesTopicAndTimestamp() {
        val plaintext = """{"method":"battery","id":"r1"}"""
        val env = MqttPayloadCrypto.encryptEnvelope(token, topic, plaintext, nowMs = nowMs)
        assertTrue(MqttPayloadCrypto.isEncryptedEnvelope(env))
        val parsed = JSONObject(env)
        assertEquals(1, parsed.getInt("v"))
        assertEquals("AES-256-GCM", parsed.getString("alg"))
        assertEquals(nowMs, parsed.getLong("ts"))

        val dec = MqttPayloadCrypto.decryptEnvelope(token, topic, env, nowMs = nowMs + 10_000L)
        assertNotNull(dec)
        assertEquals(plaintext, dec)
    }

    @Test
    fun decryptRejectsWrongTopicAad() {
        val env = MqttPayloadCrypto.encryptEnvelope(token, topic, """{"ok":true}""", nowMs = nowMs)
        val dec = MqttPayloadCrypto.decryptEnvelope(token, "cevlon/device/phone2/link/rpc_req", env, nowMs = nowMs)
        assertNull(dec)
    }

    @Test
    fun decryptRejectsWrongToken() {
        val env = MqttPayloadCrypto.encryptEnvelope(token, topic, """{"ok":true}""", nowMs = nowMs)
        assertNull(MqttPayloadCrypto.decryptEnvelope("wrong-token", topic, env, nowMs = nowMs))
    }

    @Test
    fun decryptRejectsReplaySkewBeyondWindow() {
        val env = MqttPayloadCrypto.encryptEnvelope(token, topic, """{"ok":true}""", nowMs = nowMs)
        assertNull(MqttPayloadCrypto.decryptEnvelope(token, topic, env, nowMs = nowMs + 301_000L))
        assertNull(MqttPayloadCrypto.decryptEnvelope(token, topic, env, nowMs = nowMs - 301_000L))
    }

    @Test
    fun decryptRejectsTamperedCiphertext() {
        val env = JSONObject(MqttPayloadCrypto.encryptEnvelope(token, topic, """{"ok":true}""", nowMs = nowMs))
        val ctBytes = Base64.getDecoder().decode(env.getString("ct"))
        ctBytes[0] = (ctBytes[0].toInt() xor 0xFF).toByte()
        env.put("ct", Base64.getEncoder().encodeToString(ctBytes))
        assertNull(MqttPayloadCrypto.decryptEnvelope(token, topic, env.toString(), nowMs = nowMs))
    }

    @Test
    fun hkdfVectorIsDeterministic() {
        val key = MqttPayloadCrypto.deriveKey("test-token", "cevlon/device/dev1/clipboard")
        assertEquals(32, key.size)
        val hex = key.joinToString("") { "%02x".format(it) }
        val key2 = MqttPayloadCrypto.deriveKey("test-token", "cevlon/device/dev1/clipboard")
        assertEquals(hex, key2.joinToString("") { "%02x".format(it) })
        assertFalse(MqttPayloadCrypto.isEncryptedEnvelope("""{"plain":true}"""))
    }
}
