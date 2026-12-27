// SPDX-License-Identifier: MIT
package de.faserf.nexscore.boards

import org.json.JSONArray
import org.json.JSONObject

/** Ultimate Tic-Tac-Toe (9×9 nested 3×3 boards). Macro cells: 0=open, 1=P1, 2=P2, 3=draw. */
data class UltimateTicTacToeState(
    val cells: List<Int> = List(81) { 0 },
    val macro: List<Int> = List(9) { 0 },
    val activeSubBoard: Int? = null, // null = free choice
    val currentPlayer: Int = 1,
    val lastMove: BoardCoord? = null,
    val result: BoardResult = BoardResult.IN_PROGRESS,
) {
    fun at(r: Int, c: Int): Int = cells[r * 9 + c]
    fun subBoardOf(r: Int, c: Int): Int = (r / 3) * 3 + (c / 3)

    fun toJson(): JSONObject = JSONObject()
        .put("cells", JSONArray(cells))
        .put("macro", JSONArray(macro))
        .put("activeSubBoard", activeSubBoard ?: JSONObject.NULL)
        .put("currentPlayer", currentPlayer)
        .put("lastMove", lastMove?.let { JSONArray(listOf(it.row, it.col)) } ?: JSONObject.NULL)
        .put("result", result.wire)

    companion object {
        fun fromJson(obj: JSONObject): UltimateTicTacToeState {
            val cArr = obj.optJSONArray("cells")
            val cells = if (cArr != null && cArr.length() == 81) List(81) { cArr.optInt(it, 0) } else List(81) { 0 }
            val mArr = obj.optJSONArray("macro")
            val macro = if (mArr != null && mArr.length() == 9) List(9) { mArr.optInt(it, 0) } else List(9) { 0 }
            val active = if (!obj.has("activeSubBoard") || obj.isNull("activeSubBoard")) null else obj.optInt("activeSubBoard")
            val lm = obj.optJSONArray("lastMove")?.let { BoardCoord(it.optInt(0), it.optInt(1)) }
            val resWire = obj.optString("result", "in_progress")
            return UltimateTicTacToeState(
                cells = cells, macro = macro, activeSubBoard = active,
                currentPlayer = obj.optInt("currentPlayer", 1), lastMove = lm,
                result = BoardResult.entries.firstOrNull { it.wire == resWire } ?: BoardResult.IN_PROGRESS,
            )
        }
    }
}

/** Pure-JVM Ultimate Tic-Tac-Toe engine with sub-board routing, locking & tactical AI. */
class UltimateTicTacToeEngine(initial: UltimateTicTacToeState = UltimateTicTacToeState()) {
    var state: UltimateTicTacToeState = initial
        private set
    private val undoStack = ArrayDeque<UltimateTicTacToeState>()
    private val redoStack = ArrayDeque<UltimateTicTacToeState>()
    private val lines = arrayOf(
        intArrayOf(0, 1, 2), intArrayOf(3, 4, 5), intArrayOf(6, 7, 8),
        intArrayOf(0, 3, 6), intArrayOf(1, 4, 7), intArrayOf(2, 5, 8),
        intArrayOf(0, 4, 8), intArrayOf(2, 4, 6),
    )

    fun reset() { undoStack.clear(); redoStack.clear(); state = UltimateTicTacToeState() }
    fun restore(snapshot: UltimateTicTacToeState) { undoStack.clear(); redoStack.clear(); state = snapshot }

    fun legalMoves(s: UltimateTicTacToeState = state): List<BoardCoord> {
        if (s.result != BoardResult.IN_PROGRESS) return emptyList()
        return (0 until 81).map { BoardCoord(it / 9, it % 9) }.filter { coord ->
            val sb = s.subBoardOf(coord.row, coord.col)
            s.at(coord.row, coord.col) == 0 && s.macro[sb] == 0 &&
                (s.activeSubBoard == null || s.activeSubBoard == sb)
        }
    }

    fun place(row: Int, col: Int): Boolean {
        val legal = legalMoves()
        if (BoardCoord(row, col) !in legal) return false
        val nextCells = state.cells.toMutableList()
        val p = state.currentPlayer
        nextCells[row * 9 + col] = p
        val sb = state.subBoardOf(row, col)
        val nextMacro = state.macro.toMutableList()
        val subCells = List(9) { i -> nextCells[((sb / 3) * 3 + i / 3) * 9 + ((sb % 3) * 3 + i % 3)] }
        nextMacro[sb] = evaluateThreeByThree(subCells)
        val macroEval = evaluateThreeByThree(nextMacro)
        val res = when (macroEval) {
            1 -> BoardResult.P1_WIN
            2 -> BoardResult.P2_WIN
            3 -> BoardResult.DRAW
            else -> BoardResult.IN_PROGRESS
        }
        val targetSb = (row % 3) * 3 + (col % 3)
        val nextActive = if (res != BoardResult.IN_PROGRESS || nextMacro[targetSb] != 0) null else targetSb
        undoStack.addLast(state); redoStack.clear()
        state = UltimateTicTacToeState(nextCells, nextMacro, nextActive, if (res == BoardResult.IN_PROGRESS) 3 - p else p, BoardCoord(row, col), res)
        return true
    }

    fun undo(): Boolean {
        if (undoStack.isEmpty()) return false
        redoStack.addLast(state); state = undoStack.removeLast(); return true
    }

    fun redo(): Boolean {
        if (redoStack.isEmpty()) return false
        undoStack.addLast(state); state = redoStack.removeLast(); return true
    }

    fun chooseBotMove(difficulty: BoardDifficulty = BoardDifficulty.MEDIUM): BoardCoord? {
        val moves = legalMoves()
        if (moves.isEmpty()) return null
        if (difficulty == BoardDifficulty.EASY) return moves.random()
        val p = state.currentPlayer
        return moves.maxByOrNull { mv ->
            var score = if ((mv.row % 3 == 1 && mv.col % 3 == 1)) 5 else 0
            val sb = state.subBoardOf(mv.row, mv.col)
            val subCells = MutableList(9) { i -> state.cells[((sb / 3) * 3 + i / 3) * 9 + ((sb % 3) * 3 + i % 3)] }
            val localIdx = (mv.row % 3) * 3 + (mv.col % 3)
            subCells[localIdx] = p
            if (evaluateThreeByThree(subCells) == p) score += 50
            val targetSb = localIdx
            if (difficulty == BoardDifficulty.HARD && state.macro[targetSb] != 0) score -= 12
            score
        }
    }

    private fun evaluateThreeByThree(grid: List<Int>): Int {
        for (ln in lines) {
            val a = grid[ln[0]]
            if (a in 1..2 && a == grid[ln[1]] && a == grid[ln[2]]) return a
        }
        return if (grid.none { it == 0 }) 3 else 0
    }
}
