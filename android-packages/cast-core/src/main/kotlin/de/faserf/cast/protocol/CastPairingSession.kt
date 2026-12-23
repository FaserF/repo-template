package de.faserf.cast.protocol

import de.faserf.cast.crypto.CastCrypto
import de.faserf.cast.crypto.CastSessionKeys
import java.security.KeyPair
import java.security.MessageDigest

/** Completed ECDH commitment pairing outcome (shared secret + directional session keys + 6-digit SAS code). */
data class CastPairingResult(
    val peerId: String,
    val peerName: String,
    val verificationCode: String,
    val sharedSecret: ByteArray,
    val sessionKeys: CastSessionKeys,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is CastPairingResult) return false
        return peerId == other.peerId &&
            peerName == other.peerName &&
            verificationCode == other.verificationCode &&
            MessageDigest.isEqual(sharedSecret, other.sharedSecret) &&
            sessionKeys == other.sessionKeys
    }

    override fun hashCode(): Int =
        31 * (31 * peerId.hashCode() + verificationCode.hashCode()) + sessionKeys.hashCode()

    override fun toString(): String =
        "CastPairingResult(peerId=$peerId, peerName=$peerName, verificationCode=$verificationCode, secret=<REDACTED>)"
}

/** Sender-side ECDH commitment pairing state machine. */
class SenderPairingHandshake(
    private val senderId: String,
    private val senderName: String,
    private val curve: String = CastCrypto.CURVE_SECP256R1,
) {
    private val keyPair: KeyPair = CastCrypto.generateEphemeralKeyPair(curve)
    private val senderNonce: ByteArray = CastCrypto.randomBytes(CastProtocol.NONCE_BYTES)

    /** Builds the initial `Pair(commit)` message binding sender's ephemeral public key before revealing it. */
    fun createPairMessage(): CastHandshakeMessage.Pair {
        val commitment = CastCrypto.computeCommitment(keyPair.public.encoded, senderNonce)
        return CastHandshakeMessage.Pair(
            peerId = senderId,
            peerName = senderName,
            commitment = CastCrypto.encodeBase64(commitment),
            curve = curve,
        )
    }

    /** Processes receiver's `PairKey`, derives session keys + 6-digit code, and builds `PairReveal`. */
    fun processPairKey(pairKey: CastHandshakeMessage.PairKey): Pair<CastHandshakeMessage.PairReveal, CastPairingResult> {
        val receiverPub = CastCrypto.decodePublicKey(pairKey.receiverPublicKey, curve)
        val receiverNonce = CastCrypto.decodeBase64(pairKey.receiverNonce)
        val sharedSecret = CastCrypto.deriveSharedSecret(keyPair.private, receiverPub, curve)
        val salt = senderNonce + receiverNonce
        val sessionKeys = CastCrypto.deriveSessionKeys(sharedSecret, salt)
        val code = CastCrypto.deriveVerificationCode(
            senderPublicKeyBytes = keyPair.public.encoded,
            receiverPublicKeyBytes = receiverPub.encoded,
            sharedSecret = sharedSecret,
        )
        val reveal = CastHandshakeMessage.PairReveal(
            senderPublicKey = CastCrypto.encodePublicKey(keyPair.public),
            senderNonce = CastCrypto.encodeBase64(senderNonce),
            verificationCode = code,
        )
        val result = CastPairingResult(
            peerId = pairKey.receiverId,
            peerName = pairKey.receiverName,
            verificationCode = code,
            sharedSecret = sharedSecret,
            sessionKeys = sessionKeys,
        )
        return reveal to result
    }
}

/** Receiver-side ECDH commitment pairing state machine. */
class ReceiverPairingHandshake(
    private val receiverId: String,
    private val receiverName: String,
    private val pairRequest: CastHandshakeMessage.Pair,
) {
    private val curve: String = pairRequest.curve
    private val expectedCommitment: ByteArray = CastCrypto.decodeBase64(pairRequest.commitment)
    private val keyPair: KeyPair = CastCrypto.generateEphemeralKeyPair(curve)
    private val receiverNonce: ByteArray = CastCrypto.randomBytes(CastProtocol.NONCE_BYTES)

    /** Builds receiver's `PairKey` response after receiving sender's commitment. */
    fun createPairKeyMessage(): CastHandshakeMessage.PairKey = CastHandshakeMessage.PairKey(
        receiverId = receiverId,
        receiverName = receiverName,
        receiverPublicKey = CastCrypto.encodePublicKey(keyPair.public),
        receiverNonce = CastCrypto.encodeBase64(receiverNonce),
    )

    /**
     * Verifies sender's `PairReveal` against the previously committed HMAC-SHA256 digest
     * and validates the 6-digit visual confirmation code in constant time.
     */
    fun verifyReveal(reveal: CastHandshakeMessage.PairReveal): CastPairingResult {
        val senderPub = CastCrypto.decodePublicKey(reveal.senderPublicKey, curve)
        val senderNonce = CastCrypto.decodeBase64(reveal.senderNonce)
        if (!CastCrypto.verifyCommitment(expectedCommitment, senderPub.encoded, senderNonce)) {
            throw SecurityException("Pairing commitment mismatch for peer ${pairRequest.peerId}")
        }
        val sharedSecret = CastCrypto.deriveSharedSecret(keyPair.private, senderPub, curve)
        val expectedCode = CastCrypto.deriveVerificationCode(
            senderPublicKeyBytes = senderPub.encoded,
            receiverPublicKeyBytes = keyPair.public.encoded,
            sharedSecret = sharedSecret,
        )
        val codeMatches = MessageDigest.isEqual(
            expectedCode.toByteArray(Charsets.UTF_8),
            reveal.verificationCode.toByteArray(Charsets.UTF_8),
        )
        if (!codeMatches) {
            CastCrypto.secureWipe(sharedSecret)
            throw SecurityException("Pairing verification code mismatch for peer ${pairRequest.peerId}")
        }
        val salt = senderNonce + receiverNonce
        val sessionKeys = CastCrypto.deriveSessionKeys(sharedSecret, salt)
        return CastPairingResult(
            peerId = pairRequest.peerId,
            peerName = pairRequest.peerName,
            verificationCode = expectedCode,
            sharedSecret = sharedSecret,
            sessionKeys = sessionKeys,
        )
    }
}
