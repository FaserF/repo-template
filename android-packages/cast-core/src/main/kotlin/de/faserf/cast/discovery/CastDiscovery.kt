package de.faserf.cast.discovery

import kotlinx.coroutines.flow.StateFlow

/**
 * Platform-agnostic Cast receiver discovery contract.
 *
 * Android implementations wrap `NsdManager`; JVM Desktop implementations wrap `JmDNS`
 * or custom LAN/Tailscale resolvers, keeping `cast-core` free of platform dependencies.
 */
interface CastDiscovery {
    val peers: StateFlow<List<CastServiceAnnouncement>>
    fun start()
    fun stop()
    fun isRunning(): Boolean
}

/** Platform-agnostic DNS-SD advertisement hook for Cast receivers. */
interface CastServiceAdvertiser {
    fun advertise(announcement: CastServiceAnnouncement)
    fun withdraw()
}
