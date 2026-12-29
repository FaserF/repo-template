// SPDX-License-Identifier: MIT
package de.faserf.designsystem.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Wave2MediaPrimitivesTest {
    @Test
    fun pullDownProgressClampsToUnitRange() {
        assertEquals(0f, pullDownProgress(-50f, 1000f), 0.0001f)
        assertEquals(0.25f, pullDownProgress(250f, 1000f), 0.0001f)
        assertEquals(1f, pullDownProgress(1600f, 1000f), 0.0001f)
    }

    @Test
    fun shouldDismissPullDownRespectsDistanceAndVelocityThresholds() {
        assertFalse(shouldDismissPullDown(0f, 2000f, 1000f))
        assertFalse(shouldDismissPullDown(120f, 300f, 1000f))
        assertTrue(shouldDismissPullDown(260f, 0f, 1000f))
        assertTrue(shouldDismissPullDown(64f, 1250f, 1000f))
    }

    @Test
    fun artworkLuminanceGuardDarkensBrightArtworkAndCanvasMoreThanDarkCover() {
        val dark = ArtworkLuminanceGuard.computeScrimSpec(0xFF0A0F1A.toInt(), 0xFF1E293B.toInt(), false)
        val bright = ArtworkLuminanceGuard.computeScrimSpec(0xFFFFFFFF.toInt(), 0xFFFDE68A.toInt(), false)
        val brightCanvas = ArtworkLuminanceGuard.computeScrimSpec(0xFFFFFFFF.toInt(), 0xFFFDE68A.toInt(), true)

        assertFalse(dark.needsDarkening)
        assertTrue(bright.needsDarkening)
        assertTrue(bright.overlayDimAlpha > dark.overlayDimAlpha)
        assertTrue(bright.bottomScrimAlpha > dark.bottomScrimAlpha)
        assertTrue(brightCanvas.overlayDimAlpha > bright.overlayDimAlpha)
    }

    @Test
    fun resolveTrackSwipeActionMapsLeftAndRightThresholds() {
        assertEquals(TrackSwipeAction.NONE, resolveTrackSwipeAction(0f, 88f))
        assertEquals(TrackSwipeAction.NONE, resolveTrackSwipeAction(87f, 88f))
        assertEquals(TrackSwipeAction.PLAY_NEXT, resolveTrackSwipeAction(90f, 88f))
        assertEquals(TrackSwipeAction.ADD_TO_QUEUE, resolveTrackSwipeAction(-92f, 88f))
    }

    @Test
    fun computeDpadSeekTargetClampsInsideTrackBounds() {
        assertEquals(0L, computeDpadSeekTarget(4_000L, 120_000L, -10_000L))
        assertEquals(35_000L, computeDpadSeekTarget(25_000L, 120_000L, 10_000L))
        assertEquals(120_000L, computeDpadSeekTarget(110_000L, 120_000L, 30_000L))
    }
}
