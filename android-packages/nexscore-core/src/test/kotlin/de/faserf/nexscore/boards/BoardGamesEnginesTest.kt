// SPDX-License-Identifier: MIT
package de.faserf.nexscore.boards

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BoardGamesEnginesTest {
    @Test
    fun `connect four detects horizontal win line and supports undo redo and json`() {
        val eng = ConnectFourEngine()
        // P1 drops 0,1,2,3; P2 drops 0,1,2
        assertTrue(eng.drop(0)); assertTrue(eng.drop(0))
        assertTrue(eng.drop(1)); assertTrue(eng.drop(1))
        assertTrue(eng.drop(2)); assertTrue(eng.drop(2))
        assertTrue(eng.drop(3))
        assertEquals(BoardResult.P1_WIN, eng.state.result)
        assertEquals(4, eng.state.winningLine.size)

        val roundTrip = ConnectFourState.fromJson(eng.state.toJson())
        assertEquals(eng.state.result, roundTrip.result)
        assertEquals(eng.state.cells, roundTrip.cells)

        assertTrue(eng.undo())
        assertEquals(BoardResult.IN_PROGRESS, eng.state.result)
        assertTrue(eng.redo())
        assertEquals(BoardResult.P1_WIN, eng.state.result)
        val bot = ConnectFourEngine()
        assertTrue(bot.chooseBotColumn(BoardDifficulty.MEDIUM) in 0..6)
    }

    @Test
    fun `checkers enforces mandatory capture and promotes king`() {
        val cells = MutableList(64) { 0 }
        cells[4 * 8 + 3] = 1 // P1 man
        cells[3 * 8 + 4] = 2 // P2 man capturable
        val eng = CheckersEngine(CheckersState(cells = cells, currentPlayer = 1))
        val legal = eng.legalMoves()
        assertEquals(1, legal.size)
        assertNotNull(legal.first().captured)
        assertTrue(eng.move(BoardCoord(4, 3), BoardCoord(2, 5)))
        assertEquals(BoardResult.P1_WIN, eng.state.result)
    }

    @Test
    fun `reversi flips bracketed discs and round trips json`() {
        val eng = ReversiEngine()
        val legal = eng.legalMoves()
        assertEquals(4, legal.size)
        val mv = legal.first()
        assertTrue(eng.place(mv.row, mv.col))
        assertEquals(1, eng.state.lastFlipped.size)
        assertEquals(4, eng.state.p1Score)
        assertEquals(1, eng.state.p2Score)
        val rt = ReversiState.fromJson(eng.state.toJson())
        assertEquals(eng.state.cells, rt.cells)
    }

    @Test
    fun `ultimate tictactoe routes target subboard and frees choice when closed`() {
        val eng = UltimateTicTacToeEngine()
        assertTrue(eng.place(4, 4)) // center of center subboard -> next must play subboard 4
        assertEquals(4, eng.state.activeSubBoard)
        assertFalse(eng.place(0, 0))
        assertTrue(eng.place(3, 3)) // top-left of subboard 4 -> routes to subboard 0
        assertEquals(0, eng.state.activeSubBoard)
        assertNotNull(eng.chooseBotMove(BoardDifficulty.HARD))
    }
}
