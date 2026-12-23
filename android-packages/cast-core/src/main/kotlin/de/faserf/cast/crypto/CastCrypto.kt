package de.faserf.cast.crypto

import java.nio.ByteBuffer
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.PublicKey
import java.security.SecureRandom
import java.security.spec.ECGenParameterSpec
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Directional AES-256-GCM traffic keys derived via HKDF-SHA256. */
data class CastSessionKeys(
    val senderToReceiverKey: ByteArray,
    val receiverToSenderKey: ByteArray,
) {
    fun wipe() {
        CastCrypto.secureWipe(senderToReceiverKey, receiverToSenderKey)
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is CastSessionKeys) return false
        return MessageDigest.isEqual(senderToReceiverKey, other.senderToReceiverKey) &&
            MessageDigest.isEqual(receiverToSenderKey, other.receiverToSenderKey)
    }

    override fun hashCode(): Int =
        31 * senderToReceiverKey.contentHashCode() + receiverToSenderKey.contentHashCode()

    override fun toString(): String = "CastSessionKeys(<REDACTED>)"
}

/** Authenticated decrypted binary payload extracted from a Cast encrypted frame. */
data class DecryptedFrame(
    val direction: Byte,
    val sequence: Long,
    val payload: ByteArray,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is DecryptedFrame) return false
        return direction == other.direction &&
            sequence == other.sequence &&
            payload.contentEquals(other.payload)
    }

    override fun hashCode(): Int =
        31 * (31 * direction.hashCode() + sequence.hashCode()) + payload.contentHashCode()
}

/**
 * Clean-room cryptographic primitives for Centralized Cast v1.
 *
 * Uses standard JCA APIs (zero external crypto dependencies) compatible with both
 * Android API 26+ and JVM 17/21 desktop runtimes.
 */
object CastCrypto {
    const val FRAME_VERSION: Byte = 1
    const val KEY_BYTES: Int = 32
    const val NONCE_BYTES: Int = 12
    const val TAG_BITS: Int = 128
    const val TAG_BYTES: Int = TAG_BITS / 8
    const val HEADER_BYTES: Int = 1 + 1 + 8 // version + direction + big-endian sequence
    const val MIN_FRAME_BYTES: Int = HEADER_BYTES + NONCE_BYTES + TAG_BYTES

    const val CURVE_SECP256R1: String = "secp256r1"
    const val CURVE_X25519: String = "X25519"

    private const val HMAC_SHA256 = "HmacSHA256"
    private const val AES_GCM = "AES/GCM/NoPadding"
    private val secureRandom = SecureRandom()

    fun randomBytes(count: Int): ByteArray {
        require(count > 0) { "count must be > 0" }
        return ByteArray(count).also { secureRandom.nextBytes(it) }
    }

    fun encodeBase64(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)

    fun decodeBase64(encoded: String): ByteArray = try {
        Base64.getDecoder().decode(encoded)
    } catch (e: IllegalArgumentException) {
        throw SecurityException("Invalid base64 encoding", e)
    }

    /** Generates an ephemeral ECDH key pair for [curve] (default `secp256r1`). */
    fun generateEphemeralKeyPair(curve: String = CURVE_SECP256R1): KeyPair = when (curve) {
        CURVE_X25519 -> KeyPairGenerator.getInstance("X25519").generateKeyPair()
        CURVE_SECP256R1 -> KeyPairGenerator.getInstance("EC").apply {
            initialize(ECGenParameterSpec(CURVE_SECP256R1), secureRandom)
        }.generateKeyPair()
        else -> throw IllegalArgumentException("Unsupported ECDH curve: $curve")
    }

    fun encodePublicKey(publicKey: PublicKey): String = encodeBase64(publicKey.encoded)

    fun decodePublicKey(encoded: String, curve: String = CURVE_SECP256R1): PublicKey {
        val raw = decodeBase64(encoded)
        val algorithm = if (curve == CURVE_X25519) "X25519" else "EC"
        return try {
            KeyFactory.getInstance(algorithm).generatePublic(X509EncodedKeySpec(raw))
        } catch (e: Exception) {
            throw SecurityException("Invalid peer public key for curve $curve", e)
        }
    }

