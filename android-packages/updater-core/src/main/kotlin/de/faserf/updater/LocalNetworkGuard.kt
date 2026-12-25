// SPDX-License-Identifier: MIT
package de.faserf.updater

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.URI

/**
 * Android 17+ (`ACCESS_LOCAL_NETWORK`) helper for detecting self-hosted / LAN / overlay-network
 * update sources so the app can request permission instead of silently timing out.
 */
object LocalNetworkGuard {
    const val PERMISSION_ACCESS_LOCAL_NETWORK = "android.permission.ACCESS_LOCAL_NETWORK"

    private val PUBLIC_CODE_HOSTS = setOf(
        "github.com",
        "api.github.com",
        "raw.githubusercontent.com",
        "objects.githubusercontent.com",
        "gitlab.com",
        "codeberg.org",
    )

    fun needsPermission(context: Context): Boolean =
        Build.VERSION.SDK_INT >= 37 &&
            ContextCompat.checkSelfPermission(context, PERMISSION_ACCESS_LOCAL_NETWORK) !=
            PackageManager.PERMISSION_GRANTED

    /** Resolves host classification off the main thread. Returns true for LAN, mDNS, CGNAT, or ULA. */
    fun isLocalUrl(rawUrl: String): Boolean {
        val host = extractHost(rawUrl) ?: return false
        if (host.endsWith(".local", ignoreCase = true) || host.equals("localhost", ignoreCase = true)) {
            return true
        }
        if (host.lowercase() in PUBLIC_CODE_HOSTS) return false
        return runCatching {
            InetAddress.getAllByName(host).any(::isLocalAddress)
        }.getOrDefault(false)
    }

    /** Pure JVM-testable address classifier covering RFC1918, link-local, CGNAT (100.64/10), and IPv6 ULA. */
    fun isLocalAddress(address: InetAddress): Boolean {
        if (address.isLoopbackAddress || address.isSiteLocalAddress ||
            address.isLinkLocalAddress || address.isMulticastAddress
        ) {
            return true
        }
        val bytes = address.address
        return when (address) {
            is Inet4Address -> {
                val b0 = bytes[0].toInt() and 0xFF
                val b1 = bytes[1].toInt() and 0xFF
                val isCgnat = b0 == 100 && (b1 and 0xC0) == 64 // RFC 6598 shared-address / CGNAT /10
                val isBroadcast = bytes.all { (it.toInt() and 0xFF) == 0xFF }
                isCgnat || isBroadcast
            }
            is Inet6Address -> (bytes[0].toInt() and 0xFE) == 0xFC // ULA fc00::/7
            else -> false
        }
    }

    internal fun extractHost(rawUrl: String): String? = runCatching {
        val normalized = if (rawUrl.contains("://")) rawUrl else "http://$rawUrl"
        URI(normalized).host?.removePrefix("[")?.removeSuffix("]")?.takeIf { it.isNotBlank() }
    }.getOrNull()
}
