// SPDX-License-Identifier: MIT
package de.faserf.common.startup

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class StagedStartupSchedulerTest {
    @Test
    fun stagesExecuteInOrderSnapshotThenLiveThenHeavy() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val events = mutableListOf<String>()
        var frameAwaited = false
        var idleAwaited = false

        val scheduler = StagedStartupScheduler(
            profile = StartupStageProfile(liveRefreshDelayMs = 150L, backgroundHeavyDelayMs = 1_000L),
            ioDispatcher = dispatcher,
            awaitFirstFrame = { frameAwaited = true },
            idleGate = { idleAwaited = true },
        )

        scheduler.scheduleStage(this, StartupStage.BACKGROUND_HEAVY, "pm_scan") {
            events.add("heavy")
        }
        scheduler.scheduleStage(this, StartupStage.LIVE_REFRESH, "ha_ws") {
            events.add("live")
        }
        scheduler.scheduleStage(this, StartupStage.DISK_SNAPSHOT, "disk_cache") {
            events.add("disk")
        }

        runCurrent()
        assertEquals(listOf("disk"), events)
        assertTrue(frameAwaited)
        assertFalse(idleAwaited)

        advanceTimeBy(150L)
        runCurrent()
        assertEquals(listOf("disk", "live"), events)

        advanceTimeBy(850L)
        runCurrent()
        assertTrue(idleAwaited)
        assertEquals(listOf("disk", "live", "heavy"), events)
    }

    @Test
    fun reschedulingSameKeyCancelsPreviousJob() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scheduler = StagedStartupScheduler(
            profile = StartupStageProfile(liveRefreshDelayMs = 200L, backgroundHeavyDelayMs = 500L),
            ioDispatcher = dispatcher,
        )
        val runs = mutableListOf<String>()
        scheduler.scheduleStage(this, StartupStage.LIVE_REFRESH, "sync") {
            delay(10)
            runs.add("first")
        }
        advanceTimeBy(100L)
        scheduler.scheduleStage(this, StartupStage.LIVE_REFRESH, "sync") {
            runs.add("second")
        }
        advanceTimeBy(250L)
        runCurrent()
        assertEquals(listOf("second"), runs)
    }
}
