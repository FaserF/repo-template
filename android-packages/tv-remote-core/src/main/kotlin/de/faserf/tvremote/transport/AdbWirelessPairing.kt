// SPDX-License-Identifier: MIT
package de.faserf.tvremote.transport

import dadb.AdbKeyPair
import de.faserf.ecosystem.logging.FaserfLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.security.cert.X509Certificate
import java.util.Base64
import javax.net.ssl.SSLSocket

/**
 * Android 11+ Wireless Debugging key management and real SPAKE2 + TLS 1.3 pairing client.
 * Stores RSA-2048 ADB key material strictly inside the app-private [keyDir].
 */
class AdbWirelessPairing(private val keyDir: File) {
    private val privateKeyFile = File(keyDir, "adbkey")
    private val publicKeyFile = File(keyDir, "adbkey.pub")

    data class PairingResult(
        val success: Boolean,
        val deviceFingerprint: String = "",
        val message: String = "",
    )

    fun ensureKeyPair(): AdbKeyPair {
        if (!keyDir.exists() && !keyDir.mkdirs()) {
            FaserfLogger.w(TAG, "Unable to create ADB keyDir: ${keyDir.name}")
        }
        if (!privateKeyFile.exists() || !publicKeyFile.exists()) {
            AdbKeyPair.generate(privateKeyFile, publicKeyFile)
            restrictPermissions(privateKeyFile)
        }
        return AdbKeyPair.read(privateKeyFile, publicKeyFile)
    }

    fun readPublicKeyLine(): String {
        ensureKeyPair()
        return publicKeyFile.readText(Charsets.UTF_8).trim()
    }

    /** MD5 colon-hex fingerprint matching Android TV's on-screen "Allow debugging?" prompt. */
    fun localKeyFingerprint(): String =
        computeAdbKeyFingerprint(readPublicKeyLine())

    /** Backward-compatible alias returning the MD5 colon-hex fingerprint displayed by Android TV. */
    fun localKeyFingerprintSha256(): String =
        computeAdbKeyFingerprint(readPublicKeyLine())

    /**
     * Resolves a fresh `_adb-tls-pairing._tcp` port via [resolvePairingPort] before running
     * [pairWithCode], avoiding stale-port failures when the TV reopens the pairing dialog.
     */
    suspend fun pairWithFreshPort(
        host: String,
        fallbackPort: Int,
        pairingCode: String,
        resolvePairingPort: suspend (String) -> Int?,
        timeoutMs: Long = 10_000L,
    ): Result<PairingResult> {
        val freshPort = resolvePairingPort(host)?.takeIf { it in 1..65535 } ?: fallbackPort
        return pairWithCode(host, freshPort, pairingCode, timeoutMs)
    }

    /**
     * Executes Android 11+ TLS 1.3 + Curve25519 SPAKE2 6-digit pairing handshake and exchanges
     * encrypted `PACKET_PEER_INFO` containing this device's ADB RSA public key.
     */
    suspend fun pairWithCode(
        host: String,
        pairingPort: Int,
        pairingCode: String,
        timeoutMs: Long = 10_000L,
    ): Result<PairingResult> = withContext(Dispatchers.IO) {
        val code = pairingCode.trim()
        if (code.length != 6 || !code.all { it.isDigit() }) {
            return@withContext Result.failure(IllegalArgumentException("Pairing code must be exactly 6 digits."))
        }
        if (pairingPort !in 1..65535) {
            return@withContext Result.failure(IllegalArgumentException("Invalid pairing port: $pairingPort"))
        }
        runCatching {
            val sslCtx = AdbStlsUpgrade.buildTrustAllTlsContext()
            val plain = Socket()
            plain.connect(InetSocketAddress(host, pairingPort), timeoutMs.toInt())
            val ssl = sslCtx.socketFactory.createSocket(plain, host, pairingPort, true) as SSLSocket
            ssl.use { socket ->
                socket.soTimeout = timeoutMs.toInt()
                socket.enabledProtocols = socket.supportedProtocols
                    .filter { it == "TLSv1.3" || it == "TLSv1.2" }
                    .toTypedArray()
                socket.startHandshake()

                val peerCert = socket.session.peerCertificates.firstOrNull() as? X509Certificate
                val peerFingerprint = peerCert?.let { md5Hex(it.encoded) }.orEmpty()
                val keyingMaterial = AdbSpake2.exportTlsKeyingMaterial(socket)
                    ?: return@runCatching PairingResult(
                        success = false,
                        deviceFingerprint = peerFingerprint,
                        message = "TLS exporter 'adb-label' unavailable on this runtime (requires Android Conscrypt).",
                    )

                val out = DataOutputStream(socket.outputStream)
                val input = DataInputStream(socket.inputStream)

                val password = AdbSpake2.combinePasswordWithKeyingMaterial(code, keyingMaterial)
                val spake = AdbSpake2.PairingSession(passwordBytes = password)
                out.write(encodePairingPacket(PACKET_SPAKE2_MSG, spake.publicMessage))
                out.flush()

                val peerSpakePacket = readPairingPacket(input)
                    ?: return@runCatching PairingResult(
                        success = false,
                        deviceFingerprint = peerFingerprint,
                        message = "Pairing socket closed before SPAKE2 reply (ensure 6-digit dialog is open).",
                    )
                if (peerSpakePacket.header.version != PROTOCOL_VERSION || peerSpakePacket.header.type != PACKET_SPAKE2_MSG) {
                    return@runCatching PairingResult(
                        success = false,
                        deviceFingerprint = peerFingerprint,
                        message = "Unexpected pairing reply type=${peerSpakePacket.header.type}.",
                    )
                }

                val sharedKey = spake.finish(peerSpakePacket.payload)
                val cipher = AdbSpake2.PeerCipher(sharedKey)
                val myPeerInfo = AdbSpake2.encodePeerInfo(readPublicKeyLine())
                out.write(encodePairingPacket(PACKET_PEER_INFO, cipher.encrypt(myPeerInfo)))
                out.flush()

                val replyPeerInfo = readPairingPacket(input)
                    ?: return@runCatching PairingResult(
                        success = false,
                        deviceFingerprint = peerFingerprint,
                        message = "Pairing rejected during peer info exchange (check 6-digit code).",
                    )
                if (replyPeerInfo.header.type != PACKET_PEER_INFO) {
                    return@runCatching PairingResult(
                        success = false,
                        deviceFingerprint = peerFingerprint,
                        message = "Expected PEER_INFO packet, received type=${replyPeerInfo.header.type}.",
                    )
                }
                val decrypted = runCatching { cipher.decrypt(replyPeerInfo.payload) }.getOrNull()
                    ?: return@runCatching PairingResult(
                        success = false,
                        deviceFingerprint = peerFingerprint,
                        message = "Wrong pairing code (AES-GCM authentication failed).",
                    )
                val peerAccepted = decrypted.isNotEmpty()
                PairingResult(
                    success = peerAccepted,
                    deviceFingerprint = peerFingerprint,
                    message = if (peerAccepted) "Paired successfully via SPAKE2 + TLS 1.3." else "Empty peer info reply.",
                )
            }
        }.onFailure { err ->
            FaserfLogger.w(TAG, "Wireless pairing failed for $host:$pairingPort: ${err.message}", err)
        }
    }

