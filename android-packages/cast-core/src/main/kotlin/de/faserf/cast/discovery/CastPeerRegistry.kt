package de.faserf.cast.discovery

import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Thread-safe registry merging Cast receivers from mDNS, manual entry, and Tailscale sources.
 * Deduplicates by receiver [CastServiceAnnouncement.id] and supports TTL pruning.
 */
class CastPeerRegistry(
    private val clockMs: () -> Long = { System.currentTimeMillis() },
) {
    private val entries = ConcurrentHashMap<String, CastServiceAnnouncement>()
    private val _peers = MutableStateFlow<List<CastServiceAnnouncement>>(emptyList())
    val peers: StateFlow<List<CastServiceAnnouncement>> = _peers.asStateFlow()

    fun upsert(announcement: CastServiceAnnouncement) {
        entries.compute(announcement.id) { _, existing ->
            when {
                existing == null -> announcement
                shouldReplace(existing, announcement) -> announcement
                else -> existing
            }
        }
        publish()
    }

    fun upsertAll(announcements: Collection<CastServiceAnnouncement>) {
        if (announcements.isEmpty()) return
        announcements.forEach { announcement ->
            entries.compute(announcement.id) { _, existing ->
                when {
                    existing == null -> announcement
                    shouldReplace(existing, announcement) -> announcement
                    else -> existing
                }
            }
        }
        publish()
    }

    fun remove(peerId: String): Boolean {
        val removed = entries.remove(peerId) != null
        if (removed) publish()
        return removed
    }

    fun get(peerId: String): CastServiceAnnouncement? = entries[peerId]

    /** Removes non-manual entries older than [maxAgeMs]. Returns count of evicted entries. */
    fun pruneExpired(maxAgeMs: Long): Int {
        val cutoff = clockMs() - maxAgeMs
        var evicted = 0
        val iterator = entries.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next().value
            if (entry.source != CastDiscoverySource.MANUAL && entry.discoveredAtMs < cutoff) {
                iterator.remove()
                evicted++
            }
        }
        if (evicted > 0) publish()
        return evicted
    }

    fun clear() {
        entries.clear()
        publish()
    }

    private fun shouldReplace(
        existing: CastServiceAnnouncement,
        candidate: CastServiceAnnouncement,
    ): Boolean {
        // Prefer live mDNS/Loopback updates over stale manual placeholders, or newer timestamps.
        if (candidate.discoveredAtMs >= existing.discoveredAtMs) return true
        return existing.source == CastDiscoverySource.MANUAL && candidate.source == CastDiscoverySource.MDNS
    }

    private fun publish() {
        _peers.value = entries.values.sortedWith(compareBy({ it.name.lowercase() }, { it.id }))
    }
}
