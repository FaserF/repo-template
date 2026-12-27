// SPDX-License-Identifier: MIT
package de.faserf.nexscore.core

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NexScoreSnapshotCodecTest {
    @Test
    fun `wraps and unwraps snapshot envelope cleanly`() {
        val raw = NexScoreSnapshotCodec.wrapSnapshot("connect4", """{"currentPlayer":1}""", savedAtMs = 42L)
        val unwrapped = NexScoreSnapshotCodec.unwrapSnapshot(raw)
        assertNotNull(unwrapped)
        assertEquals("connect4", unwrapped?.first)
        assertEquals(1, unwrapped?.second?.optInt("currentPlayer"))
    }

    @Test
    fun `public projection strips secret hands and private projection isolates player hand`() {
        val stateJson = """
            {
              "phase":"PLAYING",
              "round":3,
              "currentPlayerId":"p1",
              "hands":{"p1":["F12","W"],"p2":["I3","J"]},
              "deck":["A1","E5","I9"]
            }
        """.trimIndent()
        val pub = JSONObject(NexScoreSnapshotCodec.projectPublicStageState("wizard_digital", stateJson))
        assertFalse(pub.has("hands"))
        assertFalse(pub.has("deck"))
        assertEquals(2, pub.getJSONObject("handCounts").getInt("p1"))
        assertEquals(3, pub.getInt("deckCount"))

        val p1 = JSONObject(NexScoreSnapshotCodec.projectPrivateSeatState("wizard_digital", stateJson, "p1"))
        assertTrue(p1.getBoolean("isMyTurn"))
        assertEquals(2, p1.getJSONArray("myHand").length())
        assertEquals("F12", p1.getJSONArray("myHand").getString(0))
        assertFalse(p1.has("hands"))
    }

    @Test
    fun `json codec decodes cross-surface web aliases`() {
        val p = NexScoreJsonCodec.decodePlayer(JSONObject("""{"id":"p1","name":"Alice","color":"#123456"}"""))
        assertEquals("#123456", p.avatarColor)
        val s = NexScoreJsonCodec.decodeSession(
            JSONObject("""{"id":"s1","gameId":"skyjo","startedAt":"2026-12-27T00:00:00Z","endedAt":"2026-12-27T00:10:00Z","durationSeconds":600,"players":["p1"],"scores":{"p1":12},"completed":true}"""),
        )
        assertEquals("skyjo", s.gameType)
        assertEquals(12, s.scores["p1"])
        assertEquals(600L, s.durationSeconds)
    }
}
