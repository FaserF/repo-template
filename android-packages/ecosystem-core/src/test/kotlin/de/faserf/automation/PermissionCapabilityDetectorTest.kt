// SPDX-License-Identifier: MIT
package de.faserf.automation

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PermissionCapabilityDetectorTest {
    private val noPriv = PrivilegeEnvironment(shizukuStatus = ShizukuDetectionStatus.NOT_INSTALLED)
    private val shizukuReady = PrivilegeEnvironment(shizukuStatus = ShizukuDetectionStatus.GRANTED, shizukuInstalledPackage = "moe.shizuku.privileged.api")
    private val rooted = PrivilegeEnvironment(shizukuStatus = ShizukuDetectionStatus.NOT_INSTALLED, rootSuPath = "/system/bin/su")

    @Test
    fun `skips root shizuku and write_secure_settings when unavailable on unrooted tv`() {
        assertFalse(PermissionCapabilityDetector.isApplicableWithCapabilities(AutomationPermissionId.ROOT_SHELL, isTv = true, apiLevel = 34, isFullFleet = true, priv = noPriv))
        assertFalse(PermissionCapabilityDetector.isApplicableWithCapabilities(AutomationPermissionId.SHIZUKU_BRIDGE, isTv = true, apiLevel = 34, isFullFleet = true, priv = noPriv))
        assertFalse(PermissionCapabilityDetector.isApplicableWithCapabilities(AutomationPermissionId.WRITE_SECURE_SETTINGS, isTv = true, apiLevel = 34, isFullFleet = true, priv = noPriv))
        assertFalse(PermissionCapabilityDetector.isApplicableWithCapabilities(AutomationPermissionId.DEVICE_ADMIN, isTv = true, apiLevel = 34, isFullFleet = true, priv = noPriv, hasDeviceAdminUi = false))
    }

    @Test
    fun `includes root and shizuku only when detected`() {
        assertTrue(PermissionCapabilityDetector.isApplicableWithCapabilities(AutomationPermissionId.ROOT_SHELL, isTv = true, apiLevel = 34, isFullFleet = true, priv = rooted))
        assertTrue(PermissionCapabilityDetector.isApplicableWithCapabilities(AutomationPermissionId.SHIZUKU_BRIDGE, isTv = true, apiLevel = 34, isFullFleet = true, priv = shizukuReady))
        assertTrue(PermissionCapabilityDetector.isApplicableWithCapabilities(AutomationPermissionId.WRITE_SECURE_SETTINGS, isTv = true, apiLevel = 34, isFullFleet = true, priv = shizukuReady))
    }

    @Test
    fun `disables auto grant when no privilege backend exists`() {
        val snap = PermissionsHealthSnapshot(
            items = listOf(PermissionHealthItem(AutomationPermissionId.OVERLAY, granted = false)),
        )
        val avail = PermissionCapabilityDetector.computeAutoGrantAvailability(snap, noPriv, loopbackAdbAvailable = false)
        assertFalse(avail.enabled)
        assertTrue(avail.disabledReasonEn.isNotBlank())
        assertTrue(avail.disabledReasonDe.isNotBlank())
    }

    @Test
    fun `targeted commands omit default home when already held and omit manage external storage`() {
        val cmds = PermissionCapabilityDetector.buildTargetedAutoGrantCommands(
            missingIds = setOf(AutomationPermissionId.OVERLAY, AutomationPermissionId.ALL_FILES_STORAGE),
            packageName = "app.example.tv",
            homeRoleCommands = listOf("cmd role add-role-holder --user 0 android.app.role.HOME app.example.tv"),
        )
        assertTrue(cmds.any { it.contains("SYSTEM_ALERT_WINDOW") })
        assertFalse(cmds.any { it.contains("ROLE_HOME") })
        assertFalse(cmds.any { it.contains("MANAGE_EXTERNAL_STORAGE") })
    }
}