    private fun readPairingPacket(input: DataInputStream): PairingPacket? {
        val headerBuf = ByteArray(HEADER_BYTES)
        val ok = runCatching { input.readFully(headerBuf) }.isSuccess
        if (!ok) return null
        val header = decodePairingHeader(headerBuf)
        if (header.payloadSize < 0 || header.payloadSize > AdbSpake2.MAX_PAYLOAD_SIZE) return null
        val payload = ByteArray(header.payloadSize)
        if (header.payloadSize > 0) {
            if (runCatching { input.readFully(payload) }.isFailure) return null
        }
        return PairingPacket(header, payload)
    }

    private fun restrictPermissions(file: File) {
        val okRead = file.setReadable(false, false) && file.setReadable(true, true)
        val okWrite = file.setWritable(false, false) && file.setWritable(true, true)
        if (!okRead || !okWrite) {
            FaserfLogger.w(TAG, "Could not tighten permissions on ${file.name}")
        }
    }

    data class PairingHeader(val version: Byte, val type: Byte, val payloadSize: Int)
    data class PairingPacket(val header: PairingHeader, val payload: ByteArray)

    companion object {
        private const val TAG = "AdbWirelessPairing"
        const val PROTOCOL_VERSION: Byte = 1
        const val PACKET_SPAKE2_MSG: Byte = 0
        const val PACKET_PEER_INFO: Byte = 1
        const val HEADER_BYTES = 6

        fun encodePairingPacket(type: Byte, payload: ByteArray): ByteArray {
            val buf = ByteBuffer.allocate(HEADER_BYTES + payload.size).order(ByteOrder.BIG_ENDIAN)
            buf.put(PROTOCOL_VERSION)
            buf.put(type)
            buf.putInt(payload.size)
            buf.put(payload)
            return buf.array()
        }

        fun decodePairingHeader(header: ByteArray): PairingHeader {
            require(header.size >= HEADER_BYTES) { "Pairing header too short: ${header.size}" }
            val buf = ByteBuffer.wrap(header, 0, HEADER_BYTES).order(ByteOrder.BIG_ENDIAN)
            return PairingHeader(buf.get(), buf.get(), buf.int)
        }

        /** Computes MD5 colon-hex uppercase fingerprint matching Android TV's authorization dialog. */
        fun computeAdbKeyFingerprint(adbKeyLine: String): String {
            val token = adbKeyLine.trim().substringBefore(" ")
            val raw = runCatching { Base64.getDecoder().decode(token) }.getOrElse {
                token.toByteArray(Charsets.UTF_8)
            }
            return md5Hex(raw).chunked(2).joinToString(":").uppercase()
        }

        fun computeAdbKeyFingerprintSha256(adbKeyLine: String): String {
            val token = adbKeyLine.trim().substringBefore(" ")
            val raw = runCatching { Base64.getDecoder().decode(token) }.getOrElse {
                token.toByteArray(Charsets.UTF_8)
            }
            return sha256Hex(raw).chunked(2).joinToString(":").uppercase()
        }

        fun md5Hex(bytes: ByteArray): String =
            MessageDigest.getInstance("MD5").digest(bytes).joinToString("") { "%02x".format(it) }

        fun sha256Hex(bytes: ByteArray): String =
            MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    }
}
