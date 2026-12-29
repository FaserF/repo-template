// SPDX-License-Identifier: MIT
package de.faserf.designsystem.dpad

import androidx.compose.ui.input.key.Key
import org.junit.Assert.assertEquals
import org.junit.Test

class DpadNavigationGuardTest {
    @Test
    fun consumesRepeatsAndRapidBouncesWhileAllowingCleanStep() {
        var now = 1_000L
        val guard = DpadNavigationGuard(cooldownMs = 150L) { now }
        val keys = setOf(Key.DirectionDown)

        assertEquals(DpadKeyDecision.IGNORE, guard.evaluate(Key.DirectionRight, true, 0, keys))
        assertEquals(DpadKeyDecision.IGNORE, guard.evaluate(Key.DirectionDown, false, 0, keys))
        assertEquals(DpadKeyDecision.ALLOW, guard.evaluate(Key.DirectionDown, true, 0, keys))
        assertEquals(DpadKeyDecision.CONSUME_SUPPRESSED, guard.evaluate(Key.DirectionDown, true, 1, keys))
        now += 80L
        assertEquals(DpadKeyDecision.CONSUME_SUPPRESSED, guard.evaluate(Key.DirectionDown, true, 0, keys))
        now += 100L
        assertEquals(DpadKeyDecision.ALLOW, guard.evaluate(Key.DirectionDown, true, 0, keys))
    }

    @Test
    fun markTransitionBlocksImmediateFollowUp() {
        var now = 5_000L
        val guard = DpadNavigationGuard(cooldownMs = 135L) { now }
        val keys = setOf(Key.DirectionDown)

        guard.markTransition()
        now += 50L
        assertEquals(DpadKeyDecision.CONSUME_SUPPRESSED, guard.evaluate(Key.DirectionDown, true, 0, keys))
        now += 100L
        assertEquals(DpadKeyDecision.ALLOW, guard.evaluate(Key.DirectionDown, true, 0, keys))
    }
}