    fun deriveSharedSecret(
        privateKey: PrivateKey,
        peerPublicKey: PublicKey,
        curve: String = CURVE_SECP256R1,
    ): ByteArray {
        val agreementAlg = if (curve == CURVE_X25519) "X25519" else "ECDH"
        val agreement = KeyAgreement.getInstance(agreementAlg)
        agreement.init(privateKey)
        agreement.doPhase(peerPublicKey, true)
        return agreement.generateSecret()
    }

    fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray {
        val mac = Mac.getInstance(HMAC_SHA256)
        mac.init(SecretKeySpec(key, HMAC_SHA256))
        return mac.doFinal(data)
    }

    /** RFC 5869 HKDF-SHA256 key derivation. */
    fun hkdfSha256(ikm: ByteArray, salt: ByteArray, info: ByteArray, length: Int = KEY_BYTES): ByteArray {
        require(length in 1..(255 * 32)) { "Invalid HKDF output length: $length" }
        val effectiveSalt = if (salt.isEmpty()) ByteArray(32) else salt
        val prk = hmacSha256(effectiveSalt, ikm)
        val output = ByteArray(length)
        var previous = ByteArray(0)
        var offset = 0
        var counter = 1
        while (offset < length) {
            val input = ByteBuffer.allocate(previous.size + info.size + 1)
                .put(previous)
                .put(info)
                .put(counter.toByte())
                .array()
            previous = hmacSha256(prk, input)
            val toCopy = minOf(previous.size, length - offset)
            System.arraycopy(previous, 0, output, offset, toCopy)
            offset += toCopy
            counter++
        }
        secureWipe(prk)
        return output
    }

    fun deriveSessionKeys(
        sharedSecret: ByteArray,
        salt: ByteArray,
        senderToReceiverLabel: String = "faserf-cast-v1-s2r",
        receiverToSenderLabel: String = "faserf-cast-v1-r2s",
    ): CastSessionKeys = CastSessionKeys(
        senderToReceiverKey = hkdfSha256(
            ikm = sharedSecret,
            salt = salt,
            info = senderToReceiverLabel.toByteArray(Charsets.UTF_8),
        ),
        receiverToSenderKey = hkdfSha256(
            ikm = sharedSecret,
            salt = salt,
            info = receiverToSenderLabel.toByteArray(Charsets.UTF_8),
        ),
    )

    /** Commitment = HMAC-SHA256(nonce, senderPublicKeyBytes). */
    fun computeCommitment(publicKeyBytes: ByteArray, nonceBytes: ByteArray): ByteArray =
        hmacSha256(nonceBytes, publicKeyBytes)

    fun verifyCommitment(commitment: ByteArray, publicKeyBytes: ByteArray, nonceBytes: ByteArray): Boolean {
        val expected = computeCommitment(publicKeyBytes, nonceBytes)
        return MessageDigest.isEqual(commitment, expected)
    }

    /** Produces an identical 6-digit visual confirmation code on both sender and receiver. */
    fun deriveVerificationCode(
        senderPublicKeyBytes: ByteArray,
        receiverPublicKeyBytes: ByteArray,
        sharedSecret: ByteArray,
    ): String {
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update("faserf-cast-v1-sas".toByteArray(Charsets.UTF_8))
        digest.update(senderPublicKeyBytes)
        digest.update(receiverPublicKeyBytes)
        digest.update(sharedSecret)
        val hash = digest.digest()
        val value = ByteBuffer.wrap(hash, 0, 4).int and 0x7FFF_FFFF
        return (value % 1_000_000).toString().padStart(6, '0')
    }

