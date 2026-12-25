// SPDX-License-Identifier: MIT
package de.faserf.notify.android

import org.junit.Assert.assertEquals
import org.junit.Test

class UpdateNotificationPermissionHelperTest {
    @Test
    fun followsThreeStepAndroid13Escalation() {
        assertEquals(
            NotificationPermissionStep.GRANTED,
            UpdateNotificationPermissionHelper.resolveStep(32, false, false, false, false),
        )
        assertEquals(
            NotificationPermissionStep.GRANTED,
            UpdateNotificationPermissionHelper.resolveStep(36, true, false, true, false),
        )
        assertEquals(
            NotificationPermissionStep.SUPPRESSED,
            UpdateNotificationPermissionHelper.resolveStep(36, false, true, true, true),
        )
        assertEquals(
            NotificationPermissionStep.REQUEST_SYSTEM,
            UpdateNotificationPermissionHelper.resolveStep(36, false, false, false, false),
        )
        assertEquals(
            NotificationPermissionStep.SHOW_RATIONALE,
            UpdateNotificationPermissionHelper.resolveStep(36, false, false, true, true),
        )
        assertEquals(
            NotificationPermissionStep.OPEN_SETTINGS,
            UpdateNotificationPermissionHelper.resolveStep(36, false, false, true, false),
        )
    }
}
