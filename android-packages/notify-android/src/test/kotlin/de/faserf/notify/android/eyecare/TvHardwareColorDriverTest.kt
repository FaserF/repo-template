// SPDX-License-Identifier: MIT
package de.faserf.notify.android.eyecare

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TvHardwareColorDriverTest {
    @Test
    fun `6500K produces identity matrix`() {
        val m = TvHardwareColorDriver.computeWarmColorMatrix(6500, extraDimFraction = 0f, grayscale = false)
        assertEquals(16, m.size)
        assertEquals(1f, m[0], 0.01f)
        assertEquals(1f, m[5], 0.01f)
        assertEquals(1f, m[10], 0.01f)
        assertEquals(1f, m[15], 0.001f)
        assertEquals(0f, m[1], 0.001f)
    }

    @Test
    fun `2700K attenuates green and blue relative to red`() {
        val m = TvHardwareColorDriver.computeWarmColorMatrix(2700, extraDimFraction = 0f, grayscale = false)
        assertTrue("Expected red > green", m[0] > m[5])
        assertTrue("Expected green > blue", m[5] > m[10])
    }

    @Test
    fun `grayscale applies luminance weights`() {
        val m = TvHardwareColorDriver.computeWarmColorMatrix(6500, extraDimFraction = 0f, grayscale = true)
        assertEquals(0.2126f, m[0], 0.01f)
        assertEquals(0.7152f, m[1], 0.01f)
        assertEquals(0.0722f, m[2], 0.01f)
        assertEquals(m[0], m[4], 0.001f)
    }

    @Test
    fun `surface flinger command contains transaction code and 16 floats`() {
        val m = TvHardwareColorDriver.computeWarmColorMatrix(3200, extraDimFraction = 0.2f)
        val cmd = TvHardwareColorDriver.buildSurfaceFlingerEnableCommand(m)
        assertTrue(cmd.startsWith("service call SurfaceFlinger 1015 i32 1 f "))
        val floatCount = cmd.split(" ").count { it == "f" }
        assertEquals(16, floatCount)
    }

    @Test
    fun `driver caches support and resets cleanly`() {
        val commands = mutableListOf<String>()
        val driver = TvHardwareColorDriver { cmd ->
            commands.add(cmd)
            true
        }
        assertTrue(driver.apply(3000, 0.1f, false))
        assertTrue(driver.isActive)
        // Same settings should be deduplicated.
        assertTrue(driver.apply(3000, 0.1f, false))
        assertEquals(1, commands.size)
        assertTrue(driver.reset())
        assertFalse(driver.isActive)
        assertEquals(TvHardwareColorDriver.SURFACE_FLINGER_RESET_CMD, commands.last())
    }

    @Test
    fun `sensitive package list catches installers and settings`() {
        assertTrue(TvHardwareColorDriver.isSensitivePackage("com.android.packageinstaller"))
        assertTrue(TvHardwareColorDriver.isSensitivePackage("com.google.android.packageinstaller"))
        assertTrue(TvHardwareColorDriver.isSensitivePackage("com.android.permissioncontroller"))
        assertTrue(TvHardwareColorDriver.isSensitivePackage("com.android.vending"))
        assertTrue(TvHardwareColorDriver.isSensitivePackage("com.android.tv.settings"))
        assertFalse(TvHardwareColorDriver.isSensitivePackage("org.jellyfin.androidtv"))
    }

    @Test
    fun `tv overlay omits hw accel flag and double alpha plane blend below api 31`() {
        val base = 0x18
        val hw = 0x01000000
        assertEquals(base, HybridEyeCareDriver.resolveOverlayWindowFlags(isTvDevice = true, baseFlags = base, hwAccelFlag = hw))
        assertEquals(base or hw, HybridEyeCareDriver.resolveOverlayWindowFlags(isTvDevice = false, baseFlags = base, hwAccelFlag = hw))
        assertEquals(1.0f, HybridEyeCareDriver.resolveOverlayWindowAlpha(sdkInt = 30, maxSafeAlpha = 0.78f), 0.001f)
        assertEquals(0.74f, HybridEyeCareDriver.resolveOverlayWindowAlpha(sdkInt = 31, maxSafeAlpha = 0.74f), 0.001f)
    }
}