    /** Computes an HMAC-SHA256 mutual-authentication proof bound to nonces and peer identities. */
    fun computeAuthProof(
        storedSecret: ByteArray,
        roleLabel: String,
        localNonce: ByteArray,
        remoteNonce: ByteArray,
        localPeerId: String,
        remotePeerId: String,
    ): ByteArray {
        val role = roleLabel.toByteArray(Charsets.UTF_8)
        val lp = localPeerId.toByteArray(Charsets.UTF_8)
        val rp = remotePeerId.toByteArray(Charsets.UTF_8)
        val payload = ByteBuffer.allocate(
            role.size + localNonce.size + remoteNonce.size + lp.size + rp.size + 20,
        ).apply {
            putInt(role.size).put(role)
            putInt(localNonce.size).put(localNonce)
            putInt(remoteNonce.size).put(remoteNonce)
            putInt(lp.size).put(lp)
            putInt(rp.size).put(rp)
        }.array()
        return hmacSha256(storedSecret, payload)
    }

    fun verifyAuthProof(expectedProof: ByteArray, actualProof: ByteArray): Boolean =
        MessageDigest.isEqual(expectedProof, actualProof)

    /**
     * Encrypts [plaintext] into `[version:1][direction:1][sequence:8][nonce:12][ciphertext+tag]`.
     * The 10-byte header is authenticated as GCM AAD to bind direction and sequence number.
     */
    fun encryptFrame(
        key: ByteArray,
        plaintext: ByteArray,
        direction: Byte,
        sequence: Long,
    ): ByteArray {
        require(key.size == KEY_BYTES) { "AES-256-GCM key must be $KEY_BYTES bytes" }
        require(sequence >= 0L) { "sequence must be >= 0" }
        val header = ByteBuffer.allocate(HEADER_BYTES)
            .put(FRAME_VERSION)
            .put(direction)
            .putLong(sequence)
            .array()
        val nonce = randomBytes(NONCE_BYTES)
        val cipher = Cipher.getInstance(AES_GCM)
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, nonce))
        cipher.updateAAD(header)
        val ciphertext = cipher.doFinal(plaintext)
        return ByteBuffer.allocate(HEADER_BYTES + NONCE_BYTES + ciphertext.size)
            .put(header)
            .put(nonce)
            .put(ciphertext)
            .array()
    }

    /**
     * Decrypts and verifies a binary Cast frame.
     * Rejects invalid versions, wrong direction, replayed sequence numbers, and any tampering.
     */
    fun decryptFrame(
        key: ByteArray,
        frame: ByteArray,
        expectedDirection: Byte,
        minExclusiveSequence: Long = -1L,
    ): DecryptedFrame {
        if (key.size != KEY_BYTES) {
            throw SecurityException("AES-256-GCM key must be $KEY_BYTES bytes")
        }
        if (frame.size < MIN_FRAME_BYTES) {
            throw SecurityException("Encrypted frame too short: ${frame.size} bytes")
        }
        val buffer = ByteBuffer.wrap(frame)
        val version = buffer.get()
        if (version != FRAME_VERSION) {
            throw SecurityException("Unsupported frame version: $version")
        }
        val direction = buffer.get()
        if (direction != expectedDirection) {
            throw SecurityException("Unexpected frame direction: $direction (expected $expectedDirection)")
        }
        val sequence = buffer.long
        if (sequence <= minExclusiveSequence) {
            throw SecurityException("Replayed or out-of-order frame sequence: $sequence <= $minExclusiveSequence")
        }
        val header = frame.copyOfRange(0, HEADER_BYTES)
        val nonce = ByteArray(NONCE_BYTES).also { buffer.get(it) }
        val ciphertext = ByteArray(buffer.remaining()).also { buffer.get(it) }
        return try {
            val cipher = Cipher.getInstance(AES_GCM)
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, nonce))
            cipher.updateAAD(header)
            DecryptedFrame(direction = direction, sequence = sequence, payload = cipher.doFinal(ciphertext))
        } catch (e: Exception) {
            throw SecurityException("Failed to decrypt or authenticate Cast frame", e)
        }
    }

    fun secureWipe(vararg arrays: ByteArray) {
        arrays.forEach { it.fill(0) }
    }
}
