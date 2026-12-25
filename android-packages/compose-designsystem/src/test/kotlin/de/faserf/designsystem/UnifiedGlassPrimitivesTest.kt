// SPDX-License-Identifier: MIT
package de.faserf.designsystem

import de.faserf.designsystem.audio.WaveformBarGenerator
import de.faserf.designsystem.audio.WaveformSkipSegment
import de.faserf.designsystem.player.ProOsdFormatters
import de.faserf.designsystem.shell.FloatingPillMinimizePolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UnifiedGlassPrimitivesTest {
    @Test
    fun `floating pill minimize policy obeys thresholds and forceVisible`() {
        assertFalse(FloatingPillMinimizePolicy.nextMinimized(false, 10f))
        assertTrue(FloatingPillMinimizePolicy.nextMinimized(false, 48f))
        assertTrue(FloatingPillMinimizePolicy.nextMinimized(true, -5f))
        assertFalse(FloatingPillMinimizePolicy.nextMinimized(true, -25f))
        assertFalse(FloatingPillMinimizePolicy.nextMinimized(true, 100f, forceVisible = true))
    }

    @Test
    fun `drag scrub index and lens stretch stay clamped`() {
        assertEquals(0, FloatingPillMinimizePolicy.indexForDragX(-10f, 400f, 4))
        assertEquals(1, FloatingPillMinimizePolicy.indexForDragX(150f, 400f, 4))
        assertEquals(3, FloatingPillMinimizePolicy.indexForDragX(999f, 400f, 4))
        assertEquals(1.0f, FloatingPillMinimizePolicy.lensStretchX(0f), 0.001f)
        assertTrue(FloatingPillMinimizePolicy.lensStretchX(1f) > 1.05f)
    }

    @Test
    fun `waveform bar generator is deterministic and maps skip segments`() {
        val a = WaveformBarGenerator.generate("track-alpha", 48)
        val b = WaveformBarGenerator.generate("track-alpha", 48)
        assertEquals(48, a.size)
        assertEquals(a[10], b[10], 0.0001f)
        assertTrue(a.all { it in 0.16f..1.0f })

        val segs = listOf(WaveformSkipSegment(startMs = 20_000L, endMs = 40_000L, label = "Sponsor"))
        assertNull(WaveformBarGenerator.segmentForFraction(0.1f, 100_000L, segs))
        assertNotNull(WaveformBarGenerator.segmentForFraction(0.3f, 100_000L, segs))
        assertEquals("Sponsor", WaveformBarGenerator.segmentForFraction(0.3f, 100_000L, segs)?.label)
        assertEquals("1:05:09", WaveformBarGenerator.formatDuration(3_909_000L))
        assertEquals("3:05", WaveformBarGenerator.formatDuration(185_000L))
    }

    @Test
    fun `pro osd formatters compute finish time and offsets`() {
        assertNull(ProOsdFormatters.formatEndsAt(1_000_000L, 10_000L, 0L))
        val endLabel = ProOsdFormatters.formatEndsAt(1_000_000L, 0L, 3_600_000L, speed = 1f)
        assertNotNull(endLabel)
        assertEquals(5, endLabel!!.length)
        assertEquals("0 ms", ProOsdFormatters.formatOffsetMs(0))
        assertEquals("+150 ms", ProOsdFormatters.formatOffsetMs(150))
        assertEquals("-200 ms", ProOsdFormatters.formatOffsetMs(-200))
    }
}
