// SPDX-License-Identifier: MIT
package de.faserf.common.startup

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import java.nio.file.Files

class SessionMemoryStoreTest {
    @Test
    fun restoresLastTabAndScrollWithinTimeoutAndResetsAfterExpiry() {
        val tempDir: File = Files.createTempDirectory("session_mem_test").toFile()
        try {
            var now = 1_000_000L
            val store = SessionMemoryStore(tempDir, "discover_hub_session_v1") { now }
            store.save(tabKey = "NEWS", scrollIndex = 4, scrollOffset = 120)

            now += 10 * 60_000L
            val fresh = store.restoreIfFresh(timeoutMs = 15 * 60_000L, defaultTabKey = "FOR_YOU")
            assertEquals("NEWS", fresh.tabKey)
            assertEquals(4, fresh.scrollIndex)
            assertEquals(120, fresh.scrollOffset)

            now += 6 * 60_000L
            val expired = store.restoreIfFresh(timeoutMs = 15 * 60_000L, defaultTabKey = "FOR_YOU")
            assertEquals("FOR_YOU", expired.tabKey)
            assertEquals(0, expired.scrollIndex)
            assertEquals(0, expired.scrollOffset)
        } finally {
            tempDir.deleteRecursively()
        }
    }
}
