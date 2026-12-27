// SPDX-License-Identifier: MIT
package de.faserf.automation

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PermissionsHealthTest {
    @Test
    fun buildsTvAutoGrantCommandsAndExecutesViaShellCallback() = runTest {
        val ran = mutableListOf<String>()
        val results = PermissionsHealthInspector.autoGrantOnTvViaLoopbackAdb(
            packageName = "de.fabiseitz.launcher",
            accessibilityServiceComponent = "de.fabiseitz.launcher/de.faserf.hamqtt.LauncherAccessibilityService",
            notificationListenerComponent = "de.fabiseitz.launcher/de.faserf.hamqtt.LauncherNotificationListenerService",
            shellExecutor = { cmd ->
                ran.add(cmd)
                Result.success("ok")
            },
        )
        assertEquals(6, results.size)
        assertTrue(results.values.all { it })
        assertTrue(ran.any { it.contains("cmd deviceidle whitelist +de.fabiseitz.launcher") })
        assertTrue(ran.any { it.contains("SYSTEM_ALERT_WINDOW allow") })
        assertTrue(ran.any { it.contains("GET_USAGE_STATS allow") })
        assertTrue(ran.any { it.contains("cmd notification allow_listener") })
        assertTrue(ran.any { it.contains("enabled_accessibility_services") })
    }

    @Test
    fun snapshotCountsHealthCorrectly() {
        val snap = PermissionsHealthSnapshot(
            items = listOf(
                PermissionHealthItem(AutomationPermissionId.ACCESSIBILITY, granted = true, supportsTvAutoGrant = true),
                PermissionHealthItem(AutomationPermissionId.OVERLAY, granted = false, supportsTvAutoGrant = true),
            ),
            isFullFleet = false,
        )
        assertEquals(1, snap.grantedCount)
        assertEquals(2, snap.totalCount)
        assertFalse(snap.allHealthy)
    }

    @Test
    fun fullFleetTelephonyPermissionIsFlaggedCorrectly() {
        assertTrue(AutomationPermissionId.TELEPHONY_CALL_SMS.requiredForFullFleetOnly)
        assertTrue(AutomationPermissionId.SMS_RECEIVE_SEND.requiredForFullFleetOnly)
        assertTrue(AutomationPermissionId.ALL_FILES_STORAGE.requiredForFullFleetOnly)
        assertFalse(AutomationPermissionId.ACCESSIBILITY.requiredForFullFleetOnly)
    }

    @Test
    fun buildsFullAutoGrantCommandsForFullFleet() {
        val cmds = PermissionsHealthInspector.buildAutoGrantCommands(
            packageName = "de.fabiseitz.launcher",
            isFullFleet = true,
        )
        assertTrue(cmds.any { it.contains("WRITE_SECURE_SETTINGS") })
        assertTrue(cmds.any { it.contains("ACCESS_BACKGROUND_LOCATION") })
        assertTrue(cmds.any { it.contains("RECEIVE_SMS") })
        assertTrue(cmds.any { it.contains("MANAGE_EXTERNAL_STORAGE allow") })
    }
}
