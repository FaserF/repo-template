// SPDX-License-Identifier: MIT
package de.faserf.nexscore.sudoku

object SudokuSolverAndAnalyzer {
    private const val HYPER_END_1 = 3
    private const val HYPER_START_2 = 5
    private const val HYPER_END_2 = 7

    /** Returns [rStart, rEnd, cStart, cEnd] if (row, col) lies in a Windoku hyper window. */
    fun getHyperRegion(row: Int, col: Int): IntArray? = when {
        row in 1..HYPER_END_1 && col in 1..HYPER_END_1 -> intArrayOf(1, 3, 1, 3)
        row in 1..HYPER_END_1 && col in HYPER_START_2..HYPER_END_2 -> intArrayOf(1, 3, 5, 7)
        row in HYPER_START_2..HYPER_END_2 && col in 1..HYPER_END_1 -> intArrayOf(5, 7, 1, 3)
        row in HYPER_START_2..HYPER_END_2 && col in HYPER_START_2..HYPER_END_2 -> intArrayOf(5, 7, 5, 7)
        else -> null
    }

    fun isValid(board: IntArray, value: Int, index: Int, variant: SudokuVariant): Boolean {
        val size = variant.size
        val row = index / size
        val col = index % size

        for (c in 0 until size) {
            if (c != col && board[row * size + c] == value) return false
        }
        for (r in 0 until size) {
            if (r != row && board[r * size + col] == value) return false
        }

        val boxRowStart = (row / variant.boxRows) * variant.boxRows
        val boxColStart = (col / variant.boxCols) * variant.boxCols
        for (r in boxRowStart until boxRowStart + variant.boxRows) {
            for (c in boxColStart until boxColStart + variant.boxCols) {
                if ((r != row || c != col) && board[r * size + c] == value) return false
            }
        }

        if (variant.hasDiagonals) {
            if (row == col) {
                for (i in 0 until size) {
                    if (i != row && board[i * size + i] == value) return false
                }
            }
            if (row == size - 1 - col) {
                for (i in 0 until size) {
                    if (i != row && board[i * size + (size - 1 - i)] == value) return false
                }
            }
        }

        if (variant.hasHyperWindows) {
            val hyper = getHyperRegion(row, col)
            if (hyper != null) {
                for (r in hyper[0]..hyper[1]) {
                    for (c in hyper[2]..hyper[3]) {
                        if ((r != row || c != col) && board[r * size + c] == value) return false
                    }
                }
            }
        }
        return true
    }

    fun getCandidates(board: IntArray, index: Int, variant: SudokuVariant): Set<Int> {
        val size = variant.size
        val row = index / size
        val col = index % size
        val used = BooleanArray(size + 1)

        for (c in 0 until size) {
            val v = board[row * size + c]
            if (v in 1..size) used[v] = true
        }
        for (r in 0 until size) {
            val v = board[r * size + col]
            if (v in 1..size) used[v] = true
        }
        val boxRowStart = (row / variant.boxRows) * variant.boxRows
        val boxColStart = (col / variant.boxCols) * variant.boxCols
        for (r in boxRowStart until boxRowStart + variant.boxRows) {
            for (c in boxColStart until boxColStart + variant.boxCols) {
                val v = board[r * size + c]
                if (v in 1..size) used[v] = true
            }
        }
        if (variant.hasDiagonals) {
            if (row == col) {
                for (i in 0 until size) {
                    val v = board[i * size + i]
                    if (v in 1..size) used[v] = true
                }
            }
            if (row == size - 1 - col) {
                for (i in 0 until size) {
                    val v = board[i * size + (size - 1 - i)]
                    if (v in 1..size) used[v] = true
                }
            }
        }
        if (variant.hasHyperWindows) {
            val hyper = getHyperRegion(row, col)
            if (hyper != null) {
                for (r in hyper[0]..hyper[1]) {
                    for (c in hyper[2]..hyper[3]) {
                        val v = board[r * size + c]
                        if (v in 1..size) used[v] = true
                    }
                }
            }
        }

        val result = linkedSetOf<Int>()
        for (v in 1..size) {
            if (!used[v]) result.add(v)
        }
        return result
    }

    /** Backtracking solver with MRV (minimum remaining values) heuristic. */
    fun solve(puzzle: IntArray, variant: SudokuVariant): IntArray? {
        if (puzzle.size != variant.totalCells) return null
        val board = puzzle.copyOf()
        for (i in board.indices) {
            val v = board[i]
            if (v != 0) {
                if (v !in 1..variant.size || !isValid(board, v, i, variant)) return null
            }
        }
        return if (solveMrv(board, variant)) board else null
    }

