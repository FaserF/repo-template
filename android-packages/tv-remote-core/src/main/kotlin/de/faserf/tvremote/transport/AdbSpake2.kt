// SPDX-License-Identifier: MIT
package de.faserf.tvremote.transport

import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import javax.net.ssl.SSLSocket

/**
 * Pure-JVM RFC 9382 / Curve25519 (Edwards25519) SPAKE2 + HKDF-SHA256 + AES-128-GCM
 * pairing primitives for Android 11+ Wireless Debugging (`_adb-tls-pairing._tcp`).
 *
 * Compatible with JDK 17/21 CI and Android minSdk without requiring Java 25 class files.
 */
object AdbSpake2 {
    private val P = BigInteger.ONE.shiftLeft(255).subtract(BigInteger.valueOf(19))
    private val L = BigInteger("7237005577332262213973186563042994240857116359379907606001950938285454250989")
    private val D = BigInteger("-121665").multiply(BigInteger("121666").modInverse(P)).mod(P)
    private val TWO = BigInteger.valueOf(2)
    private val FOUR = BigInteger.valueOf(4)
    private val EIGHT = BigInteger.valueOf(8)
    private val INV_SQRT_M1 = TWO.modPow(P.subtract(BigInteger.ONE).divide(FOUR), P)

    private val G = decodePoint(
        hexToBytes("5866666666666666666666666666666666666666666666666666666666666666"),
    )

    // RFC 9382 edwards25519 M and N generators (compressed 32-byte canonical points)
    val POINT_M: ByteArray = hexToBytes("d048032c6ea0b6d697ddc2e86bda85a33adac920f1bf18e1b0c6d166a5cecdaf")
    val POINT_N: ByteArray = hexToBytes("d3bfb518f44f3430f29d0c92af503865a1ed3281dc69b35dd868ba85f886c4ab")

    private val M_PT = decodePoint(POINT_M)
    private val N_PT = decodePoint(POINT_N)

    private val PAIRING_INFO = "adb pairing_auth aes-128-gcm key".toByteArray(Charsets.UTF_8)
    const val TLS_EXPORTER_LABEL = "adb-label\u0000"
    const val PEER_INFO_TYPE_RSA_PUB_KEY: Byte = 0
    const val PEER_INFO_MAX_SIZE = 8192
    const val MAX_PAYLOAD_SIZE = 16384
    const val GCM_TAG_BITS = 128
    const val GCM_IV_BYTES = 12

    data class ExtPoint(val x: BigInteger, val y: BigInteger, val z: BigInteger, val t: BigInteger)

    class PairingSession(
        passwordBytes: ByteArray,
        private val myName: ByteArray = "adb pair client".toByteArray(Charsets.UTF_8),
        private val peerName: ByteArray = "adb pair server".toByteArray(Charsets.UTF_8),
        private val random: SecureRandom = SecureRandom(),
    ) {
        private val w: BigInteger = hashToScalar(passwordBytes)
        private val x: BigInteger = randomScalar(random)
        val publicMessage: ByteArray = encodePoint(add(scalarMul(G, x), scalarMul(M_PT, w)))

        fun finish(peerMessage: ByteArray): ByteArray {
            require(peerMessage.size == 32) { "SPAKE2 peer message must be 32 bytes, got ${peerMessage.size}" }
            val peerPt = decodePoint(peerMessage)
            val mw = scalarMul(N_PT, w)
            val sharedPt = scalarMul(add(peerPt, negate(mw)), x)
            val kBytes = encodePoint(sharedPt)
            val transcript = buildTranscript(myName, peerName, publicMessage, peerMessage, kBytes, passwordBytes = w)
            val ke = MessageDigest.getInstance("SHA-256").digest(transcript)
            return hkdfSha256(ikm = ke, salt = ByteArray(0), info = PAIRING_INFO, length = 16)
        }
    }

    /** Derives the SPAKE2 shared key using the pairing password + TLS 1.3 exported keying material. */
    fun combinePasswordWithKeyingMaterial(pin: String, keyingMaterial: ByteArray): ByteArray =
        pin.trim().toByteArray(Charsets.UTF_8) + keyingMaterial

