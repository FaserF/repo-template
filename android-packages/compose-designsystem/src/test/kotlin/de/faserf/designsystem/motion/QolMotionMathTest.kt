// SPDX-License-Identifier: MIT
package de.faserf.designsystem.motion

import de.faserf.tokens.FaserfMotionMode
import de.faserf.tokens.FaserfQolMotionMath
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QolMotionMathTest {
    @Test
    fun `fromWire parses valid and fallback modes`() {
        assertEquals(FaserfMotionMode.FULL, FaserfMotionMode.fromWire(null))
        assertEquals(FaserfMotionMode.FULL, FaserfMotionMode.fromWire("full"))
        assertEquals(FaserfMotionMode.FULL, FaserfMotionMode.fromWire("unknown"))
        assertEquals(FaserfMotionMode.SUBTLE, FaserfMotionMode.fromWire("subtle"))
        assertEquals(FaserfMotionMode.SUBTLE, FaserfMotionMode.fromWire("calm"))
        assertEquals(FaserfMotionMode.REDUCED, FaserfMotionMode.fromWire("reduced"))
        assertEquals(FaserfMotionMode.REDUCED, FaserfMotionMode.fromWire("off"))
    }

    @Test
    fun `os reduced motion overrides user preference`() {
        assertEquals(FaserfMotionMode.REDUCED, FaserfMotionMode.resolveEffective(FaserfMotionMode.FULL, true))
        assertEquals(FaserfMotionMode.REDUCED, FaserfMotionMode.resolveEffective(FaserfMotionMode.SUBTLE, true))
        assertEquals(FaserfMotionMode.FULL, FaserfMotionMode.resolveEffective(FaserfMotionMode.FULL, false))
    }

    @Test
    fun `ambient effects are disabled on low tier TV and OLED zero blur while functional feedback stays active`() {
        assertTrue(FaserfMotionMode.allowsFunctionalFeedback(FaserfMotionMode.FULL))
        assertTrue(FaserfMotionMode.allowsFunctionalFeedback(FaserfMotionMode.SUBTLE))
        assertFalse(FaserfMotionMode.allowsFunctionalFeedback(FaserfMotionMode.REDUCED))

        assertTrue(FaserfMotionMode.allowsAmbientEffects(FaserfMotionMode.FULL, lowTierTv = false, oledZeroBlur = false))
        assertFalse(FaserfMotionMode.allowsAmbientEffects(FaserfMotionMode.FULL, lowTierTv = true, oledZeroBlur = false))
        assertFalse(FaserfMotionMode.allowsAmbientEffects(FaserfMotionMode.FULL, lowTierTv = false, oledZeroBlur = true))
        assertFalse(FaserfMotionMode.allowsAmbientEffects(FaserfMotionMode.SUBTLE, lowTierTv = false, oledZeroBlur = false))
    }

    @Test
    fun `shake offsets scale cleanly and zero out when reduced`() {
        assertArrayEquals(
            floatArrayOf(-9f, 7.5f, -5f, 2.5f, 0f),
            FaserfQolMotionMath.scaledShakeOffsetsDp(FaserfMotionMode.FULL),
            0.001f,
        )
        assertArrayEquals(
            floatArrayOf(-4.95f, 4.125f, -2.75f, 1.375f, 0f),
            FaserfQolMotionMath.scaledShakeOffsetsDp(FaserfMotionMode.SUBTLE),
            0.001f,
        )
        assertArrayEquals(
            floatArrayOf(0f, 0f, 0f, 0f, 0f),
            FaserfQolMotionMath.scaledShakeOffsetsDp(FaserfMotionMode.REDUCED),
            0.001f,
        )
    }

    @Test
    fun `digit roll direction and empty backspace debounce behave properly`() {
        assertEquals(1, FaserfQolMotionMath.digitRollDirection('2', '5'))
        assertEquals(-1, FaserfQolMotionMath.digitRollDirection('9', '4'))
        assertEquals(0, FaserfQolMotionMath.digitRollDirection('7', '7'))

        assertTrue(FaserfQolMotionMath.shouldFireEmptyBackspace(nowMs = 1000L, lastFiredMs = 0L, isEmpty = true))
        assertFalse(FaserfQolMotionMath.shouldFireEmptyBackspace(nowMs = 1100L, lastFiredMs = 1000L, isEmpty = true))
        assertTrue(FaserfQolMotionMath.shouldFireEmptyBackspace(nowMs = 1250L, lastFiredMs = 1000L, isEmpty = true))
        assertFalse(FaserfQolMotionMath.shouldFireEmptyBackspace(nowMs = 2000L, lastFiredMs = 1000L, isEmpty = false))
    }
}
