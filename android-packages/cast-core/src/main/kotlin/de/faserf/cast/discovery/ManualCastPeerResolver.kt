package de.faserf.cast.discovery

import de.faserf.cast.protocol.CastProtocol
import java.net.URI

/**
 * Parses manual IP/hostname/Tailscale Cast endpoints into [CastServiceAnnouncement].
 *
 * Accepted forms:
 * - `hostname` or `ipv4` (uses default port `48640` and path `/cast`)
 * - `host:port` or `[ipv6]:port`
 * - `ws://host:port/path` or `wss://host:port/path`
 */
object ManualCastPeerResolver {
    fun resolve(
        rawEndpoint: String,
        name: String? = null,
        id: String? = null,
        source: CastDiscoverySource = CastDiscoverySource.MANUAL,
    ): Result<CastServiceAnnouncement> = runCatching {
        val trimmed = rawEndpoint.trim()
        require(trimmed.isNotEmpty()) { "Endpoint must not be empty" }

        val uri = parseEndpointUri(trimmed)
        val scheme = uri.scheme?.lowercase()
        require(scheme == "ws" || scheme == "wss") { "Unsupported Cast scheme: $scheme" }

        val rawHost = uri.host ?: throw IllegalArgumentException("Missing host in endpoint: $trimmed")
        val host = rawHost.removeSurrounding("[", "]")
        val port = if (uri.port != -1) uri.port else CastProtocol.DEFAULT_PORT
        require(port in 1..65535) { "Invalid port: $port" }

        val path = uri.rawPath.takeUnless { it.isNullOrBlank() || it == "/" } ?: CastProtocol.DEFAULT_WS_PATH
        val effectiveSource = if (source == CastDiscoverySource.MANUAL && isLoopback(host)) {
            CastDiscoverySource.LOOPBACK
        } else {
            source
        }
        val effectiveId = id?.takeIf { it.isNotBlank() } ?: "manual:$host:$port$path"
        val effectiveName = name?.takeIf { it.isNotBlank() } ?: "$host:$port"

        CastServiceAnnouncement(
            id = effectiveId,
            name = effectiveName,
            host = host,
            port = port,
            wsPath = path,
            source = effectiveSource,
        )
    }

    private fun parseEndpointUri(trimmed: String): URI {
        if (trimmed.contains("://")) return URI(trimmed)
        val needsBrackets = trimmed.count { it == ':' } > 1 && !trimmed.startsWith('[')
        val candidate = if (needsBrackets) "ws://[$trimmed]" else "ws://$trimmed"
        return URI(candidate)
    }

    private fun isLoopback(host: String): Boolean =
        host.equals("localhost", ignoreCase = true) || host == "127.0.0.1" || host == "::1"
}
