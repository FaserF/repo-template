// SPDX-License-Identifier: MIT
package de.faserf.nexscore.sudoku

import org.json.JSONArray
import org.json.JSONObject
import kotlin.random.Random

/** Match rules for multiplayer Sudoku sessions. */
enum class SudokuMultiplayerMode {
    COOP,
    COMPETITIVE,
}

/** Accuracy/speed profiles for AI Sudoku opponents or co-op partners. */
enum class SudokuBotDifficulty(val accuracyPercent: Int, val pointsMultiplier: Double) {
    EASY(accuracyPercent = 65, pointsMultiplier = 0.8),
    MEDIUM(accuracyPercent = 85, pointsMultiplier = 1.0),
    HARD(accuracyPercent = 100, pointsMultiplier = 1.25),
}

/** Player slot metadata and live multiplayer counters. */
data class SudokuPlayerSlot(
    val playerId: String,
    val displayName: String,
    val colorHex: String,
    val isBot: Boolean = false,
    val score: Int = 0,
    val mistakes: Int = 0,
    val cellsFilled: Int = 0,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("playerId", playerId)
        put("displayName", displayName)
        put("colorHex", colorHex)
        put("isBot", isBot)
        put("score", score)
        put("mistakes", mistakes)
        put("cellsFilled", cellsFilled)
    }

    companion object {
        fun fromJson(obj: JSONObject): SudokuPlayerSlot = SudokuPlayerSlot(
            playerId = obj.getString("playerId"),
            displayName = obj.getString("displayName"),
            colorHex = obj.getString("colorHex"),
            isBot = obj.optBoolean("isBot", false),
            score = obj.optInt("score", 0),
            mistakes = obj.optInt("mistakes", 0),
            cellsFilled = obj.optInt("cellsFilled", 0),
        )
    }
}

/** Attribution for a player-filled Sudoku cell. */
data class SudokuCellAttribution(
    val filledByPlayerId: String,
    val filledByColor: String,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("filledByPlayerId", filledByPlayerId)
        put("filledByColor", filledByColor)
    }

    companion object {
        fun fromJson(obj: JSONObject): SudokuCellAttribution = SudokuCellAttribution(
            filledByPlayerId = obj.getString("filledByPlayerId"),
            filledByColor = obj.getString("filledByColor"),
        )
    }
}

/** Immutable snapshot of a Co-op or Competitive multiplayer Sudoku match. */
data class SudokuMultiplayerState(
    val board: SudokuBoardState,
    val mode: SudokuMultiplayerMode = SudokuMultiplayerMode.COOP,
    val players: List<SudokuPlayerSlot>,
    val attributions: Map<Int, SudokuCellAttribution> = emptyMap(),
    val isVsBots: Boolean = false,
    val botDifficulty: SudokuBotDifficulty = SudokuBotDifficulty.MEDIUM,
    val activePlayerId: String? = null,
    val isFinished: Boolean = false,
    val winnerPlayerIds: List<String> = emptyList(),
) {
    private fun cellIndex(row: Int, col: Int): Int = row * board.variant.size + col

    fun attributionAt(row: Int, col: Int): SudokuCellAttribution? =
        attributions[cellIndex(row, col)]

    fun filledByPlayerId(row: Int, col: Int): String? =
        attributionAt(row, col)?.filledByPlayerId

    fun filledByColor(row: Int, col: Int): String? =
        attributionAt(row, col)?.filledByColor

    fun toJson(): JSONObject = JSONObject().apply {
        put("board", board.toJson())
        put("mode", mode.name)
        put("players", JSONArray().apply { players.forEach { put(it.toJson()) } })
        put("attributions", JSONObject().apply {
            attributions.forEach { (idx, attr) -> put(idx.toString(), attr.toJson()) }
        })
        put("isVsBots", isVsBots)
        put("botDifficulty", botDifficulty.name)
        if (activePlayerId != null) put("activePlayerId", activePlayerId)
        put("isFinished", isFinished)
        put("winnerPlayerIds", JSONArray(winnerPlayerIds))
    }

    companion object {
        fun fromJson(obj: JSONObject): SudokuMultiplayerState {
            val playersArr = obj.getJSONArray("players")
            val players = List(playersArr.length()) { SudokuPlayerSlot.fromJson(playersArr.getJSONObject(it)) }
            val attrObj = obj.optJSONObject("attributions") ?: JSONObject()
            val attributions = buildMap {
                val keys = attrObj.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    put(key.toInt(), SudokuCellAttribution.fromJson(attrObj.getJSONObject(key)))
                }
            }
            val winnersArr = obj.optJSONArray("winnerPlayerIds") ?: JSONArray()
            val winners = List(winnersArr.length()) { winnersArr.getString(it) }
            return SudokuMultiplayerState(
                board = SudokuBoardState.fromJson(obj.getJSONObject("board")),
                mode = SudokuMultiplayerMode.valueOf(obj.optString("mode", SudokuMultiplayerMode.COOP.name)),
                players = players,
                attributions = attributions,
                isVsBots = obj.optBoolean("isVsBots", false),
                botDifficulty = SudokuBotDifficulty.valueOf(
                    obj.optString("botDifficulty", SudokuBotDifficulty.MEDIUM.name),
                ),
                activePlayerId = if (obj.has("activePlayerId")) obj.getString("activePlayerId") else null,
                isFinished = obj.optBoolean("isFinished", false),
                winnerPlayerIds = winners,
            )
        }
    }
}

