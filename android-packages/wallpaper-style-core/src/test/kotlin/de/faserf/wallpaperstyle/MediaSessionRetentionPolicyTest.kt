// SPDX-License-Identifier: MIT
package de.faserf.wallpaperstyle

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaSessionRetentionPolicyTest {
    private val config = MediaSessionRetentionConfig(
        pauseGraceMs = 15L * 60_000L,
        stopGraceMs = 5L * 60_000L,
    )

    @Test
    fun `paused session stays retained for 15 minutes and expires afterwards`() {
        val paused = MediaSessionCandidate(
            packageName = "com.spotify.tv.android",
            title = "Night Drive",
            artist = "Kavinsky",
            state = MediaPlaybackStatus.PAUSED,
            positionMs = 42_000L,
            durationMs = 240_000L,
        )
        val initial = MediaSessionRetentionPolicy.reconcile(null, paused, null, nowMs = 1_000L, config = config)
        assertNotNull(initial)
        assertTrue(initial!!.isRetained)
        assertFalse(initial.isResumableFromRetention)

        // App switches to launcher and momentarily destroys session.
        val heldAt10Min = MediaSessionRetentionPolicy.reconcile(
            previous = initial,
            incoming = null,
            dismissedFingerprint = null,
            nowMs = 1_000L + 10L * 60_000L,
            config = config,
        )
        assertNotNull(heldAt10Min)
        assertTrue(heldAt10Min!!.isRetained)
        assertTrue(heldAt10Min.isResumableFromRetention)
        assertEquals("Night Drive", heldAt10Min.candidate.title)
        assertEquals(MediaPlaybackStatus.PAUSED, heldAt10Min.candidate.state)

        // Past 15 min grace -> expires cleanly.
        val expired = MediaSessionRetentionPolicy.reconcile(
            previous = heldAt10Min,
            incoming = null,
            dismissedFingerprint = null,
            nowMs = 1_000L + 15L * 60_000L + 1L,
            config = config,
        )
        assertNull(expired)
    }

    @Test
    fun `stopped session stays retained for 5 minutes with resumable flag`() {
        val stopped = MediaSessionCandidate(
            packageName = "org.jellyfin.androidtv",
            title = "Dune Part Two",
            state = MediaPlaybackStatus.STOPPED,
            positionMs = 120_000L,
        )
        val retained = MediaSessionRetentionPolicy.reconcile(null, stopped, null, nowMs = 5_000L, config = config)
        assertNotNull(retained)
        assertTrue(retained!!.isRetained)
        assertTrue(retained.isResumableFromRetention)

        val stillAlive = MediaSessionRetentionPolicy.reconcile(retained, null, null, nowMs = 5_000L + 4L * 60_000L, config = config)
        assertNotNull(stillAlive)

        val expired = MediaSessionRetentionPolicy.reconcile(stillAlive, null, null, nowMs = 5_000L + 5L * 60_000L + 1L, config = config)
        assertNull(expired)
    }

    @Test
    fun `selectPreferredIndex picks paused controller with metadata over empty idle session`() {
        val emptyIdle = MediaSessionCandidate(packageName = "com.example.empty", title = "", state = MediaPlaybackStatus.IDLE)
        val pausedMusic = MediaSessionCandidate(packageName = "com.spotify.music", title = "Song", state = MediaPlaybackStatus.PAUSED)
        assertEquals(1, MediaSessionRetentionPolicy.selectPreferredIndex(listOf(emptyIdle, pausedMusic)))
    }

    @Test
    fun `dismiss hides matching paused track and clears on resume or new track`() {
        val trackA = MediaSessionCandidate(packageName = "com.spotify.music", title = "Track A", artist = "Artist", state = MediaPlaybackStatus.PAUSED)
        val fpA = trackA.fingerprint

        assertNull(MediaSessionRetentionPolicy.reconcile(null, trackA, fpA, nowMs = 1_000L, config = config))
        assertFalse(MediaSessionRetentionPolicy.shouldClearDismissal(fpA, trackA))

        val resumedA = trackA.copy(state = MediaPlaybackStatus.PLAYING)
        assertTrue(MediaSessionRetentionPolicy.shouldClearDismissal(fpA, resumedA))
        assertNotNull(MediaSessionRetentionPolicy.reconcile(null, resumedA, fpA, nowMs = 2_000L, config = config))

        val trackB = trackA.copy(title = "Track B")
        assertTrue(MediaSessionRetentionPolicy.shouldClearDismissal(fpA, trackB))
    }

    @Test
    fun `computeEffectiveProgressMs clamps to duration`() {
        assertEquals(15_000L, MediaSessionRetentionPolicy.computeEffectiveProgressMs(10_000L, 60_000L, true, 5_000L))
        assertEquals(60_000L, MediaSessionRetentionPolicy.computeEffectiveProgressMs(58_000L, 60_000L, true, 5_000L))
        assertEquals(10_000L, MediaSessionRetentionPolicy.computeEffectiveProgressMs(10_000L, 60_000L, false, 5_000L))
    }
}
