package de.faserf.cast.discovery

import de.faserf.cast.protocol.CastProtocol

/** Mechanism through which a Cast receiver endpoint was discovered. */
enum class CastDiscoverySource {
    MDNS,
    MANUAL,
    TAILSCALE,
    LOOPBACK,
}

/** Advertised or manually entered Cast receiver service descriptor. */
data class CastServiceAnnouncement(
    val id: String,
    val name: String,
    val host: String,
    val port: Int = CastProtocol.DEFAULT_PORT,
    val wsPath: String = CastProtocol.DEFAULT_WS_PATH,
    val protocolVersion: Int = CastProtocol.PROTOCOL_VERSION,
    val capabilities: Set<String> = emptySet(),
    val deviceType: String = "receiver",
    val source: CastDiscoverySource = CastDiscoverySource.MANUAL,
    val discoveredAtMs: Long = System.currentTimeMillis(),
) {
    init {
        require(id.isNotBlank()) { "id must not be blank" }
        require(host.isNotBlank()) { "host must not be blank" }
        require(port in 1..65535) { "port must be in 1..65535, got $port" }
    }

    /** Normalized WebSocket endpoint URL, bracketing IPv6 literals per RFC 3986. */
    fun webSocketUrl(useTls: Boolean = false): String {
        val scheme = if (useTls) "wss" else "ws"
        val normalizedHost = if (host.contains(':') && !host.startsWith('[')) "[$host]" else host
        val normalizedPath = if (wsPath.startsWith('/')) wsPath else "/$wsPath"
        return "$scheme://$normalizedHost:$port$normalizedPath"
    }
}
