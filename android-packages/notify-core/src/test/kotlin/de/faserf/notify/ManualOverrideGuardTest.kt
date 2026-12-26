// SPDX-License-Identifier: MIT
package de.faserf.notify

import de.faserf.notify.eyecare.ManualOverrideGuard
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ManualOverrideGuardTest {
    private val fourHoursMs = 4L * 3_600_000L

    @Test
    fun `external drift triggers yield within same boundary and cooldown`() {
        val guard = ManualOverrideGuard(defaultCooldownMs = fourHoursMs)
        val t0 = 1_000_000L

        assertFalse(guard.shouldYieldToManual("grayscale", "0", "wind_down", t0))
        guard.recordAutomationWrite("grayscale", "1", "wind_down")

        // Still matches automation write -> no yield
        assertFalse(guard.shouldYieldToManual("grayscale", "1", "wind_down", t0 + 60_000L))

        // User toggles grayscale OFF externally -> detected and yields
        assertTrue(guard.shouldYieldToManual("grayscale", "0", "wind_down", t0 + 120_000L))
        assertTrue(guard.isOverridden("grayscale", "wind_down", t0 + 180_000L))

        // Remains yielded during cooldown on same boundary
        assertTrue(guard.shouldYieldToManual("grayscale", "0", "wind_down", t0 + fourHoursMs - 1))
    }

    @Test
    fun `boundary change re-arms automation immediately`() {
        val guard = ManualOverrideGuard(defaultCooldownMs = fourHoursMs)
        val t0 = 1_000_000L

        guard.recordAutomationWrite("night_display", "1", "evening_warm")
        assertTrue(guard.shouldYieldToManual("night_display", "0", "evening_warm", t0 + 10_000L))
        assertTrue(guard.isOverridden("night_display", "evening_warm", t0 + 20_000L))

        // Natural stage transition re-arms
        assertFalse(guard.shouldYieldToManual("night_display", "0", "night_comfort", t0 + 30_000L))
        assertFalse(guard.isOverridden("night_display", "night_comfort", t0 + 30_000L))
    }

    @Test
    fun `cooldown expiry and explicit clear re-arm automation`() {
        val guard = ManualOverrideGuard(defaultCooldownMs = fourHoursMs)
        val t0 = 5_000_000L

        guard.markManualOverride("extra_dim", "night_comfort", t0)
        assertTrue(guard.shouldYieldToManual("extra_dim", "0", "night_comfort", t0 + 1_000L))
        assertFalse(guard.shouldYieldToManual("extra_dim", "0", "night_comfort", t0 + fourHoursMs + 1L))

        guard.markManualOverride("extra_dim", "night_comfort", t0 + fourHoursMs + 10L)
        assertTrue(guard.isOverridden("extra_dim", "night_comfort", t0 + fourHoursMs + 20L))
        guard.clearOverride("extra_dim")
        assertFalse(guard.isOverridden("extra_dim", "night_comfort", t0 + fourHoursMs + 20L))
        assertFalse(guard.shouldYieldToManual("extra_dim", "0", "night_comfort", t0 + fourHoursMs + 20L))
    }
}
