// SPDX-License-Identifier: MIT
package de.faserf.plugin

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.URI

/**
 * Shared SSRF, redirect, IP-range, and bounded-body-read helpers for sandboxed plugin HTTP calls.
 */
object PluginHttpSecurity {
    private const val STREAM_CHUNK_BYTES = 8 * 1024

    fun readBoundedBytes(stream: InputStream?, maxPayloadBytes: Int): ByteArray {
        if (stream == null) return ByteArray(0)
        val out = ByteArrayOutputStream(minOf(maxPayloadBytes, STREAM_CHUNK_BYTES))
        val buf = ByteArray(STREAM_CHUNK_BYTES)
        var total = 0
        while (true) {
            val read = stream.read(buf)
            if (read <= 0) break
            total += read
            if (total > maxPayloadBytes) {
                throw PluginSecurityException("HTTP response exceeds max payload cap ($maxPayloadBytes bytes)")
            }
            out.write(buf, 0, read)
        }
        return out.toByteArray()
    }

    fun isBlockedHost(host: String, allowPrivateNetwork: Boolean = false): Boolean {
        val clean = host.trim('[', ']').lowercase()
        if (clean.isEmpty() ||
            clean == "localhost" ||
            clean.endsWith(".localhost") ||
            clean == "metadata.google.internal" ||
            clean == "metadata.goog" ||
            clean == "fd00:ec2::254" ||
            clean == "169.254.169.254" ||
            clean.startsWith("169.254.")
        ) {
            return true
        }
        val literal = parseIpLiteralOrNull(clean) ?: return false
        return isBlockedAddress(literal, allowPrivateNetwork = allowPrivateNetwork)
    }

    fun isBlockedAddress(addr: InetAddress, allowPrivateNetwork: Boolean = false): Boolean {
        if (addr.isAnyLocalAddress || addr.isLoopbackAddress || addr.isLinkLocalAddress || addr.isMulticastAddress) {
            return true
        }
        return when (addr) {
            is Inet4Address -> isBlockedIpv4Bytes(addr.address, allowPrivateNetwork = allowPrivateNetwork)
            is Inet6Address -> {
                val bytes = addr.address
                val first = bytes[0].toInt() and 0xFF
                // Always block AWS EC2 IPv6 metadata address fd00:ec2::254
                if (addr.hostAddress?.lowercase()?.startsWith("fd00:ec2::") == true) return true
                // ULA fc00::/7 — allowed only with explicit private-network permission
                if ((first and 0xFE) == 0xFC) return !allowPrivateNetwork
                // IPv4-mapped IPv6 ::ffff:0:0/96
                val isMapped = (0..9).all { bytes[it].toInt() == 0 } &&
                    (bytes[10].toInt() and 0xFF) == 0xFF &&
                    (bytes[11].toInt() and 0xFF) == 0xFF
                if (isMapped) {
                    return isBlockedIpv4Bytes(bytes.copyOfRange(12, 16), allowPrivateNetwork = allowPrivateNetwork)
                }
                // NAT64 64:ff9b::/96
                val isNat64 = (bytes[0].toInt() and 0xFF) == 0x00 && (bytes[1].toInt() and 0xFF) == 0x64 &&
                    (bytes[2].toInt() and 0xFF) == 0xFF && (bytes[3].toInt() and 0xFF) == 0x9B &&
                    (4..11).all { bytes[it].toInt() == 0 }
                if (isNat64) return isBlockedIpv4Bytes(bytes.copyOfRange(12, 16), allowPrivateNetwork = allowPrivateNetwork)
                false
            }
            else -> false
        }
    }

    fun assertResolvedHostSafe(
        rawUrl: String,
        allowPrivateNetwork: Boolean = false,
        resolver: (String) -> Array<InetAddress> = InetAddress::getAllByName,
    ) {
        val uri = try {
            URI(rawUrl.trim())
        } catch (err: IllegalArgumentException) {
            throw PluginSecurityException("Invalid URL: ${err.message}")
        }
        val scheme = uri.scheme?.lowercase()
        if (scheme != "http" && scheme != "https") {
            throw PluginSecurityException("Disallowed URL scheme: '$scheme'")
        }
        if (!uri.userInfo.isNullOrEmpty()) {
            throw PluginSecurityException("URL userinfo is not allowed")
        }
        val host = uri.host?.trim('[', ']') ?: throw PluginSecurityException("URL missing host")
        if (isBlockedHost(host, allowPrivateNetwork = allowPrivateNetwork)) {
            throw PluginSecurityException("Blocked internal/metadata host: '$host'")
        }
        val addrs = try {
            resolver(host)
        } catch (_: Exception) {
            return
        }
        for (addr in addrs) {
            if (isBlockedAddress(addr, allowPrivateNetwork = allowPrivateNetwork)) {
                throw PluginSecurityException("Host '$host' resolves to blocked internal address")
            }
        }
    }

    private fun isBlockedIpv4Bytes(b: ByteArray, allowPrivateNetwork: Boolean = false): Boolean {
        if (b.size != 4) return true
        val o0 = b[0].toInt() and 0xFF
        val o1 = b[1].toInt() and 0xFF
        return when {
            o0 == 0 -> true
            o0 == 127 -> true
            o0 == 169 && o1 == 254 -> true // Link-local & cloud metadata — always blocked
            o0 == 10 -> !allowPrivateNetwork
            o0 == 100 && o1 in 64..127 -> !allowPrivateNetwork // CGNAT / overlay mesh
            o0 == 172 && o1 in 16..31 -> !allowPrivateNetwork
            o0 == 192 && o1 == 168 -> !allowPrivateNetwork
            else -> false
        }
    }

    private fun parseIpLiteralOrNull(host: String): InetAddress? {
        val isIpv4 = host.matches(Regex("""\d{1,3}(?:\.\d{1,3}){3}"""))
        val isIpv6 = host.contains(':')
        if (!isIpv4 && !isIpv6) return null
        return try {
            InetAddress.getByName(host)
        } catch (_: Exception) {
            null
        }
    }
}
