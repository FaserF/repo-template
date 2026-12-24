package de.faserf.cast.crypto

import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress

/**
 * Classifies a peer transport address to enforce local-vs-remote approval rules.
 *
 * - [HOME_LAN]: RFC1918 private LAN (`10/8`, `172.16/12`, `192.168/16`), loopback, link-local,
 *   and IPv6 ULA (`fc00::/7`). Auto-trust is permitted when the shared hub fingerprint matches.
 * - [REMOTE_WAN]: RFC6598 CGNAT (`100.64.0.0/10`) and any public/unrecognized address.
 *   Always requires explicit receiver approval before executing a `Load` command.
 */
enum class TrustZone {
    HOME_LAN,
    REMOTE_WAN,
}

object TrustZonePolicy {
    fun classify(remoteAddress: String?): TrustZone {
        val host = extractHost(remoteAddress) ?: return TrustZone.REMOTE_WAN
        if (host.equals("localhost", ignoreCase = true)) return TrustZone.HOME_LAN
        val addr = parseLiteralIp(host) ?: return TrustZone.REMOTE_WAN
        return classify(addr)
    }

    fun classify(address: InetAddress): TrustZone = when (address) {
        is Inet4Address -> classifyIpv4(address.address)
        is Inet6Address -> classifyIpv6(address.address)
        else -> TrustZone.REMOTE_WAN
    }

    /**
     * Returns `true` when explicit user approval is required before trusting a peer or executing `Load`.
     */
    fun requiresExplicitApproval(
        remoteAddress: String?,
        hubFingerprintMatches: Boolean,
    ): Boolean = when (classify(remoteAddress)) {
        TrustZone.REMOTE_WAN -> true
        TrustZone.HOME_LAN -> !hubFingerprintMatches
    }

    private fun classifyIpv4(octets: ByteArray): TrustZone {
        if (octets.size != 4) return TrustZone.REMOTE_WAN
        val b0 = octets[0].toInt() and 0xFF
        val b1 = octets[1].toInt() and 0xFF

        // RFC6598 CGNAT 100.64.0.0/10 -> always REMOTE_WAN.
        if (b0 == 100 && (b1 and 0xC0) == 64) return TrustZone.REMOTE_WAN

        // Loopback 127.0.0.0/8.
        if (b0 == 127) return TrustZone.HOME_LAN
        // Link-local 169.254.0.0/16.
        if (b0 == 169 && b1 == 254) return TrustZone.HOME_LAN
        // RFC1918: 10.0.0.0/8, 172.16.0.0/12, 192.168.0.0/16.
        if (b0 == 10) return TrustZone.HOME_LAN
        if (b0 == 172 && b1 in 16..31) return TrustZone.HOME_LAN
        if (b0 == 192 && b1 == 168) return TrustZone.HOME_LAN

        return TrustZone.REMOTE_WAN
    }

    private fun classifyIpv6(bytes: ByteArray): TrustZone {
        if (bytes.size != 16) return TrustZone.REMOTE_WAN

        // IPv4-mapped IPv6 address (::ffff:a.b.c.d).
        val isIpv4Mapped = (0 until 10).all { bytes[it].toInt() == 0 } &&
            (bytes[10].toInt() and 0xFF) == 0xFF &&
            (bytes[11].toInt() and 0xFF) == 0xFF
        if (isIpv4Mapped) {
            return classifyIpv4(bytes.copyOfRange(12, 16))
        }

        // Loopback ::1.
        val isLoopback = (0 until 15).all { bytes[it].toInt() == 0 } && bytes[15].toInt() == 1
        if (isLoopback) return TrustZone.HOME_LAN

        val b0 = bytes[0].toInt() and 0xFF
        val b1 = bytes[1].toInt() and 0xFF
        // Link-local fe80::/10.
        if (b0 == 0xFE && (b1 and 0xC0) == 0x80) return TrustZone.HOME_LAN
        // Unique Local Address fc00::/7.
        if ((b0 and 0xFE) == 0xFC) return TrustZone.HOME_LAN

        return TrustZone.REMOTE_WAN
    }

    private fun extractHost(raw: String?): String? {
        val trimmed = raw?.trim()?.removePrefix("/")?.takeIf { it.isNotEmpty() } ?: return null
        val bracketed = if (trimmed.startsWith("[")) {
            val end = trimmed.indexOf(']')
            if (end > 1) trimmed.substring(1, end) else trimmed.trim('[', ']')
        } else {
            val colons = trimmed.count { it == ':' }
            if (colons == 1) trimmed.substringBefore(':') else trimmed
        }
        return bracketed.substringBefore('%').trim().takeIf { it.isNotEmpty() }
    }

    private fun parseLiteralIp(host: String): InetAddress? {
        val isIpv4Literal = host.all { it.isDigit() || it == '.' } && host.count { it == '.' } == 3
        val isIpv6Literal = host.contains(':')
        if (!isIpv4Literal && !isIpv6Literal) return null
        return runCatching { InetAddress.getByName(host) }.getOrNull()
    }
}
