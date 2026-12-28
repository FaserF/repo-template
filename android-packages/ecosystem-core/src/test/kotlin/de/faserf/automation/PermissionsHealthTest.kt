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
            deviceAdminComponent = "de.fabiseitz.launcher/de.faserf.hamqtt.AutomationDeviceAdminReceiver",
            includeAssistantRole = true,
            apiLevel = 35,
        )
        assertTrue(cmds.any { it.contains("WRITE_SECURE_SETTINGS") })
        assertTrue(cmds.any { it.contains("ACCESS_BACKGROUND_LOCATION") })
        assertTrue(cmds.any { it.contains("RECEIVE_SMS") })
        assertTrue(cmds.any { it.contains("MANAGE_EXTERNAL_STORAGE allow") })
        assertTrue(cmds.any { it == "cmd notification allow_dnd de.fabiseitz.launcher" })
        assertTrue(cmds.any { it == "cmd role add-role-holder android.app.role.ASSISTANT de.fabiseitz.launcher" })
        assertTrue(cmds.any { it == "dpm set-active-admin de.fabiseitz.launcher/de.faserf.hamqtt.AutomationDeviceAdminReceiver" })
        assertFalse(cmds.any { it.contains("android.permission.DUMP") })
        assertFalse(cmds.any { it.contains("android.permission.READ_LOGS") })
        assertFalse(cmds.any { it.contains("ACCESS_LOCAL_NETWORK") })
    }

    @Test
    fun buildsApi36LocalNetworkGrantOnlyOnApi36Plus() {
        val cmds35 = PermissionsHealthInspector.buildAutoGrantCommands(
            packageName = "de.fabiseitz.launcher",
            apiLevel = 35,
        )
        val cmds36 = PermissionsHealthInspector.buildAutoGrantCommands(
            packageName = "de.fabiseitz.launcher",
            apiLevel = 36,
        )
        assertFalse(cmds35.any { it.contains("ACCESS_LOCAL_NETWORK") })
        assertTrue(cmds36.any { it.contains("ACCESS_LOCAL_NETWORK") })
    }

    @Test
    fun requiredHealthyIgnoresMissingOptionalPrivilegedPermissions() {
        val snap = PermissionsHealthSnapshot(
            items = listOf(
                PermissionHealthItem(AutomationPermissionId.DEFAULT_HOME, granted = true),
                PermissionHealthItem(AutomationPermissionId.DEVICE_ADMIN, granted = false),
                PermissionHealthItem(AutomationPermissionId.SHIZUKU_BRIDGE, granted = false),
                PermissionHealthItem(AutomationPermissionId.ROOT_SHELL, granted = false),
                PermissionHealthItem(AutomationPermissionId.WRITE_SECURE_SETTINGS, granted = false),
            ),
            isFullFleet = false,
        )
        assertTrue(AutomationPermissionId.DEVICE_ADMIN.isOptional)
        assertTrue(AutomationPermissionId.SHIZUKU_BRIDGE.isOptional)
        assertTrue(AutomationPermissionId.ROOT_SHELL.isOptional)
        assertTrue(AutomationPermissionId.WRITE_SECURE_SETTINGS.isOptional)
        assertEquals(0, snap.requiredMissingCount)
        assertEquals(4, snap.optionalMissingCount)
        assertTrue(snap.requiredHealthy)
        assertFalse(snap.allHealthy)
    }

    @Test
    fun settingsIntentRoutesBiometricDeviceAdminAndPrivilegedTargets() {
        assertEquals(
            android.provider.Settings.ACTION_SECURITY_SETTINGS,
            PermissionsHealthInspector.resolveSettingsAction(AutomationPermissionId.DEVICE_ADMIN, apiLevel = 35),
        )
        assertEquals(
            android.provider.Settings.ACTION_BIOMETRIC_ENROLL,
            PermissionsHealthInspector.resolveSettingsAction(AutomationPermissionId.BIOMETRIC, apiLevel = 35),
        )
        assertEquals(
            android.provider.Settings.ACTION_SECURITY_SETTINGS,
            PermissionsHealthInspector.resolveSettingsAction(AutomationPermissionId.BIOMETRIC, apiLevel = 29),
        )
        assertEquals(
            android.provider.Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS,
            PermissionsHealthInspector.resolveSettingsAction(AutomationPermissionId.WRITE_SECURE_SETTINGS, apiLevel = 35),
        )
        assertEquals(
            android.content.Intent.ACTION_VIEW,
            PermissionsHealthInspector.resolveSettingsAction(AutomationPermissionId.SHIZUKU_BRIDGE, apiLevel = 35),
        )
        assertEquals(
            android.content.Intent.ACTION_VIEW,
            PermissionsHealthInspector.resolveSettingsAction(AutomationPermissionId.ROOT_SHELL, apiLevel = 35),
        )
    }
}
