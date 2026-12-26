// SPDX-License-Identifier: MIT
package de.faserf.tvremote.transport

import de.faserf.ecosystem.logging.FaserfLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.SecureRandom
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

/**
 * Wake-on-LAN helper (ARP MAC capture + UDP port 9 magic packet).
 */
object TvWolHelper {
    private const val WOL_PORT = 9
    private val MAC_RE = Regex("^([0-9A-Fa-f]{2}[:-]){5}[0-9A-Fa-f]{2}$")

    fun parseMacFromArpTable(arpText: String, targetIp: String): String? {
        val target = targetIp.trim()
        if (target.isEmpty()) return null
        return arpText.lineSequence()
            .drop(1)
            .map { it.trim().split(Regex("\\s+")) }
            .firstOrNull { cols -> cols.size >= 4 && cols[0] == target }
            ?.get(3)
            ?.takeIf { MAC_RE.matches(it) && it != "00:00:00:00:00:00" }
            ?.uppercase()
            ?.replace("-", ":")
    }

    fun readArpMac(targetIp: String): String? = runCatching {
        val file = File("/proc/net/arp")
        if (!file.canRead()) return@runCatching null
        parseMacFromArpTable(file.readText(Charsets.UTF_8), targetIp)
    }.getOrNull()

    fun buildMagicPacket(macAddress: String): ByteArray {
        val clean = macAddress.trim().replace("-", ":")
        require(MAC_RE.matches(clean)) { "Invalid MAC address: $macAddress" }
        val macBytes = clean.split(":").map { it.toInt(16).toByte() }.toByteArray()
        val packet = ByteArray(6 + 16 * 6)
        for (i in 0 until 6) packet[i] = 0xFF.toByte()
        for (i in 0 until 16) {
            System.arraycopy(macBytes, 0, packet, 6 + i * 6, 6)
        }
        return packet
    }

    suspend fun sendMagicPacket(
        macAddress: String,
        broadcastIp: String = "255.255.255.255",
        port: Int = WOL_PORT,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val payload = buildMagicPacket(macAddress)
            val addr = InetAddress.getByName(broadcastIp)
            DatagramSocket().use { socket ->
                socket.broadcast = true
                socket.send(DatagramPacket(payload, payload.size, addr, port))
            }
        }
    }
}

/**
 * Android 11+ ADB `A_STLS` transport upgrade helper for `_adb-tls-connect._tcp`.
 * Sends `A_CNXN` / negotiates `A_STLS` (0x534C5453) and upgrades the plain TCP socket to TLS 1.3.
 */
object AdbStlsUpgrade {
    private const val TAG = "AdbStlsUpgrade"
    const val A_STLS = 0x534C5453
    const val A_STLS_VERSION = 0x01000000
    const val A_CNXN = 0x4E584E43
    const val A_AUTH = 0x48545541

    data class AdbHeader(
        val command: Int,
        val arg0: Int,
        val arg1: Int,
        val dataLength: Int,
        val dataCheck: Int,
        val magic: Int,
    )

    fun encodeHeader(command: Int, arg0: Int, arg1: Int, data: ByteArray = ByteArray(0)): ByteArray {
        val checksum = data.fold(0) { acc, b -> acc + (b.toInt() and 0xFF) }
        val buf = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN)
        buf.putInt(command)
        buf.putInt(arg0)
        buf.putInt(arg1)
        buf.putInt(data.size)
        buf.putInt(checksum)
        buf.putInt(command xor -1)
        return buf.array()
    }

    fun decodeHeader(raw: ByteArray): AdbHeader {
        require(raw.size >= 24) { "ADB header must be 24 bytes" }
        val buf = ByteBuffer.wrap(raw, 0, 24).order(ByteOrder.LITTLE_ENDIAN)
        return AdbHeader(buf.int, buf.int, buf.int, buf.int, buf.int, buf.int)
    }

    /** Upgrades an open ADB socket upon receiving an `A_STLS` challenge from adbd. */
    fun upgradeToTls13(
        plainSocket: Socket,
        host: String,
        port: Int,
        sslContext: SSLContext = buildTrustAllTlsContext(),
        timeoutMs: Int = 10_000,
    ): SSLSocket {
        plainSocket.outputStream.write(encodeHeader(A_STLS, A_STLS_VERSION, 0))
        plainSocket.outputStream.flush()
        val ssl = sslContext.socketFactory.createSocket(plainSocket, host, port, true) as SSLSocket
        ssl.soTimeout = timeoutMs
        ssl.enabledProtocols = ssl.supportedProtocols.filter { it == "TLSv1.3" || it == "TLSv1.2" }.toTypedArray()
        ssl.startHandshake()
        FaserfLogger.d(TAG, "Upgraded ADB socket to ${ssl.session.protocol} ($host:$port)")
        return ssl
    }

    /** Probes whether [host]:[port] speaks `A_STLS` (Android 11+ wireless debugging). */
    suspend fun probeSupportsStls(host: String, port: Int, timeoutMs: Int = 2_500): Boolean =
        withContext(Dispatchers.IO) {
            runCatching {
                Socket().use { sock ->
                    sock.soTimeout = timeoutMs
                    sock.connect(InetSocketAddress(host, port), timeoutMs)
                    val banner = "host::features=shell_v2,cmd,stat_v2\u0000".toByteArray(Charsets.UTF_8)
                    sock.outputStream.write(encodeHeader(A_CNXN, 0x01000001, 256 * 1024, banner))
                    sock.outputStream.write(banner)
                    sock.outputStream.flush()
                    val hdr = ByteArray(24)
                    var read = 0
                    while (read < 24) {
                        val n = sock.inputStream.read(hdr, read, 24 - read)
                        if (n <= 0) break
                        read += n
                    }
                    if (read < 24) false else decodeHeader(hdr).command == A_STLS
                }
            }.getOrDefault(false)
        }

    fun buildTrustAllTlsContext(): SSLContext {
        val trustAll = arrayOf<TrustManager>(
            object : X509TrustManager {
                override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
                override fun checkClientTrusted(chain: Array<X509Certificate>?, authType: String?) = Unit
                override fun checkServerTrusted(chain: Array<X509Certificate>?, authType: String?) = Unit
            },
        )
        return SSLContext.getInstance("TLS").apply { init(null, trustAll, SecureRandom()) }
    }
}
