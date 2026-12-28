// SPDX-License-Identifier: MIT
package de.faserf.phonelink

import java.security.MessageDigest
import java.security.SecureRandom
import org.json.JSONArray
import org.json.JSONObject

/** Capabilities exposed by a paired Phone Link endpoint. */
enum class PhoneLinkCapability(val wire: String) {
    NOTIFICATIONS("notifications"),
    CLIPBOARD("clipboard"),
    BATTERY("battery"),
    FIND_DEVICE("find_device"),
    SCREEN_STREAM("screen_stream"),
    FILES("files"),
    MEDIA("media"),
    TELEPHONY("telephony"),
    ACCESSIBILITY("accessibility"),
    ;

    companion object {
        fun fromWire(raw: String): PhoneLinkCapability? =
            entries.firstOrNull { it.wire.equals(raw.trim(), ignoreCase = true) }
    }
}

data class PhoneLinkEvent(
    val type: String,
    val data: JSONObject,
    val timestampMs: Long = System.currentTimeMillis(),
) {
    fun toJson(): JSONObject = JSONObject()
        .put("type", type)
        .put("data", data)
        .put("timestamp_ms", timestampMs)
}

data class PhoneLinkStatus(
    val hubConnected: Boolean = false,
    val lanServerPort: Int = 0,
    val lanClientCount: Int = 0,
    val streamingActive: Boolean = false,
    val streamMode: String = "idle",
    val pairingPin: String = "",
    val lastMode: String = "standby",
) {
    fun toJson(): JSONObject = JSONObject()
        .put("hub_connected", hubConnected)
        .put("lan_server_port", lanServerPort)
        .put("lan_client_count", lanClientCount)
        .put("streaming_active", streamingActive)
        .put("stream_mode", streamMode)
        .put("pairing_active", pairingPin.isNotEmpty())
        .put("last_mode", lastMode)
}

data class PhoneLinkRpcRequest(
    val id: String,
    val method: String,
    val params: JSONObject = JSONObject(),
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("method", method)
        .put("params", params)

    companion object {
        fun fromJson(json: JSONObject): PhoneLinkRpcRequest = PhoneLinkRpcRequest(
            id = json.optString("id"),
            method = json.optString("method").trim(),
            params = json.optJSONObject("params") ?: JSONObject(),
        )
    }
}

data class PhoneLinkRpcResponse(
    val id: String,
    val ok: Boolean,
    val result: JSONObject = JSONObject(),
    val error: String? = null,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("ok", ok)
        .put("result", result)
        .apply { if (!error.isNullOrBlank()) put("error", error) }

    companion object {
        fun fromJson(json: JSONObject): PhoneLinkRpcResponse = PhoneLinkRpcResponse(
            id = json.optString("id"),
            ok = json.optBoolean("ok", false),
            result = json.optJSONObject("result") ?: JSONObject(),
            error = json.optString("error").takeIf { it.isNotBlank() },
        )
    }
}

data class PhoneLinkPairingToken(
    val tokenHashSha256: String,
    val issuedAtMs: Long,
    val label: String = "",
)

/**
 * Pure-JVM protocol helpers for Phone Link pairing tokens, PIN rotation,
 * and canonical RPC method validation.
 */
object PhoneLinkProtocol {
    const val PAIRING_WINDOW_TTL_MS: Long = 10 * 60 * 1000L
    const val MAX_FAILED_PAIRING_ATTEMPTS: Int = 5
    const val PAIRING_LOCKOUT_MS: Long = 5 * 60 * 1000L

    val REGISTERED_METHODS: Set<String> = setOf(
        "device.status",
        "device.ring",
        "device.locate",
        "device.flashlight",
        "clipboard.get",
        "clipboard.set",
        "notifications.list",
        "notifications.dismiss",
        "notifications.reply",
        "media.control",
        "files.list",
        "screen.start",
        "screen.stop",
    )

    fun normalizeHubUrl(raw: String): String = raw.trim().trimEnd('/')

    fun sha256Hex(input: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(input.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    fun verifyToken(candidateToken: String, storedSha256Hashes: Set<String>): Boolean {
        if (candidateToken.isBlank() || storedSha256Hashes.isEmpty()) return false
        val targetBytes = sha256Hex(candidateToken).toByteArray(Charsets.UTF_8)
        return storedSha256Hashes.any { stored ->
            MessageDigest.isEqual(stored.toByteArray(Charsets.UTF_8), targetBytes)
        }
    }

    fun generatePairingPin(random: SecureRandom = SecureRandom()): String =
        (100000 + random.nextInt(900000)).toString()

    fun generateAuthToken(random: SecureRandom = SecureRandom(), bytes: Int = 24): String {
        val buf = ByteArray(bytes)
        random.nextBytes(buf)
        return buf.joinToString("") { "%02x".format(it) }
    }

    fun isMethodAllowed(method: String): Boolean = method.trim() in REGISTERED_METHODS

    fun capabilitiesJson(caps: Set<PhoneLinkCapability>): JSONArray =
        JSONArray().apply { caps.forEach { put(it.wire) } }
}
