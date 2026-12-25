// SPDX-License-Identifier: MIT
package de.faserf.automation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PermissionDeltaAnalyzerTest {
    @Test
    fun detectsNewlyIntroducedMissingAndGrantedPermissions() {
        val snap = PermissionsHealthSnapshot(
            items = listOf(
                PermissionHealthItem(AutomationPermissionId.DEFAULT_HOME, granted = true),
                PermissionHealthItem(AutomationPermissionId.POST_NOTIFICATIONS, granted = false),
                PermissionHealthItem(AutomationPermissionId.LOCAL_NETWORK, granted = false),
                PermissionHealthItem(AutomationPermissionId.PROMOTED_LIVE_UPDATES, granted = true),
                PermissionHealthItem(AutomationPermissionId.OVERLAY, granted = false),
            ),
        )
        val report = PermissionDeltaAnalyzer.analyzeUpdateDelta(
            snapshot = snap,
            previousVersion = "0.4.5",
            currentVersion = "0.6.0",
        )
        assertEquals(listOf(AutomationPermissionId.LOCAL_NETWORK), report.newlyRequiredMissing.map { it.id })
        assertEquals(listOf(AutomationPermissionId.PROMOTED_LIVE_UPDATES), report.newlyRequiredGranted.map { it.id })
        assertEquals(listOf(AutomationPermissionId.POST_NOTIFICATIONS), report.otherMissingEssential.map { it.id })
        assertEquals(listOf(AutomationPermissionId.OVERLAY), report.otherMissingOptional.map { it.id })
        assertFalse(report.allHealthy)
    }

    @Test
    fun treatsSnapshotAsHealthyWhenAllGranted() {
        val snap = PermissionsHealthSnapshot(
            items = listOf(
                PermissionHealthItem(AutomationPermissionId.DEFAULT_HOME, granted = true),
                PermissionHealthItem(AutomationPermissionId.LOCAL_NETWORK, granted = true),
            ),
        )
        val report = PermissionDeltaAnalyzer.analyzeUpdateDelta(snap, "0.5.0", "0.6.0")
        assertTrue(report.allHealthy)
        assertTrue(report.allMissing.isEmpty())
    }

    @Test
    fun semverComparisonHandlesVPrefixAndPrerelease() {
        assertTrue(PermissionDeltaAnalyzer.compareSemver("v0.5.10", "0.5.9") > 0)
        assertEquals(0, PermissionDeltaAnalyzer.compareSemver("v1.0.0-beta.1", "1.0.0"))
        assertTrue(PermissionDeltaAnalyzer.compareSemver("0.4.0", "0.5.0") < 0)
    }

    @Test
    fun catalogHasCompleteBilingualGuidesAndFormFactorFiltering() {
        assertTrue(AutomationPermissionId.entries.size >= 30)
        for (id in AutomationPermissionId.entries) {
            assertTrue("Missing EN title for $id", id.title.isNotBlank())
            assertTrue("Missing DE title for $id", id.titleDe.isNotBlank())
            assertTrue("Missing EN why for $id", id.whyNeeded.isNotBlank())
            assertTrue("Missing DE why for $id", id.whyNeededDe.isNotBlank())
            assertTrue("Missing Phone EN guide for $id", id.howToGrantPhoneEn.isNotBlank())
            assertTrue("Missing TV DE guide for $id", id.howToGrantTvDe.isNotBlank())
        }
        assertFalse(AutomationPermissionId.LOCAL_NETWORK.isApplicable(isTv = false, apiLevel = 30, isFullFleet = false))
        assertTrue(AutomationPermissionId.LOCAL_NETWORK.isApplicable(isTv = false, apiLevel = 36, isFullFleet = false))
        assertFalse(AutomationPermissionId.CALENDAR.isApplicable(isTv = true, apiLevel = 34, isFullFleet = false))
        assertTrue(AutomationPermissionId.CALENDAR.isApplicable(isTv = false, apiLevel = 34, isFullFleet = false))
        val adb = PermissionsHealthInspector.buildSingleAdbCommand(
            AutomationPermissionId.LOCAL_NETWORK,
            "de.fabiseitz.launcher",
        )
        assertEquals("adb shell pm grant de.fabiseitz.launcher android.permission.ACCESS_LOCAL_NETWORK", adb)
    }
}