    /** Counts solutions up to [limit] (default 2) for fast uniqueness checks. */
    fun countSolutions(puzzle: IntArray, variant: SudokuVariant, limit: Int = 2): Int {
        if (puzzle.size != variant.totalCells || limit <= 0) return 0
        val board = puzzle.copyOf()
        for (i in board.indices) {
            val v = board[i]
            if (v != 0 && (v !in 1..variant.size || !isValid(board, v, i, variant))) {
                return 0
            }
        }
        return countMrv(board, variant, 0, limit)
    }

    fun hasUniqueSolution(puzzle: IntArray, variant: SudokuVariant): Boolean =
        countSolutions(puzzle, variant, limit = 2) == 1

    fun isSolvedAndValid(board: IntArray, variant: SudokuVariant): Boolean {
        if (board.size != variant.totalCells) return false
        for (i in board.indices) {
            val v = board[i]
            if (v !in 1..variant.size || !isValid(board, v, i, variant)) return false
        }
        return true
    }

    fun validateCells(grid: List<SudokuCell>, variant: SudokuVariant): List<SudokuCell> {
        val values = IntArray(grid.size) { grid[it].currentValue }
        return grid.mapIndexed { idx, cell ->
            if (cell.currentValue == 0) {
                cell.copy(isError = false)
            } else {
                val valid = isValid(values, cell.currentValue, idx, variant)
                cell.copy(isError = !valid)
            }
        }
    }

    /**
     * Finds the next logical step: NAKED_SINGLE, HIDDEN_ROW, HIDDEN_COL, HIDDEN_BLOCK,
     * or REVEAL fallback. Prioritizes [selectedCellIndex] when empty.
     */
    fun findHint(
        grid: List<SudokuCell>,
        variant: SudokuVariant,
        selectedCellIndex: Int? = null,
    ): SudokuHintResult? {
        val size = variant.size
        val values = IntArray(grid.size) { grid[it].currentValue }
        val candidates = Array(grid.size) { idx ->
            if (values[idx] == 0) getCandidates(values, idx, variant) else emptySet()
        }

        if (selectedCellIndex != null && selectedCellIndex in grid.indices && values[selectedCellIndex] == 0) {
            val cellHint = analyzeCell(grid, values, candidates, selectedCellIndex, variant)
            if (cellHint != null) return cellHint
            val r = selectedCellIndex / size
            val c = selectedCellIndex % size
            val valSolution = grid[selectedCellIndex].value
            return SudokuHintResult(
                cellIndex = selectedCellIndex,
                row = r,
                col = c,
                value = valSolution,
                hint = SudokuHint.REVEAL,
                explanationArgs = listOf("${r + 1}", "${c + 1}", "$valSolution"),
            )
        }

        for (i in grid.indices) {
            if (values[i] == 0 && candidates[i].size == 1) {
                val valFound = candidates[i].first()
                val r = i / size
                val c = i % size
                return SudokuHintResult(
                    cellIndex = i,
                    row = r,
                    col = c,
                    value = valFound,
                    hint = SudokuHint.NAKED_SINGLE,
                    explanationArgs = listOf("${r + 1}", "${c + 1}", "$valFound", "$size"),
                )
            }
        }

        for (r in 0 until size) {
            for (v in 1..size) {
                var count = 0
                var target = -1
                for (c in 0 until size) {
                    val idx = r * size + c
                    if (values[idx] == 0 && v in candidates[idx]) {
                        count++
                        target = idx
                    }
                }
                if (count == 1) {
                    val c = target % size
                    return SudokuHintResult(target, r, c, v, SudokuHint.HIDDEN_ROW, listOf("${r + 1}", "$v", "${c + 1}"))
                }
            }
        }

        for (c in 0 until size) {
            for (v in 1..size) {
                var count = 0
                var target = -1
                for (r in 0 until size) {
                    val idx = r * size + c
                    if (values[idx] == 0 && v in candidates[idx]) {
                        count++
                        target = idx
                    }
                }
                if (count == 1) {
                    val r = target / size
                    return SudokuHintResult(target, r, c, v, SudokuHint.HIDDEN_COL, listOf("${c + 1}", "$v", "${r + 1}"))
                }
            }
        }

        for (b in 0 until variant.numBoxes) {
            val startRow = (b / variant.boxesPerRow) * variant.boxRows
            val startCol = (b % variant.boxesPerRow) * variant.boxCols
            for (v in 1..size) {
                var count = 0
                var target = -1
                for (r in startRow until startRow + variant.boxRows) {
                    for (c in startCol until startCol + variant.boxCols) {
                        val idx = r * size + c
                        if (values[idx] == 0 && v in candidates[idx]) {
                            count++
                            target = idx
                        }
                    }
                }
                if (count == 1) {
                    val r = target / size
                    val c = target % size
                    return SudokuHintResult(
                        target, r, c, v, SudokuHint.HIDDEN_BLOCK,
                        listOf("${b + 1}", "$v", "${r + 1}", "${c + 1}"),
                    )
                }
            }
        }

        for (i in grid.indices) {
            if (values[i] == 0) {
                val r = i / size
                val c = i % size
                val valSolution = grid[i].value
                return SudokuHintResult(i, r, c, valSolution, SudokuHint.REVEAL, listOf("${r + 1}", "${c + 1}", "$valSolution"))
            }
        }
        return null
    }

