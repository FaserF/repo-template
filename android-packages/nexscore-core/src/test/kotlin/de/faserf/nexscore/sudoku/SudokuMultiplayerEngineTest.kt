// SPDX-License-Identifier: MIT
package de.faserf.nexscore.sudoku

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class SudokuMultiplayerEngineTest {
    @Test
    fun coopAttributionAndBotMoveStepper() {
        val engine = SudokuMultiplayerEngine(Random(7))
        val players = listOf(
            SudokuPlayerSlot("human", "Alice", "#22C55E", isBot = false),
            SudokuPlayerSlot("bot1", "HAL", "#3B82F6", isBot = true),
        )
        var state = engine.createGame(
            variant = SudokuVariant.MINI_6X6,
            difficulty = SudokuDifficulty.EASY,
            seed = "mp_coop",
            players = players,
            mode = SudokuMultiplayerMode.COOP,
            isVsBots = true,
            botDifficulty = SudokuBotDifficulty.HARD,
        )

        val openIdx = state.board.grid.indexOfFirst { !it.isOriginal }
        val r = openIdx / 6
        val c = openIdx % 6
        state = engine.placeMove(state, "human", r, c, state.board.grid[openIdx].value)
        assertEquals("human", state.filledByPlayerId(r, c))
        assertEquals("#22C55E", state.filledByColor(r, c))
        assertEquals(50, state.players.first { it.playerId == "human" }.score)

        state = engine.stepBotMove(state, "bot1")
        assertEquals(1, state.players.first { it.playerId == "bot1" }.cellsFilled)
        assertTrue(state.attributions.values.any { it.filledByPlayerId == "bot1" && it.filledByColor == "#3B82F6" })

        val roundTrip = SudokuMultiplayerState.fromJson(state.toJson())
        assertEquals(state.attributions, roundTrip.attributions)
        assertEquals(state.botDifficulty, roundTrip.botDifficulty)
    }

    @Test
    fun competitiveScoringMistakesAndCompletion() {
        val engine = SudokuMultiplayerEngine(Random(11))
        val players = listOf(
            SudokuPlayerSlot("p1", "P1", "#EF4444"),
            SudokuPlayerSlot("p2", "P2", "#F59E0B"),
        )
        var state = engine.createGame(
            variant = SudokuVariant.MINI_6X6,
            difficulty = SudokuDifficulty.EASY,
            seed = "mp_comp",
            players = players,
            mode = SudokuMultiplayerMode.COMPETITIVE,
        )
        val openIndices = state.board.grid.indices.filter { !state.board.grid[it].isOriginal }
        val first = openIndices.first()
        val wrong = if (state.board.grid[first].value == 1) 2 else 1
        state = engine.placeMove(state, "p1", first / 6, first % 6, wrong)
        assertNull(state.filledByPlayerId(first / 6, first % 6))
        assertEquals(1, state.players.first { it.playerId == "p1" }.mistakes)

        for (idx in openIndices) {
            state = engine.placeMove(state, "p2", idx / 6, idx % 6, state.board.grid[idx].value)
        }
        assertTrue(state.isFinished)
        assertEquals(listOf("p2"), state.winnerPlayerIds)
        assertNotNull(state.filledByPlayerId(first / 6, first % 6))
    }
}
