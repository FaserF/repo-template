// SPDX-License-Identifier: MIT
package de.faserf.nexscore.boards

import org.json.JSONArray
import org.json.JSONObject

data class ConnectFourState(
    val rows: Int = 6,
    val cols: Int = 7,
    val cells: List<Int> = List(42) { 0 }, // 0=empty, 1=P1, 2=P2
    val currentPlayer: Int = 1,
    val result: BoardResult = BoardResult.IN_PROGRESS,
    val winningLine: List<BoardCoord> = emptyList(),
    val lastMove: BoardCoord? = null,
    val moveCount: Int = 0,
) {
    fun at(r: Int, c: Int): Int = cells[r * cols + c]
    fun legalColumns(): List<Int> =
        if (result != BoardResult.IN_PROGRESS) emptyList()
        else (0 until cols).filter { cells[it] == 0 }

    fun toJson(): JSONObject = JSONObject()
        .put("rows", rows).put("cols", cols)
        .put("cells", JSONArray(cells))
        .put("currentPlayer", currentPlayer)
        .put("result", result.wire)
        .put("winningLine", JSONArray(winningLine.map { JSONArray(listOf(it.row, it.col)) }))
        .put("lastMove", lastMove?.let { JSONArray(listOf(it.row, it.col)) } ?: JSONObject.NULL)
        .put("moveCount", moveCount)

    companion object {
        fun fromJson(obj: JSONObject): ConnectFourState {
            val rows = obj.optInt("rows", 6)
            val cols = obj.optInt("cols", 7)
            val arr = obj.optJSONArray("cells")
            val cells = if (arr != null && arr.length() == rows * cols) {
                List(arr.length()) { arr.optInt(it, 0) }
            } else List(rows * cols) { 0 }
            val wl = obj.optJSONArray("winningLine")
            val line = if (wl != null) (0 until wl.length()).mapNotNull { i ->
                wl.optJSONArray(i)?.let { BoardCoord(it.optInt(0), it.optInt(1)) }
            } else emptyList()
            val lm = obj.optJSONArray("lastMove")?.let { BoardCoord(it.optInt(0), it.optInt(1)) }
            val resWire = obj.optString("result", "in_progress")
            return ConnectFourState(
                rows = rows, cols = cols, cells = cells,
                currentPlayer = obj.optInt("currentPlayer", 1),
                result = BoardResult.entries.firstOrNull { it.wire == resWire } ?: BoardResult.IN_PROGRESS,
                winningLine = line, lastMove = lm, moveCount = obj.optInt("moveCount", 0),
            )
        }
    }
}

/** Pure-JVM Connect 4 engine with winning-line coords, Undo/Redo, and alpha-beta AI. */
class ConnectFourEngine(initial: ConnectFourState = ConnectFourState()) {
    var state: ConnectFourState = initial
        private set
    private val undoStack = ArrayDeque<ConnectFourState>()
    private val redoStack = ArrayDeque<ConnectFourState>()

    fun reset() {
        undoStack.clear(); redoStack.clear(); state = ConnectFourState()
    }

    fun restore(snapshot: ConnectFourState) {
        undoStack.clear(); redoStack.clear(); state = snapshot
    }