    private fun analyzeCell(
        grid: List<SudokuCell>,
        values: IntArray,
        candidates: Array<Set<Int>>,
        idx: Int,
        variant: SudokuVariant,
    ): SudokuHintResult? {
        val size = variant.size
        val r = idx / size
        val c = idx % size
        if (candidates[idx].size == 1) {
            val v = candidates[idx].first()
            return SudokuHintResult(idx, r, c, v, SudokuHint.NAKED_SINGLE, listOf("${r + 1}", "${c + 1}", "$v", "$size"))
        }
        for (v in candidates[idx]) {
            val rowCount = (0 until size).count { colIdx ->
                val p = r * size + colIdx
                values[p] == 0 && v in candidates[p]
            }
            if (rowCount == 1) {
                return SudokuHintResult(idx, r, c, v, SudokuHint.HIDDEN_ROW, listOf("${r + 1}", "$v", "${c + 1}"))
            }
        }
        for (v in candidates[idx]) {
            val colCount = (0 until size).count { rowIdx ->
                val p = rowIdx * size + c
                values[p] == 0 && v in candidates[p]
            }
            if (colCount == 1) {
                return SudokuHintResult(idx, r, c, v, SudokuHint.HIDDEN_COL, listOf("${c + 1}", "$v", "${r + 1}"))
            }
        }
        val boxRow = r / variant.boxRows
        val boxCol = c / variant.boxCols
        val boxNum = boxRow * variant.boxesPerRow + boxCol
        val startRow = boxRow * variant.boxRows
        val startCol = boxCol * variant.boxCols
        for (v in candidates[idx]) {
            var boxCount = 0
            for (rr in startRow until startRow + variant.boxRows) {
                for (cc in startCol until startCol + variant.boxCols) {
                    val p = rr * size + cc
                    if (values[p] == 0 && v in candidates[p]) boxCount++
                }
            }
            if (boxCount == 1) {
                return SudokuHintResult(idx, r, c, v, SudokuHint.HIDDEN_BLOCK, listOf("${boxNum + 1}", "$v", "${r + 1}", "${c + 1}"))
            }
        }
        return null
    }

    private fun selectMrvCell(board: IntArray, variant: SudokuVariant): Pair<Int, IntArray>? {
        var bestIdx = -1
        var bestCandidates: IntArray? = null
        val size = variant.size
        for (i in board.indices) {
            if (board[i] != 0) continue
            val buf = IntArray(size)
            var count = 0
            for (v in 1..size) {
                if (isValid(board, v, i, variant)) {
                    buf[count++] = v
                }
            }
            if (count == 0) return i to IntArray(0)
            if (bestCandidates == null || count < bestCandidates.size) {
                bestIdx = i
                bestCandidates = buf.copyOf(count)
                if (count == 1) break
            }
        }
        return if (bestIdx == -1 || bestCandidates == null) null else bestIdx to bestCandidates
    }

    private fun solveMrv(board: IntArray, variant: SudokuVariant): Boolean {
        val next = selectMrvCell(board, variant) ?: return true
        val (idx, cands) = next
        if (cands.isEmpty()) return false
        for (v in cands) {
            board[idx] = v
            if (solveMrv(board, variant)) return true
            board[idx] = 0
        }
        return false
    }

    private fun countMrv(board: IntArray, variant: SudokuVariant, currentCount: Int, limit: Int): Int {
        val next = selectMrvCell(board, variant) ?: return currentCount + 1
        val (idx, cands) = next
        if (cands.isEmpty()) return currentCount
        var count = currentCount
        for (v in cands) {
            board[idx] = v
            count = countMrv(board, variant, count, limit)
            board[idx] = 0
            if (count >= limit) break
        }
        return count
    }
}
