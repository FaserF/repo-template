// SPDX-License-Identifier: MIT
package de.faserf.widgetglance

import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Android18GlanceCompatTest {
    @Test
    fun downsamplesOversizedBitmapsWithinBudget() {
        val (w, h) = Android18GlanceCompat.computeSafeDimensions(widthPx = 2000, heightPx = 1000)
        assertTrue(w <= Android18GlanceCompat.DEFAULT_MAX_EDGE_PX)
        assertTrue(h <= Android18GlanceCompat.DEFAULT_MAX_EDGE_PX)
        assertTrue(w * h * 4 <= Android18GlanceCompat.DEFAULT_MAX_BYTES)
    }

    @Test
    fun keepsSmallBitmapsUnchanged() {
        val (w, h) = Android18GlanceCompat.computeSafeDimensions(widthPx = 128, heightPx = 128)
        assertEquals(128, w)
        assertEquals(128, h)
    }

    @Test
    fun responsiveBreakpointsClassifySizesAccurately() {
        assertTrue(FaserfGlanceBreakpoints.isCompactWidth(DpSize(160.dp, 90.dp)))
        assertFalse(FaserfGlanceBreakpoints.isCompactWidth(DpSize(220.dp, 90.dp)))
        assertTrue(FaserfGlanceBreakpoints.isWide(DpSize(260.dp, 110.dp)))
        assertTrue(FaserfGlanceBreakpoints.isTall(DpSize(260.dp, 200.dp)))
    }
}
