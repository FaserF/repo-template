// SPDX-License-Identifier: MIT
package de.faserf.notify.android

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FaserfNotificationIntegrityGuardTest {
    @Test
    fun detectsEmptyNotificationContent() {
        assertTrue(FaserfNotificationIntegrityGuard.isContentEmpty(null, null))
        assertTrue(FaserfNotificationIntegrityGuard.isContentEmpty("", "   "))
        assertFalse(FaserfNotificationIntegrityGuard.isContentEmpty("Title", null))
        assertFalse(FaserfNotificationIntegrityGuard.isContentEmpty(null, "Body"))
        assertFalse(FaserfNotificationIntegrityGuard.isContentEmpty(null, null, bigText = "Expanded"))
        assertFalse(FaserfNotificationIntegrityGuard.isContentEmpty(null, null, textLinesCount = 2))
        assertFalse(FaserfNotificationIntegrityGuard.isContentEmpty(null, null, hasCustomView = true))
    }
}
