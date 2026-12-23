// SPDX-License-Identifier: MIT
package de.faserf.tvremote

import de.faserf.tvremote.debloat.HistoryActionType
import de.faserf.tvremote.debloat.TvHistoryAndRestore
import de.faserf.tvremote.devices.InMemoryTvKeyValueStore
import de.faserf.tvremote.transport.ShellResult
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HistoryAndRestoreTest {
    @Test
    fun snapshotIsImmutableOnceRecorded() {
        val store = InMemoryTvKeyValueStore()
        val history = TvHistoryAndRestore(store)
        history.saveShippedSnapshot("tv1", setOf("com.preexisting.one"))
        history.saveShippedSnapshot("tv1", setOf("com.different.two"))

        assertEquals(setOf("com.preexisting.one"), history.getShippedSnapshot("tv1"))
    }

    @Test
    fun restoreEverythingLeavesPreExistingDisabledAppsUntouched() = runTest {
        val store = InMemoryTvKeyValueStore()
        val history = TvHistoryAndRestore(store)
        history.saveShippedSnapshot("tv1", setOf("com.factory.disabled"))
        history.recordAction("tv1", HistoryActionType.DISABLE, "com.factory.disabled")
        history.recordAction("tv1", HistoryActionType.DISABLE, "com.user.bloat")

        val transport = FakeTvTransport { Result.success(ShellResult("enabled")) }
        val count = history.restoreEverything("tv1", transport).getOrThrow()

        assertEquals(1, count)
        assertTrue(transport.commands.contains("pm enable --user 0 com.user.bloat"))
        assertFalse(transport.commands.contains("pm enable --user 0 com.factory.disabled"))
    }

    @Test
    fun undoEntryReversesDisableAndMarksUndone() = runTest {
        val store = InMemoryTvKeyValueStore()
        val history = TvHistoryAndRestore(store)
        val entry = history.recordAction("tv1", HistoryActionType.DISABLE, "com.example.ads")
        val transport = FakeTvTransport { Result.success(ShellResult("enabled")) }

        val res = history.undoEntry("tv1", transport, entry.id)
        assertTrue(res.isSuccess)
        assertEquals("pm enable --user 0 com.example.ads", transport.commands.single())
        assertTrue(history.getHistory("tv1").single().undone)
    }

    @Test
    fun returnToShippedStateDiffsCurrentAgainstInitialSnapshot() = runTest {
        val store = InMemoryTvKeyValueStore()
        val history = TvHistoryAndRestore(store)
        history.saveShippedSnapshot("tv1", setOf("com.shipped.off"))

        val transport = FakeTvTransport { cmd ->
            if (cmd == "pm list packages -d") {
                Result.success(ShellResult("package:com.added.off"))
            } else {
                Result.success(ShellResult("ok"))
            }
        }
        val changes = history.returnToShippedState("tv1", transport).getOrThrow()
        assertEquals(2, changes)
        assertTrue(transport.commands.contains("pm enable --user 0 com.added.off"))
        assertTrue(transport.commands.contains("pm disable-user --user 0 com.shipped.off"))
    }
}
