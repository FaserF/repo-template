// SPDX-License-Identifier: MIT
package de.faserf.updater

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdateLifecycleTrackerTest {
    @Test
    fun classifiesFirstInstallWhenNoHistoryOrConfig() {
        val ev = AppUpdateLifecycleTracker.evaluate(
            lastSeenVersion = null,
            currentVersion = "0.6.0",
            setupCompleted = false,
            hasExistingUserConfig = false,
        )
        assertEquals(AppLaunchEvent.FirstInstall, ev)
    }

    @Test
    fun migratesExistingUsersWithoutForcingOobe() {
        assertEquals(
            AppLaunchEvent.ExistingUserMigration,
            AppUpdateLifecycleTracker.evaluate(null, "0.6.0", setupCompleted = true, hasExistingUserConfig = false),
        )
        assertEquals(
            AppLaunchEvent.ExistingUserMigration,
            AppUpdateLifecycleTracker.evaluate(null, "0.6.0", setupCompleted = false, hasExistingUserConfig = true),
        )
    }

    @Test
    fun detectsAppUpdatedAndNormalLaunch() {
        val updated = AppUpdateLifecycleTracker.evaluate("v0.5.11", "0.6.0", setupCompleted = true, hasExistingUserConfig = true)
        assertTrue(updated is AppLaunchEvent.AppUpdated)
        assertEquals("0.5.11", (updated as AppLaunchEvent.AppUpdated).previousVersion)
        assertEquals("0.6.0", updated.currentVersion)

        assertEquals(
            AppLaunchEvent.NormalLaunch,
            AppUpdateLifecycleTracker.evaluate("v0.6.0", "0.6.0", setupCompleted = true, hasExistingUserConfig = true),
        )
    }

    @Test
    fun ignoresDowngradesAndSamePrecedenceRollbacks() {
        assertEquals(
            AppLaunchEvent.NormalLaunch,
            AppUpdateLifecycleTracker.evaluate("v0.5.12-perf", "0.5.11", setupCompleted = true, hasExistingUserConfig = true),
        )
        assertEquals(
            AppLaunchEvent.NormalLaunch,
            AppUpdateLifecycleTracker.evaluate("v0.5.12", "0.5.11", setupCompleted = true, hasExistingUserConfig = true),
        )
        val perfToStable = AppUpdateLifecycleTracker.evaluate("v0.5.12-perf", "0.5.12", setupCompleted = true, hasExistingUserConfig = true)
        assertTrue(perfToStable is AppLaunchEvent.AppUpdated)
        assertEquals("0.5.12-perf", (perfToStable as AppLaunchEvent.AppUpdated).previousVersion)
        assertEquals("0.5.12", perfToStable.currentVersion)
    }
}
