// SPDX-License-Identifier: MIT
package de.faserf.widgetui

import de.faserf.common.widgets.WidgetDensity
import de.faserf.common.widgets.WidgetHealth
import de.faserf.common.widgets.WidgetShapePreset
import de.faserf.common.widgets.WidgetStackEntry
import org.junit.Assert.assertEquals
import org.junit.Test

class WidgetUiLogicTest {
    @Test
    fun styleResolverReturnsExpectedRadiiAndPadding() {
        assertEquals(28f, WidgetStyleResolver.cornerRadiusDp(WidgetShapePreset.EXPRESSIVE_ROUNDED, isHero = true), 0.01f)
        assertEquals(16f, WidgetStyleResolver.cornerRadiusDp(WidgetShapePreset.SOFT_RECT, isHero = false), 0.01f)
        assertEquals(10f to 8f, WidgetStyleResolver.defaultPaddingDp(WidgetDensity.COMPACT, isHero = false))
    }

    @Test
    fun stackRankerPrioritizesUrgentThenWarnAndRespectsCooldown() {
        val entries = listOf(
            WidgetStackEntry("WEATHER"),
            WidgetStackEntry("DBF_DEPARTURES"),
            WidgetStackEntry("LIVE_UPDATES"),
        )
        val selected = WidgetStackRanker.selectPriorityIndex(
            entries = entries,
            healthByEntryIndex = mapOf(1 to WidgetHealth.WARN),
            urgentIndices = setOf(2),
            currentIndex = 0,
            manualOverrideUntilMs = 1_000L,
            nowMs = 5_000L,
        )
        assertEquals(2, selected)

        val respected = WidgetStackRanker.selectPriorityIndex(
            entries = entries,
            healthByEntryIndex = mapOf(1 to WidgetHealth.WARN),
            urgentIndices = setOf(2),
            currentIndex = 0,
            manualOverrideUntilMs = 10_000L,
            nowMs = 5_000L,
        )
        assertEquals(0, respected)
    }
}
