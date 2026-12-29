// SPDX-License-Identifier: MIT
package de.faserf.desktop.shell

import de.faserf.tokens.FaserfMotionMode
import de.faserf.tokens.FaserfQolMotionMath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FaserfDesktopQolMotionTest {
    @Test
    fun `edge bump signs match directions and scale with motion mode`() {
        assertEquals(-5f, FaserfQolMotionMath.edgeBumpOffsetDp(DesktopEdgeBumpDirection.LEFT.sign, FaserfMotionMode.FULL), 0.001f)
        assertEquals(5f, FaserfQolMotionMath.edgeBumpOffsetDp(DesktopEdgeBumpDirection.RIGHT.sign, FaserfMotionMode.FULL), 0.001f)
        assertEquals(-2.75f, FaserfQolMotionMath.edgeBumpOffsetDp(DesktopEdgeBumpDirection.UP.sign, FaserfMotionMode.SUBTLE), 0.001f)
        assertEquals(0f, FaserfQolMotionMath.edgeBumpOffsetDp(DesktopEdgeBumpDirection.DOWN.sign, FaserfMotionMode.REDUCED), 0.001f)
    }

    @Test
    fun `motion mode resolution always yields to reduced motion`() {
        assertEquals(FaserfMotionMode.REDUCED, FaserfMotionMode.resolveEffective(FaserfMotionMode.FULL, true))
        assertTrue(FaserfMotionMode.allowsFunctionalFeedback(FaserfMotionMode.FULL))
        assertFalse(FaserfMotionMode.allowsFunctionalFeedback(FaserfMotionMode.REDUCED))
    }
}
