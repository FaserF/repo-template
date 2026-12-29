// SPDX-License-Identifier: MIT
package de.faserf.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class IdleDimPolicyTest {
    @Test
    fun effectiveFloorAppliesMinus15OffsetWith5PercentClamp() {
        assertEquals(15, IdleDimPolicy.effectiveMinPercent(30))
        assertEquals(5, IdleDimPolicy.effectiveMinPercent(20))
        assertEquals(5, IdleDimPolicy.effectiveMinPercent(15))
        assertEquals(5, IdleDimPolicy.effectiveMinPercent(5))
        assertEquals(65, IdleDimPolicy.effectiveMinPercent(80))
        assertEquals(0.15f, IdleDimPolicy.effectiveMinFactor(30), 0.001f)
    }

    @Test
    fun computeDimFactorRampsDownToEffectiveFloor() {
        assertEquals(1.0f, IdleDimPolicy.computeDimFactor(5_000L, 60_000L, 600_000L, 30, true), 0.001f)
        assertEquals(1.0f, IdleDimPolicy.computeDimFactor(999_000L, 60_000L, 600_000L, 30, false), 0.001f)
        val endFactor = IdleDimPolicy.computeDimFactor(660_000L, 60_000L, 600_000L, 30, true)
        assertEquals(0.15f, endFactor, 0.001f)
        assertEquals(0.85f, IdleDimPolicy.scrimAlphaFor(endFactor, 30), 0.001f)
        assertEquals(0.95f, IdleDimPolicy.scrimAlphaFor(0.05f, 15), 0.001f)
    }

    @Test
    fun dreamHelpersRespectLowerFloor() {
        assertTrue(IdleDimPolicy.dreamScreenBrightness(0.05f) in 0.02f..0.10f)
        assertTrue(IdleDimPolicy.dreamContentAlpha(0.15f) < 0.30f)
    }
}
