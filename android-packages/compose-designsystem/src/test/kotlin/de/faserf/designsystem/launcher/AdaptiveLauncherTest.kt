// SPDX-License-Identifier: MIT
package de.faserf.designsystem.launcher

import de.faserf.designsystem.adaptive.AdaptiveViewportCalculator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AdaptiveLauncherTest {
    @Test
    fun cacheNeverPoisonsNullDrawablesAndRecoversOnSubsequentLoad() {
        val cache = AdaptiveIconBitmapCache<String>(maxEntries = 16)
        val key = IconCacheKey.create(
            packageName = "com.example.late",
            componentName = "com.example.late/.Main",
            userSerial = 0L,
            shape = LauncherIconShape.SQUIRCLE,
            themed = false,
            targetPx = 144,
        )

        val miss = cache.getOrLoad(key) { null }
        assertNull(miss)
        assertEquals(0, cache.size())

        cache.putIfNotNull(key, null)
        assertEquals(0, cache.size())

        var loads = 0
        val loaded = cache.getOrLoad(key) {
            loads++
            "rendered_bitmap"
        }
        assertEquals("rendered_bitmap", loaded)
        assertEquals(1, cache.size())

        val hit = cache.getOrLoad(key) {
            loads++
            "should_not_reload"
        }
        assertEquals("rendered_bitmap", hit)
        assertEquals(1, loads)
    }

    @Test
    fun iconCacheKeyDifferentiatesAllFields() {
        val base = IconCacheKey.create(
            packageName = "com.example.app",
            componentName = "com.example.app/.Main",
            userSerial = 0L,
            shape = LauncherIconShape.SQUIRCLE,
            themed = false,
            bgTint = 0,
            fgTint = 0,
            targetPx = 144,
            hasProvidedDrawable = false,
        )
        assertNotEquals(base, base.copy(packageName = "com.example.other"))
        assertNotEquals(base, base.copy(componentName = "com.example.app/.Alt"))
        assertNotEquals(base, base.copy(userSerial = 10L))
        assertNotEquals(base, base.copy(shape = LauncherIconShape.CIRCLE))
        assertNotEquals(base, base.copy(shape = LauncherIconShape.ROUNDED_SQUARE))
        assertNotEquals(base, base.copy(shape = LauncherIconShape.TEARDROP))
        assertNotEquals(base, base.copy(themed = true))
        assertNotEquals(base, base.copy(bgTint = 0xFF112233.toInt()))
        assertNotEquals(base, base.copy(fgTint = 0xFFFFFFFF.toInt()))
        assertNotEquals(base, base.copy(quantizedPx = IconCacheKey.quantizePx(192)))
        assertNotEquals(base, base.copy(hasProvidedDrawable = true))
        assertEquals(144, IconCacheKey.quantizePx(140))
        assertEquals(144, IconCacheKey.quantizePx(144))
    }

    @Test
    fun badgeFormattingAndCellLayoutMetricsStayBounded() {
        assertEquals("", formatBadgeCount(0))
        assertEquals("", formatBadgeCount(-3))
        assertEquals("1", formatBadgeCount(1))
        assertEquals("99", formatBadgeCount(99))
        assertEquals("99+", formatBadgeCount(100))
        assertEquals("9+", formatBadgeCount(12, maxDisplay = 9))

        val phone = AdaptiveViewportCalculator.compute(412, 915, densityDpi = 420)
        val cell = phone.computeCellMetrics(availableWidthDp = 412f, availableHeightDp = 720f)
        assertTrue(cell.tileWidthDp >= cell.iconSizeDp)
        assertTrue(cell.badgeSizeDp in 12f..20f)
        assertTrue(cell.labelSp in 9.5f..12.5f)
        assertTrue(cell.targetIconBitmapPx in 112..288)
        assertEquals(LauncherIconShape.SQUIRCLE, LauncherIconShape.entries.first())
    }
}