    /**
     * Attempts to export TLS 1.3 keying material using Conscrypt (built into Android) via reflection.
     * Returns `null` on stock JVMs without Conscrypt so callers can report an actionable diagnostic.
     */
    fun exportTlsKeyingMaterial(sslSocket: SSLSocket, length: Int = 64): ByteArray? {
        return runCatching {
            val cls = Class.forName("org.conscrypt.Conscrypt")
            val method = cls.getMethod(
                "exportKeyingMaterial",
                SSLSocket::class.java,
                String::class.java,
                ByteArray::class.java,
                Int::class.javaPrimitiveType,
            )
            method.invoke(null, sslSocket, TLS_EXPORTER_LABEL, null, length) as? ByteArray
        }.getOrNull()
    }

    class PeerCipher(private val key: ByteArray) {
        private var encSequence = 0L
        private var decSequence = 0L

        fun encrypt(plaintext: ByteArray): ByteArray {
            val iv = sequenceIv(encSequence++)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
            return cipher.doFinal(plaintext)
        }

        fun decrypt(ciphertext: ByteArray): ByteArray {
            val iv = sequenceIv(decSequence++)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
            return cipher.doFinal(ciphertext)
        }

        private fun sequenceIv(seq: Long): ByteArray =
            ByteBuffer.allocate(GCM_IV_BYTES).order(ByteOrder.LITTLE_ENDIAN).putLong(seq).array()
    }

    fun encodePeerInfo(rsaPubKeyLine: String): ByteArray {
        val raw = ByteArray(PEER_INFO_MAX_SIZE)
        raw[0] = PEER_INFO_TYPE_RSA_PUB_KEY
        val keyBytes = rsaPubKeyLine.trim().toByteArray(Charsets.UTF_8)
        val len = keyBytes.size.coerceAtMost(PEER_INFO_MAX_SIZE - 2)
        System.arraycopy(keyBytes, 0, raw, 1, len)
        raw[1 + len] = 0
        return raw
    }

    fun hkdfSha256(ikm: ByteArray, salt: ByteArray, info: ByteArray, length: Int): ByteArray {
        val actualSalt = if (salt.isEmpty()) ByteArray(32) else salt
        val prk = hmacSha256(actualSalt, ikm)
        val out = ByteArray(length)
        var t = ByteArray(0)
        var offset = 0
        var counter = 1
        while (offset < length) {
            val input = ByteArray(t.size + info.size + 1)
            System.arraycopy(t, 0, input, 0, t.size)
            System.arraycopy(info, 0, input, t.size, info.size)
            input[t.size + info.size] = counter.toByte()
            t = hmacSha256(prk, input)
            val copyLen = minOf(t.size, length - offset)
            System.arraycopy(t, 0, out, offset, copyLen)
            offset += copyLen
            counter++
        }
        return out
    }

