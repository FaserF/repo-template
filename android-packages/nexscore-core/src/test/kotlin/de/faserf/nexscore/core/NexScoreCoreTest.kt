// SPDX-License-Identifier: MIT
package de.faserf.nexscore.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NexScoreCoreTest {

    @Test
    fun `catalog contains exactly 29 unique experiences across all categories`() {
        val games = GameCatalog.ALL_GAMES
        assertEquals(29, games.size)
        assertEquals(29, games.map { it.id }.toSet().size)

        assertEquals(13, GameCatalog.byCategory(GameCategory.SCOREBOARD).size)
        assertEquals(7, GameCatalog.byCategory(GameCategory.DIGITAL).size)
        assertEquals(4, GameCatalog.byCategory(GameCategory.BOARD_GAME).size)
        assertEquals(4, GameCatalog.byCategory(GameCategory.PARTY_DECK).size)
        assertEquals(1, GameCatalog.byCategory(GameCategory.SUDOKU).size)

        assertNotNull(GameCatalog.byId("wizard"))
        assertNotNull(GameCatalog.byId("volleyball"))
        assertNotNull(GameCatalog.byId("volleyball_beach"))
        assertNotNull(GameCatalog.byId("skyjo"))
        assertNotNull(GameCatalog.byId("doppelkopf"))
        assertNotNull(GameCatalog.byId("connect4"))
        assertNotNull(GameCatalog.byId("schafkopf_digital"))
        assertNotNull(GameCatalog.byId("sudoku"))
        assertNotNull(GameCatalog.byId("sipdeck"))
        assertNotNull(GameCatalog.byId("wizard_digital"))
        assertNull(GameCatalog.byId("does_not_exist"))
    }

    @Test
    fun `undo redo stack is immutable and supports push undo redo reset and maxHistory`() {
        val s0 = UndoRedoStack.of(0, maxHistory = 3)
        assertFalse(s0.canUndo)
        assertFalse(s0.canRedo)
        assertEquals(0, s0.current)

        val s1 = s0.push(1)
        val s2 = s1.push(2)
        val s3 = s2.push(3)
        val s4 = s3.push(4)

        // Immutability check
        assertEquals(0, s0.current)
        assertEquals(1, s1.current)
        assertEquals(4, s4.current)
        assertEquals(3, s4.undoCount)

        // Undo sequence (history holds 1, 2, 3 because maxHistory = 3 trimmed 0)
        val u1 = s4.undo()
        assertEquals(3, u1.current)
        assertTrue(u1.canRedo)
        val u2 = u1.undo()
        assertEquals(2, u2.current)
        val u3 = u2.undo()
        assertEquals(1, u3.current)
        assertFalse(u3.canUndo)

        // Redo and branch overwrite
        val r1 = u3.redo()
        assertEquals(2, r1.current)
        assertEquals(2, r1.redoCount)
        val branched = r1.push(99)
        assertEquals(99, branched.current)
        assertFalse(branched.canRedo)

        // Reset clears both stacks
        val reset = branched.reset(42)
        assertEquals(42, reset.current)
        assertFalse(reset.canUndo)
        assertFalse(reset.canRedo)
    }

    @Test
    fun `json codec round trips full backup with players groups sessions and leaderboards`() {
        val backup = NexScoreBackup(
            version = 1,
            exportedAtIso = "2026-12-26T01:30:00Z",
            players = listOf(
                Player(id = "p1", name = "Alice", avatarColor = "#FF5722", emoji = "🦊", ownerUid = "u1"),
                Player(id = "p2", name = "Bob", avatarColor = "#2196F3", emoji = null, ownerUid = null, isDeleted = true),
            ),
            groups = listOf(
                PlayerGroup(id = "g1", name = "Friday Night", playerIds = listOf("p1", "p2")),
            ),
            sessions = listOf(
                GameSession(
                    id = "s1",
                    gameType = "wizard",
                    startTimeIso = "2026-12-25T20:00:00Z",
                    endTimeIso = "2026-12-25T21:15:00Z",
                    durationSeconds = 4500L,
                    players = listOf("p1", "p2"),
                    scores = mapOf("p1" to 120, "p2" to 80),
                    gameDataJson = """{"variant":"STANDARD"}""",
                    ownerUid = "u1",
                    completed = true,
                ),
            ),
            leaderboards = mapOf(
                "wizard" to listOf(
                    LeaderboardEntry(
                        playerId = "p1",
                        playerName = "Alice",
                        gamesPlayed = 10,
                        wins = 6,
                        totalScore = 1120,
                        bestScore = 210,
                    ),
                ),
            ),
        )

        val encoded = NexScoreJsonCodec.encodeBackup(backup)
        val decoded = NexScoreJsonCodec.decodeBackup(encoded)

        assertEquals(backup, decoded)
        assertEquals(0.6, decoded.leaderboards.getValue("wizard").first().winRate, 0.0001)
        assertNull(decoded.players[1].emoji)
        assertNull(decoded.players[1].ownerUid)
        assertTrue(decoded.players[1].isDeleted)
    }

    @Test
    fun `json codec decodes session with object gameData payload`() {
        val raw = """
            {
              "version": 1,
              "exportedAt": "2026-12-26T00:00:00Z",
              "players": [],
              "groups": [],
              "sessions": [{
                "id": "s2",
                "gameType": "qwixx",
                "startTime": "2026-12-25T19:00:00Z",
                "players": ["p1"],
                "scores": {"p1": 42},
                "gameData": {"locked": ["RED"]}
              }],
              "leaderboards": {}
            }
        """.trimIndent()

        val decoded = NexScoreJsonCodec.decodeBackup(raw)
        assertEquals(1, decoded.sessions.size)
        assertEquals("""{"locked":["RED"]}""", decoded.sessions.first().gameDataJson)
        assertEquals(42, decoded.sessions.first().scores["p1"])
    }
}
