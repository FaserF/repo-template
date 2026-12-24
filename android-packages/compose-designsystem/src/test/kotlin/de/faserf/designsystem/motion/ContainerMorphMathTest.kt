package de.faserf.designsystem.motion

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ContainerMorphMathTest {
    @Test
    fun closedOriginStartsNearIconBounds() {
        val f = ContainerMorphMath.computeFrame(
            openProgress = 0f,
            predictiveBackProgress = 0f,
            originLeft = 20f,
            originTop = 40f,
            originWidth = 100f,
            originHeight = 100f,
            containerWidth = 1000f,
            containerHeight = 2000f,
        )
        assertTrue(f.scaleX < 0.25f)
        assertTrue(f.translationX < 0f)
        assertTrue(f.translationY < 0f)
        assertEquals(1f, f.cornerRadiusFraction, 0.01f)
        assertEquals(0f, f.scrimAlpha, 0.01f)
    }

    @Test
    fun openStateFillsContainerWithoutRounding() {
        val f = ContainerMorphMath.computeFrame(
            openProgress = 1f,
            predictiveBackProgress = 0f,
            originLeft = 20f,
            originTop = 40f,
            originWidth = 100f,
            originHeight = 100f,
            containerWidth = 1000f,
            containerHeight = 2000f,
        )
        assertEquals(1f, f.scaleX, 0.001f)
        assertEquals(0f, f.translationX, 0.001f)
        assertEquals(0f, f.cornerRadiusFraction, 0.001f)
    }

    @Test
    fun predictiveBackScrubsScaleAndCorners() {
        val f = ContainerMorphMath.computeFrame(
            openProgress = 1f,
            predictiveBackProgress = 0.5f,
            originLeft = null,
            originTop = null,
            originWidth = null,
            originHeight = null,
            containerWidth = 1000f,
            containerHeight = 2000f,
        )
        assertTrue(f.scaleX < 0.96f && f.scaleX > 0.85f)
        assertTrue(f.cornerRadiusFraction > 0.25f)
        assertTrue(f.scrimAlpha < 0.56f)
    }
}