    private fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(data)
    }

    private fun buildTranscript(
        aName: ByteArray,
        bName: ByteArray,
        msgA: ByteArray,
        msgB: ByteArray,
        kBytes: ByteArray,
        passwordBytes: BigInteger,
    ): ByteArray {
        val wBytes = toLittleEndian32(passwordBytes)
        val parts = listOf(aName, bName, msgA, msgB, kBytes, wBytes)
        val total = parts.sumOf { 8 + it.size }
        val buf = ByteBuffer.allocate(total).order(ByteOrder.LITTLE_ENDIAN)
        parts.forEach { p ->
            buf.putLong(p.size.toLong())
            buf.put(p)
        }
        return buf.array()
    }

    private fun hashToScalar(data: ByteArray): BigInteger {
        val h = MessageDigest.getInstance("SHA-512").digest(data)
        return fromLittleEndian(h).mod(L)
    }

    private fun randomScalar(random: SecureRandom): BigInteger {
        val raw = ByteArray(32).also(random::nextBytes)
        return fromLittleEndian(raw).mod(L.subtract(BigInteger.ONE)).add(BigInteger.ONE)
    }

    private fun add(p1: ExtPoint, p2: ExtPoint): ExtPoint {
        val a = p1.y.subtract(p1.x).multiply(p2.y.subtract(p2.x)).mod(P)
        val b = p1.y.add(p1.x).multiply(p2.y.add(p2.x)).mod(P)
        val c = TWO.multiply(p1.t).multiply(p2.t).multiply(D).mod(P)
        val d = TWO.multiply(p1.z).multiply(p2.z).mod(P)
        val e = b.subtract(a).mod(P)
        val f = d.subtract(c).mod(P)
        val g = d.add(c).mod(P)
        val h = b.add(a).mod(P)
        return ExtPoint(
            x = e.multiply(f).mod(P),
            y = g.multiply(h).mod(P),
            z = f.multiply(g).mod(P),
            t = e.multiply(h).mod(P),
        )
    }

    private fun negate(p: ExtPoint): ExtPoint =
        ExtPoint(P.subtract(p.x).mod(P), p.y, p.z, P.subtract(p.t).mod(P))

    private fun scalarMul(point: ExtPoint, scalar: BigInteger): ExtPoint {
        var acc = ExtPoint(BigInteger.ZERO, BigInteger.ONE, BigInteger.ONE, BigInteger.ZERO)
        var addend = point
        var k = scalar.mod(L)
        while (k.signum() > 0) {
            if (k.testBit(0)) acc = add(acc, addend)
            addend = add(addend, addend)
            k = k.shiftRight(1)
        }
        return acc
    }

    fun encodePoint(pt: ExtPoint): ByteArray {
        val zInv = pt.z.modInverse(P)
        val x = pt.x.multiply(zInv).mod(P)
        val y = pt.y.multiply(zInv).mod(P)
        val out = toLittleEndian32(y)
        if (x.testBit(0)) out[31] = (out[31].toInt() or 0x80).toByte()
        return out
    }

    fun decodePoint(encoded: ByteArray): ExtPoint {
        require(encoded.size == 32) { "Expected 32-byte Ed25519 point" }
        val copy = encoded.copyOf()
        val xSign = (copy[31].toInt() and 0x80) != 0
        copy[31] = (copy[31].toInt() and 0x7F).toByte()
        val y = fromLittleEndian(copy)
        require(y < P) { "Point y out of field" }
        val y2 = y.multiply(y).mod(P)
        val u = y2.subtract(BigInteger.ONE).mod(P)
        val v = D.multiply(y2).add(BigInteger.ONE).mod(P)
        val v3 = v.pow(3).mod(P)
        val v7 = v.pow(7).mod(P)
        var x = u.multiply(v3).multiply(u.multiply(v7).modPow(P.subtract(BigInteger.valueOf(5)).divide(EIGHT), P)).mod(P)
        val check = v.multiply(x).multiply(x).mod(P)
        if (check != u && check != u.add(P).mod(P)) {
            if (check == P.subtract(u).mod(P)) x = x.multiply(INV_SQRT_M1).mod(P)
            else throw IllegalArgumentException("Invalid Ed25519 point encoding")
        }
        if (x.testBit(0) != xSign) x = P.subtract(x).mod(P)
        return ExtPoint(x, y, BigInteger.ONE, x.multiply(y).mod(P))
    }

    private fun fromLittleEndian(bytes: ByteArray): BigInteger {
        val be = bytes.reversedArray()
        return BigInteger(1, be)
    }

    private fun toLittleEndian32(value: BigInteger): ByteArray {
        val be = value.mod(P).toByteArray()
        val out = ByteArray(32)
        val srcOff = if (be.size > 32) be.size - 32 else 0
        val copyLen = minOf(32, be.size)
        for (i in 0 until copyLen) {
            out[i] = be[be.size - 1 - i]
        }
        if (srcOff > 0 && out.all { it == 0.toByte() }) return out
        return out
    }

    private fun hexToBytes(hex: String): ByteArray =
        ByteArray(hex.length / 2) { i -> hex.substring(i * 2, i * 2 + 2).toInt(16).toByte() }
}
