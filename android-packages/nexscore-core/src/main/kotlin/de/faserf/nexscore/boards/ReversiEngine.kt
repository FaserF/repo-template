// SPDX-License-Identifier: MIT
package de.faserf.nexscore.boards

import org.json.JSONArray
import org.json.JSONObject

data class ReversiState(
    val cells: List<Int> = initialCells(),
    val currentPlayer: Int = 1,
    val lastFlipped: List<BoardCoord> = emptyList(),
    val lastMove: BoardCoord? = null,
    val result: BoardResult = BoardResult.IN_PROGRESS,
    val passedLastTurn: Boolean = false,
) {
    fun at(r: Int, c: Int): Int = cells[r * 8 + c]
    val p1Score: Int get() = cells.count { it == 1 }
    val p2Score: Int get() = cells.count { it == 2 }

    fun toJson(): JSONObject = JSONObject()
        .put("cells", JSONArray(cells))
        .put("currentPlayer", currentPlayer)
        .put("lastFlipped", JSONArray(lastFlipped.map { JSONArray(listOf(it.row, it.col)) }))
        .put("lastMove", lastMove?.let { JSONArray(listOf(it.row, it.col)) } ?: JSONObject.NULL)
        .put("result", result.wire)
        .put("passedLastTurn", passedLastTurn)

    companion object {
        fun initialCells(): List<Int> = MutableList(64) { 0 }.apply {
            this[3 * 8 + 3] = 2; this[3 * 8 + 4] = 1
            this[4 * 8 + 3] = 1; this[4 * 8 + 4] = 2
        }

        fun fromJson(obj: JSONObject): ReversiState {
            val arr = obj.optJSONArray("cells")
            val cells = if (arr != null && arr.length() == 64) List(64) { arr.optInt(it, 0) } else initialCells()
            val lf = obj.optJSONArray("lastFlipped")?.let { a ->
                (0 until a.length()).mapNotNull { i -> a.optJSONArray(i)?.let { BoardCoord(it.optInt(0), it.optInt(1)) } }
            } ?: emptyList()
            val lm = obj.optJSONArray("lastMove")?.let { BoardCoord(it.optInt(0), it.optInt(1)) }
            val resWire = obj.optString("result", "in_progress")
            return ReversiState(
                cells = cells,
                currentPlayer = obj.optInt("currentPlayer", 1),
                lastFlipped = lf,
                lastMove = lm,
                result = BoardResult.entries.firstOrNull { it.wire == resWire } ?: BoardResult.IN_PROGRESS,
                passedLastTurn = obj.optBoolean("passedLastTurn", false),
            )
        }
    }
}

/** Pure-JVM Reversi (Othello) engine with outflank flips, auto-pass & corner/mobility AI. */
class ReversiEngine(initial: ReversiState = ReversiState()) {
    var state: ReversiState = initial
        private set
    private val undoStack = ArrayDeque<ReversiState>()
    private val redoStack = ArrayDeque<ReversiState>()

    private val dirs = listOf(-1 to -1, -1 to 0, -1 to 1, 0 to -1, 0 to 1, 1 to -1, 1 to 0, 1 to 1)
    private val weights = intArrayOf(
        100, -20, 10, 5, 5, 10, -20, 100,
        -20, -50, -2, -2, -2, -2, -50, -20,
        10, -2, 1, 1, 1, 1, -2, 10,
        5, -2, 1, 0, 0, 1, -2, 5,
        5, -2, 1, 0, 0, 1, -2, 5,
        10, -2, 1, 1, 1, 1, -2, 10,
        -20, -50, -2, -2, -2, -2, -50, -20,
        100, -20, 10, 5, 5, 10, -20, 100,
    )

    fun reset() { undoStack.clear(); redoStack.clear(); state = ReversiState() }
    fun restore(snapshot: ReversiState) { undoStack.clear(); redoStack.clear(); state = snapshot }

    fun flipsFor(s: ReversiState, row: Int, col: Int, player: Int): List<BoardCoord> {
        if (row !in 0..7 || col !in 0..7 || s.at(row, col) != 0) return emptyList()
        val opp = 3 - player
        val out = mutableListOf<BoardCoord>()
        for ((dr, dc) in dirs) {
            val ray = mutableListOf<BoardCoord>()
            var r = row + dr; var c = col + dc
            while (r in 0..7 && c in 0..7 && s.at(r, c) == opp) {
                ray.add(BoardCoord(r, c)); r += dr; c += dc
            }
            if (ray.isNotEmpty() && r in 0..7 && c in 0..7 && s.at(r, c) == player) out.addAll(ray)
        }
        return out
    }

    fun legalMoves(s: ReversiState = state, player: Int = s.currentPlayer): List<BoardCoord> =
        if (s.result != BoardResult.IN_PROGRESS) emptyList()
        else (0 until 64).map { BoardCoord(it / 8, it % 8) }.filter { flipsFor(s, it.row, it.col, player).isNotEmpty() }

    fun place(row: Int, col: Int): Boolean {
        if (state.result != BoardResult.IN_PROGRESS) return false
        val flips = flipsFor(state, row, col, state.currentPlayer)
        if (flips.isEmpty()) return false
        val next = state.cells.toMutableList()
        next[row * 8 + col] = state.currentPlayer
        flips.forEach { next[it.row * 8 + it.col] = state.currentPlayer }
        val opp = 3 - state.currentPlayer
        val after = ReversiState(next, opp, flips, BoardCoord(row, col), BoardResult.IN_PROGRESS, false)
        val oppMoves = legalMoves(after, opp)
        val myMoves = legalMoves(after, state.currentPlayer)
        val finalState = when {
            oppMoves.isNotEmpty() -> after
            myMoves.isNotEmpty() -> after.copy(currentPlayer = state.currentPlayer, passedLastTurn = true)
            else -> {
                val p1 = after.p1Score; val p2 = after.p2Score
                val res = when { p1 > p2 -> BoardResult.P1_WIN; p2 > p1 -> BoardResult.P2_WIN; else -> BoardResult.DRAW }
                after.copy(result = res)
            }
        }
        undoStack.addLast(state); redoStack.clear(); state = finalState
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
        return moves.maxByOrNull { mv ->
            val flips = flipsFor(state, mv.row, mv.col, state.currentPlayer).size
            val pos = weights[mv.row * 8 + mv.col]
            if (difficulty == BoardDifficulty.HARD) pos * 2 + flips else pos + flips
        }
    }
}
