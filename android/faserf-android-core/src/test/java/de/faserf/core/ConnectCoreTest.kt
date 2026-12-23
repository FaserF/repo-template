package de.faserf.core

import de.faserf.core.connect.BackoffSchedule
import de.faserf.core.connect.DiscoveryParser
import de.faserf.core.connect.PlaybackSnapshot
import de.faserf.core.connect.PlaybackStateReducer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ConnectCoreTest {
    @Test
    fun `backoff schedule grows exponentially and caps at max`() {
        assertEquals(1000L, BackoffSchedule.delayMs(0, jitterFactor = 0.0))
        assertEquals(4000L, BackoffSchedule.delayMs(2, jitterFactor = 0.0))
        assertEquals(30000L, BackoffSchedule.delayMs(10, jitterFactor = 0.0))
        assertEquals(1200L, BackoffSchedule.delayMs(0, jitterFactor = 0.2, randomUnit = 1.0))
    }

    @Test
    fun `reducer applies snapshot and rejects stale state diffs`() {
        val snapMsg = JSONObject()
            .put("type", "snapshot")
            .put("rev", 3)
            .put(
                "state",
                JSONObject()
                    .put("is_playing", true)
                    .put("position_ms", 5000)
                    .put("user_queue", JSONArray().put(JSONObject().put("id", "t1").put("title", "Track 1"))),
            )
        val snap = PlaybackStateReducer.apply(PlaybackSnapshot(), snapMsg)
        assertTrue(snap.isPlaying)
        assertEquals(3L, snap.rev)
        assertEquals(1, snap.queue.size)

        val stale = PlaybackStateReducer.apply(
            snap,
            JSONObject().put("type", "state").put("rev", 2).put("state", JSONObject().put("is_playing", false)),
        )
        assertTrue(stale.isPlaying)

        val next = PlaybackStateReducer.apply(
            snap,
            JSONObject().put("type", "state").put("rev", 4).put("state", JSONObject().put("is_playing", false)),
        )
        assertEquals(false, next.isPlaying)
        assertEquals(1, next.queue.size)
    }

    @Test
    fun `discovery parser handles TXT records and MQTT JSON`() {
        val txt = DiscoveryParser.parseTxtRecord(
            logicalService = "media_hub",
            serviceName = "Revera",
            hostAddress = "192.168.1.10",
            port = 8098,
            attrs = mapOf("version" to "1.4.0", "auth_modes" to "tv_qr,bearer", "capabilities" to "audio,ws"),
        )
        assertNotNull(txt)
        assertEquals("http://192.168.1.10:8098", txt!!.baseUrl)
        assertEquals(listOf("tv_qr", "bearer"), txt.authModes)
        assertEquals(listOf("audio", "ws"), txt.capabilities)

        val json = DiscoveryParser.parseAnnouncementJson(
            """{"service":"media_hub","instance_id":"ha1","version":"1.4.0","base_url":"http://10.0.0.2:8098/","auth_modes":["bearer"]}""",
        )
        assertEquals("http://10.0.0.2:8098", json?.baseUrl)
        assertEquals("ha1", json?.instanceId)
    }
}