/**
 * Pure JVM engine for Co-op and Competitive multiplayer Sudoku with per-cell
 * player attribution and configurable AI bot stepper.
 */
class SudokuMultiplayerEngine(
    private val random: Random = Random.Default,
) {
    fun createGame(
        variant: SudokuVariant = SudokuVariant.STANDARD_9X9,
        difficulty: SudokuDifficulty = SudokuDifficulty.MEDIUM,
        seed: String,
        players: List<SudokuPlayerSlot>,
        mode: SudokuMultiplayerMode = SudokuMultiplayerMode.COOP,
        isVsBots: Boolean = players.any { it.isBot },
        botDifficulty: SudokuBotDifficulty = SudokuBotDifficulty.MEDIUM,
    ): SudokuMultiplayerState {
        require(players.isNotEmpty()) { "Multiplayer Sudoku requires at least one player." }
        val board = SudokuGeneratorAndCampaign.generateBoard(variant, difficulty, seed)
        return SudokuMultiplayerState(
            board = board,
            mode = mode,
            players = players,
            isVsBots = isVsBots,
            botDifficulty = botDifficulty,
            activePlayerId = players.first().playerId,
        )
    }

    /** Apply a player's placement, updating attribution, score, mistakes, and completion. */
    fun placeMove(
        state: SudokuMultiplayerState,
        playerId: String,
        row: Int,
        col: Int,
        value: Int,
    ): SudokuMultiplayerState {
        if (state.isFinished) return state
        val size = state.board.variant.size
        require(row in 0 until size && col in 0 until size) { "Coordinates out of bounds: ($row,$col)" }
        require(value in 1..size) { "Value out of range: $value" }

        val slot = state.players.firstOrNull { it.playerId == playerId }
            ?: throw IllegalArgumentException("Unknown playerId: $playerId")
        val idx = row * size + col
        val cell = state.board.grid[idx]
        if (cell.isOriginal || (cell.currentValue == cell.value && cell.value != 0)) {
            return state
        }

        val isCorrect = value == cell.value
        val updatedCell = cell.copy(
            currentValue = value,
            isError = !isCorrect,
            notes = emptySet(),
        )
        val newGrid = state.board.grid.toMutableList().apply { set(idx, updatedCell) }
        val totalMistakes = state.board.mistakes + if (isCorrect) 0 else 1
        val solved = newGrid.all { it.currentValue == it.value && !it.isError }

        val newAttributions = if (isCorrect) {
            state.attributions + (idx to SudokuCellAttribution(slot.playerId, slot.colorHex))
        } else {
            state.attributions - idx
        }

        val newPlayers = state.players.map { p ->
            if (p.playerId != playerId) {
                p
            } else if (isCorrect) {
                val basePoints = if (state.mode == SudokuMultiplayerMode.COMPETITIVE) 100 else 50
                p.copy(score = p.score + basePoints, cellsFilled = p.cellsFilled + 1)
            } else {
                val penalty = if (state.mode == SudokuMultiplayerMode.COMPETITIVE) 25 else 0
                p.copy(score = maxOf(0, p.score - penalty), mistakes = p.mistakes + 1)
            }
        }

        val winners = when {
            !solved -> emptyList()
            state.mode == SudokuMultiplayerMode.COOP -> newPlayers.map { it.playerId }
            else -> {
                val topScore = newPlayers.maxOf { it.score }
                newPlayers.filter { it.score == topScore }.map { it.playerId }
            }
        }

        val nextIdx = (state.players.indexOfFirst { it.playerId == playerId } + 1) % newPlayers.size
        return state.copy(
            board = state.board.copy(
                grid = newGrid,
                mistakes = totalMistakes,
                isFinished = solved,
            ),
            players = newPlayers,
            attributions = newAttributions,
            activePlayerId = if (solved) null else newPlayers[nextIdx].playerId,
            isFinished = solved,
            winnerPlayerIds = winners,
        )
    }

    /** Compute and execute a single move for [botPlayerId] according to [SudokuMultiplayerState.botDifficulty]. */
    fun stepBotMove(
        state: SudokuMultiplayerState,
        botPlayerId: String,
    ): SudokuMultiplayerState {
        if (state.isFinished) return state
        val bot = state.players.firstOrNull { it.playerId == botPlayerId && it.isBot }
            ?: return state
        val openIndices = state.board.grid.indices.filter {
            val c = state.board.grid[it]
            !c.isOriginal && c.currentValue != c.value
        }
        if (openIndices.isEmpty()) return state

        val size = state.board.variant.size
        val accurate = random.nextInt(100) < state.botDifficulty.accuracyPercent
        val hint = SudokuSolverAndAnalyzer.findHint(state.board.grid, state.board.variant)
        val targetIdx = hint?.cellIndex ?: openIndices[random.nextInt(openIndices.size)]
        val row = targetIdx / size
        val col = targetIdx % size
        val correctValue = state.board.grid[targetIdx].value

        val chosenValue = if (accurate) {
            correctValue
        } else {
            val wrongChoices = (1..size).filter { it != correctValue }
            wrongChoices[random.nextInt(wrongChoices.size)]
        }
        return placeMove(state, bot.playerId, row, col, chosenValue)
    }
}
