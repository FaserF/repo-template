// SPDX-License-Identifier: MIT
package de.faserf.notify.android.focus

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AndroidOsDndDriverEchoTest {
    @Test
    fun echoGuardSuppressesRecentExternalAndSelfWritesOnlyInsideWindow() {
        assertFalse(AndroidOsDndDriver.isWithinEchoGuard(appliedAtMs = 0L, nowMs = 1_000L))
        assertTrue(AndroidOsDndDriver.isWithinEchoGuard(appliedAtMs = 10_000L, nowMs = 10_000L))
        assertTrue(AndroidOsDndDriver.isWithinEchoGuard(appliedAtMs = 10_000L, nowMs = 10_000L + AndroidOsDndDriver.ECHO_GUARD_MS))
        assertFalse(AndroidOsDndDriver.isWithinEchoGuard(appliedAtMs = 10_000L, nowMs = 10_000L + AndroidOsDndDriver.ECHO_GUARD_MS + 1L))
        assertFalse(AndroidOsDndDriver.isWithinEchoGuard(appliedAtMs = 10_000L, nowMs = 9_999L))
    }
}
