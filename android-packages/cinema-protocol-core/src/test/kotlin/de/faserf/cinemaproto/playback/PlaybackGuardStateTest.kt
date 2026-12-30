// SPDX-License-Identifier: MIT
package de.faserf.cinemaproto.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackGuardStateTest {
    @Test
    fun generationGuardRejectsStaleCommands() {
        val guard = PlaybackGuardState<String>()
        val g1 = guard.nextGeneration()
        assertTrue(guard.isCurrentGeneration(g1))
        val g2 = guard.nextGeneration()
        assertFalse(guard.isCurrentGeneration(g1))
        assertTrue(guard.isCurrentGeneration(g2))
    }

    @Test
    fun autoSkipCapsConsecutiveSkipsAndResets() {
        val guard = PlaybackGuardState<String>(maxConsecutiveSkips = 3)
        assertFalse(guard.shouldAutoSkip(queueSize = 1))
        assertTrue(guard.shouldAutoSkip(queueSize = 5))
        assertTrue(guard.shouldAutoSkip(queueSize = 5))
        assertTrue(guard.shouldAutoSkip(queueSize = 5))
        assertFalse(guard.shouldAutoSkip(queueSize = 5))
        guard.resetSkips()
        assertTrue(guard.shouldAutoSkip(queueSize = 5))
    }

    @Test
    fun lyricsCacheEnforcesLruBound() {
        val guard = PlaybackGuardState<String>(maxCacheEntries = 2)
        guard.putCachedLyrics("Artist A", "Song 1", listOf("L1"))
        guard.putCachedLyrics("Artist B", "Song 2", listOf("L2"))
        assertEquals(listOf("L1"), guard.getCachedLyrics("artist a", "song 1"))
        guard.putCachedLyrics("Artist C", "Song 3", listOf("L3"))
        assertTrue(guard.hasCachedLyrics("Artist A", "Song 1"))
        assertFalse(guard.hasCachedLyrics("Artist B", "Song 2"))
        assertTrue(guard.hasCachedLyrics("Artist C", "Song 3"))
    }
}
