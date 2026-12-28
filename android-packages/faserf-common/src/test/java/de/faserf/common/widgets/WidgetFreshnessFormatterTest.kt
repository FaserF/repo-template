// SPDX-License-Identifier: MIT
package de.faserf.common.widgets

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WidgetFreshnessFormatterTest {
    @Test
    fun formatsRelativeAgeEnAndDe() {
        val now = 1_000_000_000L
        assertEquals("Just now", WidgetFreshnessFormatter.formatRelativeAge(now - 20_000L, german = false, now))
        assertEquals("Gerade eben", WidgetFreshnessFormatter.formatRelativeAge(now - 20_000L, german = true, now))
        assertEquals("5m ago", WidgetFreshnessFormatter.formatRelativeAge(now - 300_000L, german = false, now))
        assertEquals("vor 5 Min.", WidgetFreshnessFormatter.formatRelativeAge(now - 300_000L, german = true, now))
        assertEquals("2h ago", WidgetFreshnessFormatter.formatRelativeAge(now - 7_200_000L, german = false, now))
        assertEquals("vor 2 Std.", WidgetFreshnessFormatter.formatRelativeAge(now - 7_200_000L, german = true, now))
        assertEquals("3d ago", WidgetFreshnessFormatter.formatRelativeAge(now - 259_200_000L, german = false, now))
        assertEquals("vor 3 T.", WidgetFreshnessFormatter.formatRelativeAge(now - 259_200_000L, german = true, now))
        assertEquals("", WidgetFreshnessFormatter.formatRelativeAge(0L, german = false, now))
    }

    @Test
    fun detectsStaleThreshold() {
        val now = 2_000_000L
        assertFalse(WidgetFreshnessFormatter.isStale(0L, now))
        assertFalse(WidgetFreshnessFormatter.isStale(now - 5L * 60_000L, now))
        assertTrue(WidgetFreshnessFormatter.isStale(now - 11L * 60_000L, now))
    }
}