    fun drop(col: Int): Boolean {
        if (state.result != BoardResult.IN_PROGRESS || col !in 0 until state.cols) return false
        val next = applyDrop(state, col) ?: return false
        undoStack.addLast(state); redoStack.clear(); state = next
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

    fun chooseBotColumn(difficulty: BoardDifficulty = BoardDifficulty.MEDIUM): Int {
        val legal = state.legalColumns()
        if (legal.isEmpty()) return -1
        if (difficulty == BoardDifficulty.EASY) {
            return legal.firstOrNull { applyDrop(state, it)?.result != BoardResult.IN_PROGRESS }
                ?: legal.random()
        }
        val depth = if (difficulty == BoardDifficulty.HARD) 4 else 2
        val player = state.currentPlayer
        var bestCol = legal.first()
        var bestScore = Int.MIN_VALUE
        for (col in legal.sortedBy { kotlin.math.abs(it - state.cols / 2) }) {
            val child = applyDrop(state, col) ?: continue
            val sc = -negamax(child, depth - 1, Int.MIN_VALUE / 2, Int.MAX_VALUE / 2, 3 - player)
            if (sc > bestScore) { bestScore = sc; bestCol = col }
        }
        return bestCol
    }

    private fun negamax(s: ConnectFourState, depth: Int, alphaIn: Int, beta: Int, player: Int): Int {
        when (s.result) {
            BoardResult.P1_WIN -> return if (player == 1) 100_000 + depth else -100_000 - depth
            BoardResult.P2_WIN -> return if (player == 2) 100_000 + depth else -100_000 - depth
            BoardResult.DRAW -> return 0
            BoardResult.IN_PROGRESS -> if (depth == 0) return heuristic(s, player)
        }
        var alpha = alphaIn
        var best = Int.MIN_VALUE / 2
        for (col in s.legalColumns().sortedBy { kotlin.math.abs(it - s.cols / 2) }) {
            val child = applyDrop(s, col) ?: continue
            val score = -negamax(child, depth - 1, -beta, -alpha, 3 - player)
            if (score > best) best = score
            if (score > alpha) alpha = score
            if (alpha >= beta) break
        }
        return best
    }

    private fun heuristic(s: ConnectFourState, player: Int): Int {
        var score = 0
        val center = s.cols / 2
        for (r in 0 until s.rows) {
            val v = s.at(r, center)
            if (v == player) score += 3 else if (v != 0) score -= 3
        }
        val dirs = arrayOf(0 to 1, 1 to 0, 1 to 1, 1 to -1)
        for (r in 0 until s.rows) {
            for (c in 0 until s.cols) {
                for ((dr, dc) in dirs) {
                    val endR = r + 3 * dr; val endC = c + 3 * dc
                    if (endR !in 0 until s.rows || endC !in 0 until s.cols) continue
                    var mine = 0; var opp = 0
                    for (k in 0..3) {
                        val v = s.at(r + k * dr, c + k * dc)
                        if (v == player) mine++ else if (v != 0) opp++
                    }
                    if (mine > 0 && opp == 0) score += when (mine) { 3 -> 12; 2 -> 4; else -> 1 }
                    else if (opp > 0 && mine == 0) score -= when (opp) { 3 -> 14; 2 -> 4; else -> 1 }
                }
            }
        }
        return score
    }

    private fun applyDrop(s: ConnectFourState, col: Int): ConnectFourState? {
        val row = (s.rows - 1 downTo 0).firstOrNull { s.at(it, col) == 0 } ?: return null
        val next = s.cells.toMutableList()
        val p = s.currentPlayer
        next[row * s.cols + col] = p
        val winLine = findWinLine(next, s.rows, s.cols, row, col, p)
        val moves = s.moveCount + 1
        val result = when {
            winLine.isNotEmpty() -> if (p == 1) BoardResult.P1_WIN else BoardResult.P2_WIN
            moves >= s.rows * s.cols -> BoardResult.DRAW
            else -> BoardResult.IN_PROGRESS
        }
        return ConnectFourState(
            rows = s.rows, cols = s.cols, cells = next,
            currentPlayer = if (result == BoardResult.IN_PROGRESS) 3 - p else p,
            result = result, winningLine = winLine, lastMove = BoardCoord(row, col), moveCount = moves,
        )
    }

    private fun findWinLine(cells: List<Int>, rows: Int, cols: Int, row: Int, col: Int, p: Int): List<BoardCoord> {
        val dirs = arrayOf(0 to 1, 1 to 0, 1 to 1, 1 to -1)
        for ((dr, dc) in dirs) {
            val line = mutableListOf(BoardCoord(row, col))
            for (step in 1..3) {
                val nr = row + dr * step; val nc = col + dc * step
                if (nr in 0 until rows && nc in 0 until cols && cells[nr * cols + nc] == p) line.add(BoardCoord(nr, nc)) else break
            }
            for (step in 1..3) {
                val nr = row - dr * step; val nc = col - dc * step
                if (nr in 0 until rows && nc in 0 until cols && cells[nr * cols + nc] == p) line.add(BoardCoord(nr, nc)) else break
            }
            if (line.size >= 4) return line
        }
        return emptyList()
    }
}
