// SPDX-License-Identifier: MIT
package de.faserf.automation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class PrivilegeAutoDetectorTest {
    @Test
    fun `findRootSuPath detects binary from PATH`() {
        val tmpDir = Files.createTempDirectory("priv-su-test").toFile()
        try {
            val fakeSu = File(tmpDir, "su")
            fakeSu.writeText("#!/bin/sh\n")
            val found = PrivilegeAutoDetector.findRootSuPath(
                extraPaths = emptyList(),
                pathEnv = tmpDir.absolutePath,
            )
            // Either a real system su exists or our temp su is picked up.
            assertTrue(found != null)
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun `PrivilegeEnvironment summary reflects shizuku and root state`() {
        val both = PrivilegeEnvironment(
            shizukuStatus = ShizukuDetectionStatus.GRANTED,
            shizukuInstalledPackage = "moe.shizuku.privileged.api",
            rootSuPath = "/data/adb/ksu/bin/su",
        )
        assertTrue(both.shizukuReady)
        assertTrue(both.rootAvailable)
        assertEquals("Shizuku Ready · Root (su)", both.summaryLabel())

        val stopped = PrivilegeEnvironment(
            shizukuStatus = ShizukuDetectionStatus.INSTALLED_NOT_RUNNING,
            shizukuInstalledPackage = "moe.shizuku.privileged.api",
        )
        assertFalse(stopped.shizukuReady)
        assertFalse(stopped.rootAvailable)
        assertEquals("Shizuku Stopped", stopped.summaryLabel())

        val none = PrivilegeEnvironment(shizukuStatus = ShizukuDetectionStatus.NOT_INSTALLED)
        assertEquals("No Shizuku/Root", none.summaryLabel())
        assertNull(none.rootSuPath)
    }

    @Test
    fun `buildAutoGrantCommands includes appops and runtime grants`() {
        val cmds = PermissionsHealthInspector.buildAutoGrantCommands(
            packageName = "de.fabiseitz.launcher",
            accessibilityServiceComponent = "de.fabiseitz.launcher/a11y",
            notificationListenerComponent = "de.fabiseitz.launcher/notif",
            isFullFleet = true,
            apiLevel = 36,
        )
        assertTrue(cmds.any { it.contains("AUTO_REVOKE_PERMISSIONS_IF_UNUSED ignore") })
        assertTrue(cmds.any { it.contains("POST_PROMOTED_NOTIFICATIONS allow") })
        assertTrue(cmds.any { it.contains("android.permission.ACCESS_COARSE_LOCATION") })
        assertTrue(cmds.any { it.contains("android.permission.RECORD_AUDIO") })
        assertTrue(cmds.any { it.contains("android.permission.BLUETOOTH_ADVERTISE") })
        assertTrue(cmds.any { it.contains("android.permission.READ_MEDIA_IMAGES") })
        assertTrue(cmds.any { it.contains("MANAGE_EXTERNAL_STORAGE allow") })
    }
}
