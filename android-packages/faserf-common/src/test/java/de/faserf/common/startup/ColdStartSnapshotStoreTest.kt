// SPDX-License-Identifier: MIT
package de.faserf.common.startup

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ColdStartSnapshotStoreTest {
    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun roundTripWriteAndReadReturnsFreshValue() = runTest {
        var clock = 1_000L
        val store = ColdStartSnapshotStore(
            dir = temp.root,
            key = "Test Row/Items",
            schemaVersion = 2,
            maxAgeMs = 60_000L,
            nowMs = { clock },
            encode = { it.joinToString("|") },
            decode = { raw -> if (raw.isEmpty()) emptyList() else raw.split("|") },
        )
        store.write(listOf("netflix", "jellyfin", "youtube"))
        clock = 10_000L
        val res = store.read(allowStale = false)
        assertNotNull(res)
        assertEquals(listOf("netflix", "jellyfin", "youtube"), res!!.value)
        assertEquals(1_000L, res.savedAtMs)
        assertFalse(res.isStale)
    }

    @Test
    fun staleSnapshotRespectsAllowStaleFlag() = runTest {
        var clock = 1_000L
        val store = ColdStartSnapshotStore(
            dir = temp.root,
            key = "hero",
            schemaVersion = 1,
            maxAgeMs = 5_000L,
            nowMs = { clock },
            encode = { it },
            decode = { it },
        )
        store.write("cached-hero")
        clock = 100_000L
        assertNull(store.read(allowStale = false))
        val stale = store.read(allowStale = true)
        assertNotNull(stale)
        assertTrue(stale!!.isStale)
        assertEquals("cached-hero", stale.value)
    }

    @Test
    fun schemaMismatchAndCorruptFilesReturnNull() = runTest {
        val v1 = ColdStartSnapshotStore(
            dir = temp.root,
            key = "mismatch",
            schemaVersion = 1,
            encode = { it },
            decode = { it },
        )
        v1.write("old")
        val v2 = ColdStartSnapshotStore(
            dir = temp.root,
            key = "mismatch",
            schemaVersion = 2,
            encode = { it },
            decode = { it },
        )
        assertNull(v2.read())

        File(temp.root, "corrupt.json").writeText("{not-json", Charsets.UTF_8)
        val corrupt = ColdStartSnapshotStore(
            dir = temp.root,
            key = "corrupt",
            schemaVersion = 1,
            encode = { it },
            decode = { it },
        )
        assertNull(corrupt.read())
    }

    @Test
    fun clearDeletesSnapshotFile() = runTest {
        val store = ColdStartSnapshotStore(
            dir = temp.root,
            key = "clearme",
            encode = { it },
            decode = { it },
        )
        store.write("data")
        assertNotNull(store.read())
        store.clear()
        assertNull(store.read())
    }
}
