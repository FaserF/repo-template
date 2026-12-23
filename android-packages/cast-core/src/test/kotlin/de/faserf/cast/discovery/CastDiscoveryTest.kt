package de.faserf.cast.discovery

import de.faserf.cast.protocol.CastProtocol
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CastDiscoveryTest {
    @Test
    fun manualPeerResolverParsesHostPortIpv6AndWebSocketUrls() {
        val bare = ManualCastPeerResolver.resolve("tv.local").getOrThrow()
        assertEquals("tv.local", bare.host)
        assertEquals(CastProtocol.DEFAULT_PORT, bare.port)
        assertEquals("/cast", bare.wsPath)
        assertEquals("ws://tv.local:${CastProtocol.DEFAULT_PORT}/cast", bare.webSocketUrl())

        val hostPort = ManualCastPeerResolver.resolve("192.0.2.10:50123", name = "Studio").getOrThrow()
        assertEquals("192.0.2.10", hostPort.host)
        assertEquals(50123, hostPort.port)
        assertEquals("Studio", hostPort.name)

        val ipv6 = ManualCastPeerResolver.resolve("[::1]:48641").getOrThrow()
        assertEquals("::1", ipv6.host)
        assertEquals(48641, ipv6.port)
        assertEquals(CastDiscoverySource.LOOPBACK, ipv6.source)
        assertEquals("ws://[::1]:48641/cast", ipv6.webSocketUrl())

        val wss = ManualCastPeerResolver.resolve("wss://cast.example.org:9443/custom").getOrThrow()
        assertEquals("cast.example.org", wss.host)
        assertEquals(9443, wss.port)
        assertEquals("/custom", wss.wsPath)
        assertEquals("wss://cast.example.org:9443/custom", wss.webSocketUrl(useTls = true))
    }

    @Test
    fun manualPeerResolverRejectsInvalidInputs() {
        assertTrue(ManualCastPeerResolver.resolve("   ").isFailure)
        assertTrue(ManualCastPeerResolver.resolve("http://example.org:8080/cast").isFailure)
        assertTrue(ManualCastPeerResolver.resolve("example.org:99999").isFailure)
    }

    @Test
    fun registryDeduplicatesAndPrunesExpiredNonManualEntries() {
        var now = 10_000L
        val registry = CastPeerRegistry(clockMs = { now })

        val manual = CastServiceAnnouncement("r1", "TV Manual", "192.0.2.10", source = CastDiscoverySource.MANUAL, discoveredAtMs = 9_000L)
        val mdns = CastServiceAnnouncement("r1", "TV Live", "192.0.2.11", source = CastDiscoverySource.MDNS, discoveredAtMs = 9_500L)
        val stale = CastServiceAnnouncement("r2", "Old Box", "192.0.2.12", source = CastDiscoverySource.MDNS, discoveredAtMs = 1_000L)

        registry.upsert(manual)
        registry.upsert(mdns)
        registry.upsert(stale)

        assertEquals(2, registry.peers.value.size)
        assertEquals("TV Live", registry.get("r1")?.name)

        // Advance time so r2 expires while manual entry r3 remains.
        val manualKeep = CastServiceAnnouncement("r3", "Pinned", "192.0.2.15", source = CastDiscoverySource.MANUAL, discoveredAtMs = 1_000L)
        registry.upsert(manualKeep)
        now = 20_000L
        val evicted = registry.pruneExpired(maxAgeMs = 12_000L)
        assertEquals(1, evicted)
        assertNull(registry.get("r2"))
        assertEquals("Pinned", registry.get("r3")?.name)
    }
}
