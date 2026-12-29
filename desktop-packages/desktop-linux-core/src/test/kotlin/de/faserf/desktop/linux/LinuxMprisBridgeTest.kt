// SPDX-License-Identifier: MIT
package de.faserf.desktop.linux

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LinuxMprisBridgeTest {
    @Test
    fun `metadata formats mpris status and dbus map cleanly`() {
        val meta = LinuxMprisMetadata(
            title = "Test Track",
            artist = "FaserF",
            album = "Cevlon",
            artworkUrl = "https://example.invalid/cover.jpg",
            isPlaying = true,
            positionMs = 10_000L,
            durationMs = 120_000L,
        )
        assertEquals("Playing", meta.playbackStatus())
        val map = meta.toDbusMetadataMap()
        assertEquals("Test Track", map["xesam:title"])
        assertEquals("FaserF", map["xesam:artist"])
        assertEquals("120000000", map["mpris:length"])
    }

    @Test
    fun `sync respects disabled toggle and tracks last metadata`() {
        val meta = LinuxMprisMetadata(title = "Off Test", isPlaying = false)
        assertFalse(LinuxMprisBridge.syncMetadata(meta, enabled = false))
        LinuxMprisBridge.syncMetadata(meta, enabled = true)
        assertEquals("Off Test", LinuxMprisBridge.lastSynced?.title)
        assertTrue(meta.playbackStatus() == "Paused")
    }
}
