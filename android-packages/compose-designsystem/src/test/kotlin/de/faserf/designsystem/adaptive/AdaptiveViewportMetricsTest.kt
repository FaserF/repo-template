package de.faserf.designsystem.adaptive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AdaptiveViewportMetricsTest {
    @Test
    fun customDpiPhoneNeverFlipsToTv() {
        val m = AdaptiveViewportCalculator.compute(
            widthDp = 640,
            heightDp = 1280,
            densityDpi = 260,
            isTvHardware = false,
            formFactorOverride = "auto",
        )
        assertFalse(m.isTv)
        assertEquals(ViewportFormFactor.HIGH_DPI_PHONE_OR_FOLDABLE, m.formFactor)
        assertEquals(7, m.recommendedColumns)
        assertEquals(8, m.recommendedRows)
        assertEquals(7, m.recommendedDockSlots)
        assertEquals(3, m.bentoColumns)
    }

    @Test
    fun compactPhoneDefaultsToFourByFive() {
        val m = AdaptiveViewportCalculator.compute(
            widthDp = 392,
            heightDp = 852,
            densityDpi = 420,
            isTvHardware = false,
        )
        assertEquals(ViewportFormFactor.PHONE_PORTRAIT, m.formFactor)
        assertEquals(4, m.recommendedColumns)
        assertEquals(5, m.recommendedRows)
    }

    @Test
    fun landscapePhoneUsesSideDockRail() {
        val m = AdaptiveViewportCalculator.compute(
            widthDp = 852,
            heightDp = 392,
            densityDpi = 420,
            isTvHardware = false,
        )
        assertEquals(ViewportFormFactor.PHONE_LANDSCAPE, m.formFactor)
        assertTrue(m.useSideDockRail)
        assertTrue(m.bentoColumns >= 2)
    }

    @Test
    fun extremeManualEightByTenGridPreventsOverlap() {
        val m = AdaptiveViewportCalculator.compute(widthDp = 540, heightDp = 1080, densityDpi = 300)
        val cell = m.computeCellMetrics(
            availableWidthDp = 540f,
            availableHeightDp = 760f,
            overrideColumns = 8,
            overrideRows = 10,
            overrideDockSlots = 7,
            iconScale = 1.15f,
        )
        assertEquals(8, cell.columns)
        assertEquals(10, cell.rows)
        assertEquals(7, cell.dockSlots)
        assertTrue("icon ${cell.iconSizeDp} must fit cellHeight ${cell.cellHeightDp}", cell.iconSizeDp < cell.cellHeightDp)
        assertTrue("icon ${cell.iconSizeDp} must fit cellWidth ${cell.cellWidthDp}", cell.iconSizeDp < cell.cellWidthDp)
    }

    @Test
    fun tvHardwareAlwaysSelectsTv10Ft() {
        val m = AdaptiveViewportCalculator.compute(widthDp = 960, heightDp = 540, densityDpi = 320, isTvHardware = true)
        assertTrue(m.isTv)
        assertEquals(ViewportFormFactor.TV_10FT, m.formFactor)
        assertEquals(FaserfWindowSizeClass.EXPANDED, m.windowSizeClass)
        assertFalse(m.isFloatingBubbleViewport)
    }

    @Test
    fun classifiesMandatoryWindowSizeClasses() {
        assertEquals(FaserfWindowSizeClass.COMPACT, AdaptiveViewportCalculator.classifyWindowSizeClass(412))
        assertEquals(FaserfWindowSizeClass.MEDIUM, AdaptiveViewportCalculator.classifyWindowSizeClass(600))
        assertEquals(FaserfWindowSizeClass.EXPANDED, AdaptiveViewportCalculator.classifyWindowSizeClass(840))
        assertEquals(FaserfWindowSizeClass.LARGE, AdaptiveViewportCalculator.classifyWindowSizeClass(1280))
    }

    @Test
    fun detectsFoldableHingePostureAndDisablesTwoPaneInAppBubbles() {
        val hinge = HingeOcclusionRect(leftDp = 410f, topDp = 0f, widthDp = 28f, heightDp = 900f)
        val foldable = AdaptiveViewportCalculator.computeWithPosture(
            widthDp = 848,
            heightDp = 900,
            densityDpi = 420,
            foldPosture = FoldableHingePosture.BOOK_HALF_OPENED,
            hingeRectDp = hinge,
        )
        assertEquals(FaserfWindowSizeClass.EXPANDED, foldable.windowSizeClass)
        assertEquals(FoldableHingePosture.BOOK_HALF_OPENED, foldable.foldPosture)
        assertTrue(foldable.hingeRectDp?.isSeparating == true)
        assertTrue(foldable.supportsTwoPaneDetail)
        assertFalse(foldable.isFloatingBubbleViewport)

        val bubble = AdaptiveViewportCalculator.compute(widthDp = 380, heightDp = 500, densityDpi = 420)
        assertTrue(bubble.isFloatingBubbleViewport)
        assertFalse(bubble.supportsTwoPaneDetail)
    }

    @Test
    fun iconScaleStrictlyIncreasesAcrossPresetsOnStandardPhone() {
        val phone = AdaptiveViewportCalculator.compute(widthDp = 412, heightDp = 915, densityDpi = 420)
        listOf(4 to 5, 5 to 6).forEach { (cols, rows) ->
            val small = phone.computeCellMetrics(availableWidthDp = 384f, availableHeightDp = 640f, overrideColumns = cols, overrideRows = rows, iconScale = 0.8f).iconSizeDp
            val normal = phone.computeCellMetrics(availableWidthDp = 384f, availableHeightDp = 640f, overrideColumns = cols, overrideRows = rows, iconScale = 1.0f).iconSizeDp
            val large = phone.computeCellMetrics(availableWidthDp = 384f, availableHeightDp = 640f, overrideColumns = cols, overrideRows = rows, iconScale = 1.2f).iconSizeDp
            assertTrue("Expected $small < $normal < $large for ${cols}x$rows", small < normal && normal < large)
        }
    }
}
