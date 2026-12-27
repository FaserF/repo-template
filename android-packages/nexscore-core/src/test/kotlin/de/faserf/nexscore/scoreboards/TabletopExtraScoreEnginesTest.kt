// SPDX-License-Identifier: MIT
package de.faserf.nexscore.scoreboards

import de.faserf.nexscore.core.GameCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TabletopExtraScoreEnginesTest {
    @Test
    fun `catalog registers all 29 canonical games`() {
        assertEquals(29, GameCatalog.ALL_GAMES.size)
        assertTrue(GameCatalog.byId("schafkopf_digital") != null)
        assertTrue(GameCatalog.byId("volleyball_beach") != null)
        assertTrue(GameCatalog.byId("skyjo") != null)
        assertTrue(GameCatalog.byId("doppelkopf") != null)
        assertTrue(GameCatalog.byId("connect4") != null)
        assertTrue(GameCatalog.byId("checkers") != null)
        assertTrue(GameCatalog.byId("reversi") != null)
        assertTrue(GameCatalog.byId("ultimate_ttt") != null)
    }

    @Test
    fun `skyjo doubles positive ender score when not strictly lowest`() {
        val eng = SkyjoScoreEngine(SkyjoState(listOf("a", "b")))
        eng.addRound(mapOf("a" to 12, "b" to 12), roundEnderId = "a")
        assertEquals(24, eng.state.totalScores()["a"])
        assertEquals(12, eng.state.totalScores()["b"])
        assertEquals("b", eng.state.leaderId)
        eng.addRound(mapOf("a" to -2, "b" to 90), roundEnderId = "a")
        assertTrue(eng.state.isGameOver)
        assertEquals(SkyjoState.fromJson(eng.state.toJson()).totalScores(), eng.state.totalScores())
    }

    @Test
    fun `doppelkopf keeps zero sum payouts and bock multiplier`() {
        val eng = DoppelkopfScoreEngine(DoppelkopfState(listOf("a", "b", "c", "d")))
        eng.queueBockRounds(1)
        eng.addRound(
            DoppelkopfRound(
                roundIndex = 1,
                gameType = DoppelkopfGameType.NORMAL,
                rePlayerIds = setOf("a", "b"),
                reWon = true,
                baseGameValue = 1,
                ansagenCount = 1,
            ),
        )
        val totals = eng.state.totalScores()
        assertEquals(0, totals.values.sum())
        assertEquals(4, totals["a"])
        assertEquals(-4, totals["c"])
    }

    @Test
    fun `schafkopf applies tout and sie multipliers and avoids false ramsch doubling`() {
        val tout = SchafkopfRound(1, SchafkopfGameType.TOUT, "a", baseTariffCents = 10)
        val sie = SchafkopfRound(2, SchafkopfGameType.SIE, "a", baseTariffCents = 10)
        assertEquals(40, tout.calculateGameValueCents())
        assertEquals(80, sie.calculateGameValueCents())

        val partialRamsch = SchafkopfRound(
            roundIndex = 3,
            gameType = SchafkopfGameType.RAMSCH,
            activePlayerId = "a",
            points = mapOf("a" to 75),
            baseTariffCents = 10,
            jungfrauCount = 0,
        )
        val payouts = partialRamsch.calculatePayoutsCents(listOf("a", "b", "c", "d"))
        assertEquals(-30, payouts["a"])
        assertEquals(0, payouts.values.sum())
    }

    @Test
    fun `volleyball rotation tracker rotates clockwise and tracks substitutions`() {
        val tracker = VolleyballRotationTracker(listOf("10", "2", "3", "4", "5", "6"))
        assertEquals("10", tracker.teamA.serverJersey)
        tracker.rotateClockwise(isTeamA = true)
        assertEquals("2", tracker.teamA.serverJersey)
        assertTrue(tracker.substitute(isTeamA = true, zone1To6 = 1, inJersey = "99"))
        assertEquals("99", tracker.teamA.serverJersey)
        assertFalse(tracker.substitute(isTeamA = true, zone1To6 = 9, inJersey = "77"))
    }
}
