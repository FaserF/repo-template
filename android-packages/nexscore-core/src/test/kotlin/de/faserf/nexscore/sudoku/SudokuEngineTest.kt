// SPDX-License-Identifier: MIT
package de.faserf.nexscore.sudoku

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SudokuEngineTest {
    @Test
    fun generatesValidUniquePuzzlesForAllFourVariants() {
        for (variant in SudokuVariant.entries) {
            val grid = SudokuGeneratorAndCampaign.generate(variant, SudokuDifficulty.EASY, "test_${variant.name}")
            assertEquals(variant.totalCells, grid.size)

            val solution = IntArray(grid.size) { grid[it].value }
            assertTrue("Solution invalid for $variant", SudokuSolverAndAnalyzer.isSolvedAndValid(solution, variant))

            val givens = IntArray(grid.size) { if (grid[it].isOriginal) grid[it].currentValue else 0 }
            assertTrue("Puzzle not unique for $variant", SudokuSolverAndAnalyzer.hasUniqueSolution(givens, variant))
            assertEquals(1, SudokuSolverAndAnalyzer.countSolutions(givens, variant, limit = 2))

            val solved = SudokuSolverAndAnalyzer.solve(givens, variant)
            assertNotNull("Solver failed for $variant", solved)
            assertArrayEquals(solution, solved)
        }
    }

    @Test
    fun deterministicSeededGenerationMatchesAcrossCalls() {
        val a = SudokuGeneratorAndCampaign.generate(SudokuVariant.DIAGONAL_X, SudokuDifficulty.MEDIUM, "same_seed_42")
        val b = SudokuGeneratorAndCampaign.generate(SudokuVariant.DIAGONAL_X, SudokuDifficulty.MEDIUM, "same_seed_42")
        assertEquals(a.map { it.value }, b.map { it.value })
        assertEquals(a.map { it.currentValue }, b.map { it.currentValue })
    }

    @Test
    fun solverEnforcesDiagonalXAndHyperWindokuConstraints() {
        // Empty 9x9 diagonal X conflict check: placing duplicate on main diagonal must fail validation
        val diagBoard = IntArray(81)
        diagBoard[0] = 5
        assertFalse(SudokuSolverAndAnalyzer.isValid(diagBoard, 5, 40, SudokuVariant.DIAGONAL_X)) // (4,4) main diag
        assertTrue(SudokuSolverAndAnalyzer.isValid(diagBoard, 5, 40, SudokuVariant.STANDARD_9X9))

        // Anti-diagonal check: (0,8) and (8,0)
        diagBoard[8] = 7
        assertFalse(SudokuSolverAndAnalyzer.isValid(diagBoard, 7, 72, SudokuVariant.DIAGONAL_X))

        // Hyper window check: (1,1) and (3,3) share window [1..3, 1..3]
        val hyperBoard = IntArray(81)
        hyperBoard[1 * 9 + 1] = 3
        assertFalse(SudokuSolverAndAnalyzer.isValid(hyperBoard, 3, 3 * 9 + 3, SudokuVariant.HYPER_WINDOKU))
        // Window [5..7, 5..7]
        hyperBoard[5 * 9 + 5] = 8
        assertFalse(SudokuSolverAndAnalyzer.isValid(hyperBoard, 8, 7 * 9 + 7, SudokuVariant.HYPER_WINDOKU))
    }

    @Test
    fun uniquenessCounterDetectsMultipleSolutions() {
        val emptyMini = IntArray(36)
        assertEquals(2, SudokuSolverAndAnalyzer.countSolutions(emptyMini, SudokuVariant.MINI_6X6, limit = 2))
        assertFalse(SudokuSolverAndAnalyzer.hasUniqueSolution(emptyMini, SudokuVariant.MINI_6X6))
    }

    @Test
    fun findsAllFourLogicalHintTypes() {
        val solution = intArrayOf(
            1, 2, 3, 4, 5, 6,
            4, 5, 6, 1, 2, 3,
            2, 3, 1, 5, 6, 4,
            5, 6, 4, 2, 3, 1,
            3, 1, 2, 6, 4, 5,
            6, 4, 5, 3, 1, 2,
        )
        assertTrue(SudokuSolverAndAnalyzer.isSolvedAndValid(solution, SudokuVariant.MINI_6X6))

        // 1. NAKED_SINGLE: remove only cell (0,0)
        val nakedGrid = makeGrid(solution, setOf(0))
        val nakedHint = SudokuSolverAndAnalyzer.findHint(nakedGrid, SudokuVariant.MINI_6X6)
        assertNotNull(nakedHint)
        assertEquals(SudokuHint.NAKED_SINGLE, nakedHint!!.hint)
        assertEquals(0, nakedHint.cellIndex)
        assertEquals(1, nakedHint.value)

        // 2. HIDDEN_ROW (cands for (0,0) = {1,6}; 1 is unique in row 0)
        val rowRemoved = setOf(0, 4, 5, 6, 8, 10, 13, 14, 17, 22, 24, 25, 26, 27, 28, 30, 34)
        val rowHint = SudokuSolverAndAnalyzer.findHint(makeGrid(solution, rowRemoved), SudokuVariant.MINI_6X6, selectedCellIndex = 0)
        assertNotNull(rowHint)
        assertEquals(SudokuHint.HIDDEN_ROW, rowHint!!.hint)
        assertEquals(0, rowHint.cellIndex)
        assertEquals(1, rowHint.value)

        // 3. HIDDEN_COL (cands for (0,0) = {1,3}; 1 is unique in col 0)
        val colRemoved = setOf(0, 2, 4, 7, 9, 11, 12, 17, 21, 23, 24, 27, 28, 29, 30, 34, 35)
        val colHint = SudokuSolverAndAnalyzer.findHint(makeGrid(solution, colRemoved), SudokuVariant.MINI_6X6, selectedCellIndex = 0)
        assertNotNull(colHint)
        assertEquals(SudokuHint.HIDDEN_COL, colHint!!.hint)
        assertEquals(0, colHint.cellIndex)
        assertEquals(1, colHint.value)

        // 4. HIDDEN_BLOCK (cands for (0,0) = {1,2}; 1 is unique in box 0)
        val blockRemoved = setOf(0, 1, 3, 4, 7, 9, 11, 12, 14, 17, 19, 21, 28, 30, 32, 33, 34, 35)
        val blockHint = SudokuSolverAndAnalyzer.findHint(makeGrid(solution, blockRemoved), SudokuVariant.MINI_6X6, selectedCellIndex = 0)
        assertNotNull(blockHint)
        assertEquals(SudokuHint.HIDDEN_BLOCK, blockHint!!.hint)
        assertEquals(0, blockHint.cellIndex)
        assertEquals(1, blockHint.value)

        // 5. REVEAL fallback (no naked or hidden single for cell (0,0))
        val revealRemoved = setOf(0, 1, 2, 3, 4, 7, 13, 14, 15, 17, 18, 21, 23, 29, 33, 34)
        val revealHint = SudokuSolverAndAnalyzer.findHint(makeGrid(solution, revealRemoved), SudokuVariant.MINI_6X6, selectedCellIndex = 0)
        assertNotNull(revealHint)
        assertEquals(SudokuHint.REVEAL, revealHint!!.hint)
        assertEquals(0, revealHint.cellIndex)
        assertEquals(1, revealHint.value)
    }

    @Test
    fun allTwentyCampaignLevelsGenerateValidUniquePuzzles() {
        assertEquals(20, SudokuGeneratorAndCampaign.CAMPAIGN_LEVELS.size)
        for (level in SudokuGeneratorAndCampaign.CAMPAIGN_LEVELS) {
            val state = SudokuGeneratorAndCampaign.generateCampaignLevel(level.levelId)
            assertEquals(level.levelId, state.campaignLevelId)
            assertEquals(level.variant, state.variant)
            assertEquals(level.difficulty, state.difficulty)
            assertEquals(level.maxMistakes, state.maxMistakes)
            assertTrue(
                "Campaign level ${level.levelId} solution invalid",
                SudokuSolverAndAnalyzer.isSolvedAndValid(state.solutionValuesArray(), level.variant),
            )
            assertTrue(
                "Campaign level ${level.levelId} not unique",
                SudokuSolverAndAnalyzer.hasUniqueSolution(state.givensArray(), level.variant),
            )
        }
    }

    @Test
    fun shareCodecRoundTripsAllVariantsAndRejectsInvalidCodes() {
        val urlSafeRegex = Regex("^[A-Za-z0-9_-]+$")
        for (variant in SudokuVariant.entries) {
            val original = SudokuGeneratorAndCampaign.generateBoard(variant, SudokuDifficulty.HARD, "share_${variant.name}")
            val code = SudokuShareCodec.encode(original)
            assertTrue("Share code not URL-safe: $code", urlSafeRegex.matches(code))

            val decoded = SudokuShareCodec.decode(code)
            assertNotNull("Failed to decode $code", decoded)
            assertEquals(original.variant, decoded!!.variant)
            assertEquals(original.difficulty, decoded.difficulty)
            assertArrayEquals(original.givensArray(), decoded.givensArray())
            assertArrayEquals(original.solutionValuesArray(), decoded.solutionValuesArray())
        }
        assertNull(SudokuShareCodec.decode(""))
        assertNull(SudokuShareCodec.decode("!!!invalid!!!"))
        assertNull(SudokuShareCodec.decode("AAAA"))
    }

    @Test
    fun boardStateJsonAndStatsRoundTrip() {
        val board = SudokuGeneratorAndCampaign.generateBoard(SudokuVariant.MINI_6X6, SudokuDifficulty.EASY, "json_rt")
        val emptyIdx = board.grid.indexOfFirst { !it.isOriginal }
        val r = emptyIdx / 6
        val c = emptyIdx % 6
        val updated = board.placeValue(r, c, board.grid[emptyIdx].value)
        val restored = SudokuBoardState.fromJson(updated.toJson())
        assertEquals(updated.variant, restored.variant)
        assertEquals(updated.difficulty, restored.difficulty)
        assertEquals(updated.grid[emptyIdx].currentValue, restored.grid[emptyIdx].currentValue)

        val stats = SudokuStats().recordGame(won = true, timeSeconds = 120).recordGame(won = true, timeSeconds = 80)
        val restoredStats = SudokuStats.fromJson(stats.toJson())
        assertEquals(2, restoredStats.gamesPlayed)
        assertEquals(2, restoredStats.gamesWon)
        assertEquals(80, restoredStats.bestTimeSeconds)
        assertEquals(100, restoredStats.averageTimeSeconds)
        assertEquals(2, restoredStats.longestStreak)
    }

    private fun makeGrid(solution: IntArray, removed: Set<Int>): List<SudokuCell> =
        List(solution.size) { idx ->
            val r = idx / 6
            val c = idx % 6
            val v = if (idx in removed) 0 else solution[idx]
            SudokuCell(row = r, col = c, value = solution[idx], currentValue = v, isOriginal = v != 0)
        }
}
