package de.faserf.cast.protocol

import de.faserf.cast.model.optStringOrNull
import org.json.JSONArray
import org.json.JSONObject

/** Control-plane JSON handshake messages exchanged before switching to AES-256-GCM binary framing. */
sealed interface CastHandshakeMessage {
    data class Hello(
        val peerId: String,
        val peerName: String,
        val protocolVersion: Int = CastProtocol.PROTOCOL_VERSION,
        val curve: String = "secp256r1",
        val clientNonce: String,
        val supportsPairing: Boolean = true,
        val hubFingerprint: String? = null,
    ) : CastHandshakeMessage

    data class Auth(
        val peerId: String,
        val nonce: String,
        val proof: String,
        val ephemeralPublicKey: String,
    ) : CastHandshakeMessage

    data class Unknown(
        val receiverId: String,
        val receiverName: String,
        val serverNonce: String,
        val reason: String = "not_paired",
    ) : CastHandshakeMessage

    data class Pair(
        val peerId: String,
        val peerName: String,
        val commitment: String,
        val curve: String = "secp256r1",
    ) : CastHandshakeMessage

    data class PairKey(
        val receiverId: String,
        val receiverName: String,
        val receiverPublicKey: String,
        val receiverNonce: String,
    ) : CastHandshakeMessage

    data class PairReveal(
        val senderPublicKey: String,
        val senderNonce: String,
        val verificationCode: String,
    ) : CastHandshakeMessage

    data class Refused(
        val reason: String,
    ) : CastHandshakeMessage

    data class Welcome(
        val receiverId: String,
        val receiverName: String,
        val protocolVersion: Int = CastProtocol.PROTOCOL_VERSION,
        val capabilities: Set<String> = emptySet(),
    ) : CastHandshakeMessage
}

/** JSON encoder/decoder for [CastHandshakeMessage] text frames. */
object CastHandshakeCodec {
    fun encode(message: CastHandshakeMessage): String {
        val json = when (message) {
            is CastHandshakeMessage.Hello -> JSONObject()
                .put("type", "hello")
                .put("peerId", message.peerId)
                .put("peerName", message.peerName)
                .put("protocolVersion", message.protocolVersion)
                .put("curve", message.curve)
                .put("clientNonce", message.clientNonce)
                .put("supportsPairing", message.supportsPairing)
                .apply { message.hubFingerprint?.let { put("hubFingerprint", it) } }
            is CastHandshakeMessage.Auth -> JSONObject()
                .put("type", "auth")
                .put("peerId", message.peerId)
                .put("nonce", message.nonce)
                .put("proof", message.proof)
                .put("ephemeralPublicKey", message.ephemeralPublicKey)
            is CastHandshakeMessage.Unknown -> JSONObject()
                .put("type", "unknown")
                .put("receiverId", message.receiverId)
                .put("receiverName", message.receiverName)
                .put("serverNonce", message.serverNonce)
                .put("reason", message.reason)
            is CastHandshakeMessage.Pair -> JSONObject()
                .put("type", "pair")
                .put("peerId", message.peerId)
                .put("peerName", message.peerName)
                .put("commitment", message.commitment)
                .put("curve", message.curve)
            is CastHandshakeMessage.PairKey -> JSONObject()
                .put("type", "pair_key")
                .put("receiverId", message.receiverId)
                .put("receiverName", message.receiverName)
                .put("receiverPublicKey", message.receiverPublicKey)
                .put("receiverNonce", message.receiverNonce)
            is CastHandshakeMessage.PairReveal -> JSONObject()
                .put("type", "pair_reveal")
                .put("senderPublicKey", message.senderPublicKey)
                .put("senderNonce", message.senderNonce)
                .put("verificationCode", message.verificationCode)
            is CastHandshakeMessage.Refused -> JSONObject()
                .put("type", "refused")
                .put("reason", message.reason)
            is CastHandshakeMessage.Welcome -> JSONObject()
                .put("type", "welcome")
                .put("receiverId", message.receiverId)
                .put("receiverName", message.receiverName)
                .put("protocolVersion", message.protocolVersion)
                .put("capabilities", JSONArray(message.capabilities.sorted()))
        }
        return json.toString()
    }

    fun decode(text: String): CastHandshakeMessage {
        val json = JSONObject(text)
        return when (val type = json.getString("type")) {
            "hello" -> CastHandshakeMessage.Hello(
                peerId = json.getString("peerId"),
                peerName = json.optString("peerName", json.getString("peerId")),
                protocolVersion = json.getInt("protocolVersion"),
                curve = json.optString("curve", "secp256r1"),
                clientNonce = json.getString("clientNonce"),
                supportsPairing = json.optBoolean("supportsPairing", true),
                hubFingerprint = json.optStringOrNull("hubFingerprint"),
            )
            "auth" -> CastHandshakeMessage.Auth(
                peerId = json.getString("peerId"),
                nonce = json.getString("nonce"),
                proof = json.getString("proof"),
                ephemeralPublicKey = json.getString("ephemeralPublicKey"),
            )
            "unknown" -> CastHandshakeMessage.Unknown(
                receiverId = json.getString("receiverId"),
                receiverName = json.optString("receiverName", json.getString("receiverId")),
                serverNonce = json.getString("serverNonce"),
                reason = json.optString("reason", "not_paired"),
            )
            "pair" -> CastHandshakeMessage.Pair(
                peerId = json.getString("peerId"),
                peerName = json.optString("peerName", json.getString("peerId")),
                commitment = json.getString("commitment"),
                curve = json.optString("curve", "secp256r1"),
            )
            "pair_key" -> CastHandshakeMessage.PairKey(
                receiverId = json.getString("receiverId"),
                receiverName = json.optString("receiverName", json.getString("receiverId")),
                receiverPublicKey = json.getString("receiverPublicKey"),
                receiverNonce = json.getString("receiverNonce"),
            )
            "pair_reveal" -> CastHandshakeMessage.PairReveal(
                senderPublicKey = json.getString("senderPublicKey"),
                senderNonce = json.getString("senderNonce"),
                verificationCode = json.getString("verificationCode"),
            )
            "refused" -> CastHandshakeMessage.Refused(
                reason = json.optStringOrNull("reason") ?: "refused",
            )
            "welcome" -> {
                val capArray = json.optJSONArray("capabilities")
                val caps = if (capArray == null) emptySet() else buildSet {
                    for (i in 0 until capArray.length()) add(capArray.getString(i))
                }
                CastHandshakeMessage.Welcome(
                    receiverId = json.getString("receiverId"),
                    receiverName = json.optString("receiverName", json.getString("receiverId")),
                    protocolVersion = json.getInt("protocolVersion"),
                    capabilities = caps,
                )
            }
            else -> throw IllegalArgumentException("Unknown CastHandshakeMessage type: $type")
        }
    }
}
