// SPDX-License-Identifier: MIT
package de.faserf.nexscore.boards

import org.json.JSONArray
import org.json.JSONObject

data class CheckersMove(
    val from: BoardCoord,
    val to: BoardCoord,
    val captured: BoardCoord? = null,
)

/** 8×8 Dame/Checkers state. Cells: 0=empty, 1=P1 man, 2=P2 man, 3=P1 king, 4=P2 king. */
data class CheckersState(
    val cells: List<Int> = initialCells(),
    val currentPlayer: Int = 1,
    val forcedChainFrom: BoardCoord? = null,
    val result: BoardResult = BoardResult.IN_PROGRESS,
    val lastMove: CheckersMove? = null,
    val moveCount: Int = 0,
) {
    fun at(r: Int, c: Int): Int = cells[r * 8 + c]
    fun ownerOf(piece: Int): Int = when (piece) { 1, 3 -> 1; 2, 4 -> 2; else -> 0 }
    fun isKing(piece: Int): Boolean = piece == 3 || piece == 4

    fun toJson(): JSONObject = JSONObject()
        .put("cells", JSONArray(cells))
        .put("currentPlayer", currentPlayer)
        .put("forcedChainFrom", forcedChainFrom?.let { JSONArray(listOf(it.row, it.col)) } ?: JSONObject.NULL)
        .put("result", result.wire)
        .put("moveCount", moveCount)

    companion object {
        fun initialCells(): List<Int> = MutableList(64) { idx ->
            val r = idx / 8; val c = idx % 8
            if ((r + c) % 2 == 1) when { r < 3 -> 2; r > 4 -> 1; else -> 0 } else 0
        }

        fun fromJson(obj: JSONObject): CheckersState {
            val arr = obj.optJSONArray("cells")
            val cells = if (arr != null && arr.length() == 64) List(64) { arr.optInt(it, 0) } else initialCells()
            val chain = obj.optJSONArray("forcedChainFrom")?.let { BoardCoord(it.optInt(0), it.optInt(1)) }
            val resWire = obj.optString("result", "in_progress")
            return CheckersState(
                cells = cells,
                currentPlayer = obj.optInt("currentPlayer", 1),
                forcedChainFrom = chain,
                result = BoardResult.entries.firstOrNull { it.wire == resWire } ?: BoardResult.IN_PROGRESS,
                moveCount = obj.optInt("moveCount", 0),
            )
        }
    }
}

/** Pure-JVM Checkers (Dame) engine with mandatory captures, multi-jump chains, kings & AI. */
class CheckersEngine(initial: CheckersState = CheckersState()) {
    var state: CheckersState = initial
        private set
    private val undoStack = ArrayDeque<CheckersState>()
    private val redoStack = ArrayDeque<CheckersState>()

    fun reset() { undoStack.clear(); redoStack.clear(); state = CheckersState() }
    fun restore(snapshot: CheckersState) { undoStack.clear(); redoStack.clear(); state = snapshot }

    fun legalMoves(s: CheckersState = state): List<CheckersMove> {
        if (s.result != BoardResult.IN_PROGRESS) return emptyList()
        val p = s.currentPlayer
        val captures = mutableListOf<CheckersMove>()
        val regulars = mutableListOf<CheckersMove>()
        val origins = if (s.forcedChainFrom != null) listOf(s.forcedChainFrom) else {
            (0 until 64).map { BoardCoord(it / 8, it % 8) }.filter { s.ownerOf(s.at(it.row, it.col)) == p }
        }
        for (from in origins) {
            val piece = s.at(from.row, from.col)
            val dirs = if (s.isKing(piece)) listOf(-1, 1) else if (p == 1) listOf(-1) else listOf(1)
            for (dr in dirs) {
                for (dc in listOf(-1, 1)) {
                    val nr = from.row + dr; val nc = from.col + dc
                    if (nr !in 0..7 || nc !in 0..7) continue
                    val target = s.at(nr, nc)
                    if (target == 0 && s.forcedChainFrom == null) {
                        regulars.add(CheckersMove(from, BoardCoord(nr, nc)))
                    } else if (s.ownerOf(target) == 3 - p) {
                        val jr = nr + dr; val jc = nc + dc
                        if (jr in 0..7 && jc in 0..7 && s.at(jr, jc) == 0) {
                            captures.add(CheckersMove(from, BoardCoord(jr, jc), BoardCoord(nr, nc)))
                        }
                    }
                }
            }
        }
        return if (captures.isNotEmpty()) captures else regulars
    }

    fun move(from: BoardCoord, to: BoardCoord): Boolean {
        val chosen = legalMoves().firstOrNull { it.from == from && it.to == to } ?: return false
        val next = applyMove(state, chosen)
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

    fun chooseBotMove(difficulty: BoardDifficulty = BoardDifficulty.MEDIUM): CheckersMove? {
        val moves = legalMoves()
        if (moves.isEmpty()) return null
        if (difficulty == BoardDifficulty.EASY) return moves.random()
        val p = state.currentPlayer
        return moves.maxByOrNull { mv ->
            val child = applyMove(state, mv)
            scoreState(child, p) + if (difficulty == BoardDifficulty.HARD && mv.captured != null) 8 else 0
        }
    }

    private fun scoreState(s: CheckersState, player: Int): Int {
        var score = 0
        for (i in 0 until 64) {
            val v = s.cells[i]
            val r = i / 8
            when (v) {
                1 -> score += if (player == 1) 10 + (7 - r) else -(10 + (7 - r))
                2 -> score += if (player == 2) 10 + r else -(10 + r)
                3 -> score += if (player == 1) 24 else -24
                4 -> score += if (player == 2) 24 else -24
            }
        }
        return score
    }

    private fun applyMove(s: CheckersState, mv: CheckersMove): CheckersState {
        val next = s.cells.toMutableList()
        var piece = next[mv.from.row * 8 + mv.from.col]
        next[mv.from.row * 8 + mv.from.col] = 0
        mv.captured?.let { next[it.row * 8 + it.col] = 0 }
        val promoted = (piece == 1 && mv.to.row == 0) || (piece == 2 && mv.to.row == 7)
        if (promoted) piece = if (piece == 1) 3 else 4
        next[mv.to.row * 8 + mv.to.col] = piece

        val canChain = mv.captured != null && !promoted && legalMoves(
            s.copy(cells = next, forcedChainFrom = mv.to),
        ).any { it.captured != null }
        val nextPlayer = if (canChain) s.currentPlayer else 3 - s.currentPlayer
        val nextChain = if (canChain) mv.to else null
        val candidate = CheckersState(next, nextPlayer, nextChain, BoardResult.IN_PROGRESS, mv, s.moveCount + 1)
        val hasNextMove = legalMoves(candidate).isNotEmpty()
        val p1Count = next.count { it == 1 || it == 3 }
        val p2Count = next.count { it == 2 || it == 4 }
        val result = when {
            p2Count == 0 || (nextPlayer == 2 && !hasNextMove) -> BoardResult.P1_WIN
            p1Count == 0 || (nextPlayer == 1 && !hasNextMove) -> BoardResult.P2_WIN
            candidate.moveCount >= 180 -> BoardResult.DRAW
            else -> BoardResult.IN_PROGRESS
        }
        return candidate.copy(result = result)
    }
}
