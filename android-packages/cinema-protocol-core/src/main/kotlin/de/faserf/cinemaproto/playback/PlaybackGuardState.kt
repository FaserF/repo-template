// SPDX-License-Identifier: MIT
package de.faserf.cinemaproto.playback

import java.util.concurrent.atomic.AtomicLong

/**
 * Cross-platform pure-JVM playback reliability guard (shared by Android & Desktop):
 * - Monotonic command-generation counter preventing stale async stream resolution / audio bleed
 * - Unavailable-track consecutive auto-skip cap preventing infinite skip loops
 * - Bounded LRU lyrics prefetch cache keyed by normalized (artist, title)
 */
class PlaybackGuardState<L>(
    private val maxCacheEntries: Int = 12,
    private val maxConsecutiveSkips: Int = 5,
) {
    private val generation = AtomicLong(0L)
    private var consecutiveSkips: Int = 0
    private val lyricsCache = object : LinkedHashMap<String, List<L>>(maxCacheEntries + 4, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<L>>?): Boolean =
            size > maxCacheEntries
    }

    fun nextGeneration(): Long = generation.incrementAndGet()
    fun currentGeneration(): Long = generation.get()
    fun isCurrentGeneration(gen: Long): Boolean = generation.get() == gen

    fun resetSkips() {
        consecutiveSkips = 0
    }

    fun shouldAutoSkip(queueSize: Int): Boolean {
        if (queueSize <= 1 || consecutiveSkips >= maxConsecutiveSkips) {
            consecutiveSkips = 0
            return false
        }
        consecutiveSkips++
        return true
    }

    fun cacheKey(artist: String, title: String): String =
        "${artist.trim().lowercase()}|${title.trim().lowercase()}"

    fun getCachedLyrics(artist: String, title: String): List<L> =
        synchronized(lyricsCache) { lyricsCache[cacheKey(artist, title)].orEmpty() }

    fun hasCachedLyrics(artist: String, title: String): Boolean =
        synchronized(lyricsCache) { lyricsCache.containsKey(cacheKey(artist, title)) }

    fun putCachedLyrics(artist: String, title: String, lines: List<L>) {
        if (lines.isEmpty()) return
        synchronized(lyricsCache) { lyricsCache[cacheKey(artist, title)] = lines }
    }
}
