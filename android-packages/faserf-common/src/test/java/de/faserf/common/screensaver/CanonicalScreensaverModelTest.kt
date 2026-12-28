// SPDX-License-Identifier: MIT
package de.faserf.common.screensaver

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CanonicalScreensaverModelTest {
    @Test
    fun withPlaceholdersKeepsIdenticalSlotsAndFillsDashes() {
        val snap = CanonicalScreensaverModel.withPlaceholders(null, german = true)
        assertEquals(4, snap.hourlySlots.size)
        assertEquals(4, snap.homeTiles.size)
        assertEquals(4, snap.kpis.size)
        assertEquals("-", snap.weatherTemp)
        assertEquals("-", snap.mediaTitle)
        assertTrue(snap.hourlySlots.all { it.tempLabel == "-" && it.hourLabel == "-" })
        assertTrue(snap.homeTiles.all { it.value == "-" })
        assertTrue(snap.kpis.all { it.value == "-" })
    }

    @Test
    fun helpersNormalizeUnknownAndComputeBurnInShift() {
        assertEquals("-", CanonicalScreensaverFormat.valueOrPlaceholder("unknown"))
        assertEquals("-", CanonicalScreensaverFormat.valueOrPlaceholder("unavailable"))
        assertEquals("21°C", CanonicalScreensaverFormat.valueOrPlaceholder("21", "°C"))
        val (dx, dy) = CanonicalScreensaverFormat.burnInShiftPx(2L, 10f)
        assertTrue(kotlin.math.abs(dx) <= 10f && kotlin.math.abs(dy) <= 10f)
    }
}
