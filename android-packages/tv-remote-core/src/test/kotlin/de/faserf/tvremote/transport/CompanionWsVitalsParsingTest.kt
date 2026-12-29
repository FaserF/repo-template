// SPDX-License-Identifier: MIT
package de.faserf.tvremote.transport

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CompanionWsVitalsParsingTest {
    @Test
    fun parsesEnrichedVitalsNowPlayingPayload() {
        val vitals = JSONObject(
            """
            {
              "foreground_app": "org.smarttube.stable",
              "foreground_app_name": "SmartTube",
              "volume_level": 0.42,
              "is_volume_muted": false,
              "now_playing": {
                "active": true,
                "playing": true,
                "state": "playing",
                "title": "Test Video",
                "artist": "Channel One",
                "album": "Playlist A",
                "package": "org.smarttube.stable",
                "app_label": "SmartTube",
                "position_ms": 125000,
                "duration_ms": 600000,
                "artwork_uri": "http://127.0.0.1:8765/api/v1/media/artwork",
                "can_skip_next": true,
                "can_skip_prev": false
              }
            }
            """.trimIndent(),
        )
        val parsed = CompanionWsTransport.parseVitalsNowPlayingJson(vitals)
        assertNotNull(parsed)
        assertTrue(parsed!!.isActive)
        assertTrue(parsed.isPlaying)
        assertEquals("Test Video", parsed.title)
        assertEquals("Channel One", parsed.artist)
        assertEquals("Playlist A", parsed.album)
        assertEquals("org.smarttube.stable", parsed.appPackage)
        assertEquals("SmartTube", parsed.appLabel)
        assertEquals(125000L, parsed.positionMs)
        assertEquals(600000L, parsed.durationMs)
        assertEquals(42, parsed.volumePercent)
        assertTrue(parsed.canSkipNext)
    }

    @Test
    fun parsesLegacyNowPlayingPayloadWithFallbacks() {
        val legacy = JSONObject()
            .put("state", "paused")
            .put("title", "Movie Title")
            .put("package", "com.netflix.ninja")
        val parsed = CompanionWsTransport.parseNowPlayingJson(legacy)
        assertTrue(parsed.isActive)
        assertEquals(false, parsed.isPlaying)
        assertEquals("com.netflix.ninja", parsed.appPackage)
    }
}
