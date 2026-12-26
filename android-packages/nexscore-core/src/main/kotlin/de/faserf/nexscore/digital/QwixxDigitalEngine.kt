package de.faserf.nexscore.digital

import kotlin.random.Random

/** Game phases for digital Qwixx. */
enum class QwixxPhase {
    ROLLING,
    WHITE_CHOICE,
    COLOR_CHOICE,
    OTHER_PLAYERS,
    FINISHED,
}

/** The four colored rows of Qwixx. */
enum class QwixxColor(val ascending: Boolean) {
    RED(true),
    YELLOW(true),
    GREEN(false),
    BLUE(false),
}

/** Single row state for one player. */
data class QwixxRowState(
    val color: QwixxColor,
    val crossedNumbers: List<Int> = emptyList(),
    val isLocked: Boolean = false,
) {
    val numbers: List<Int>
        get() = if (color.ascending) (2..12).toList() else (12 downTo 2).toList()

    val score: Int
        get() {
            val count = crossedNumbers.size + (if (isLocked) 1 else 0)
            return count * (count + 1) / 2
        }

    fun canCross(number: Int): Boolean {
        if (isLocked || number !in numbers || number in crossedNumbers) return false
        if (crossedNumbers.isEmpty()) return true
        val nums = numbers
        return nums.indexOf(number) > nums.indexOf(crossedNumbers.last())
    }

    /** Locking requires >= 5 crosses and the final number of the row crossed. */
    val canLock: Boolean
        get() = crossedNumbers.size >= 5 && numbers.last() in crossedNumbers
}

/** Per-player Qwixx sheet. */
data class QwixxPlayerState(
    val rows: Map<QwixxColor, QwixxRowState> = QwixxColor.entries.associateWith { QwixxRowState(it) },
    val penalties: Int = 0,
) {
    val totalScore: Int get() = rows.values.sumOf { it.score } - (penalties * 5)
}

/** Immutable snapshot of a Qwixx game. */
data class QwixxState(
    val playerOrder: List<String>,
    val playerStates: Map<String, QwixxPlayerState>,
    val currentPlayerIndex: Int = 0,
    val activePlayerId: String,
    val whiteDice: List<Int> = listOf(1, 1),
    val colorDice: Map<QwixxColor, Int> = QwixxColor.entries.associateWith { 1 },
    val globalLockedRows: Set<QwixxColor> = emptySet(),
    val activeCrossedThisTurn: Boolean = false,
    val roundNumber: Int = 1,
    val phase: QwixxPhase = QwixxPhase.ROLLING,
) {
    val whiteSum: Int get() = whiteDice[0] + whiteDice[1]

    /** Returns both valid white + color die sums for [color]. */
    fun colorSums(color: QwixxColor): List<Int> {
        val die = colorDice[color] ?: 1
        return listOf(whiteDice[0] + die, whiteDice[1] + die).distinct()
    }
}

/**
 * Digital Qwixx engine: 2 white + 4 colored dice, active & passive turns,
 * row lock at 5+ crosses ending on the last number, misthrow (-5),
 * game ends at 2 locked rows or 4 misthrows by any player.
 */
class QwixxDigitalEngine(
    private val random: Random = Random.Default,
) {
    fun initializeGame(playerIds: List<String>): QwixxState {
        require(playerIds.isNotEmpty()) { "Qwixx requires at least 1 player." }
        return QwixxState(
            playerOrder = playerIds,
            playerStates = playerIds.associateWith { QwixxPlayerState() },
            activePlayerId = playerIds.first(),
        )
    }

    fun rollDice(state: QwixxState): QwixxState {
        require(state.phase == QwixxPhase.ROLLING) { "Not in rolling phase." }
        val white = listOf(random.nextInt(1, 7), random.nextInt(1, 7))
        val colors = QwixxColor.entries.associateWith { random.nextInt(1, 7) }
        return state.copy(
            whiteDice = white,
            colorDice = colors,
            activeCrossedThisTurn = false,
            phase = QwixxPhase.WHITE_CHOICE,
        )
    }

    /** Active player crosses the white dice sum on [color] (or skips via [skipPhase]). */
    fun crossWhiteSum(state: QwixxState, playerId: String, color: QwixxColor): QwixxState {
        val updated = applyCross(state, playerId, color, state.whiteSum)
        return if (playerId == state.activePlayerId && state.phase == QwixxPhase.WHITE_CHOICE) {
            updated.copy(activeCrossedThisTurn = true, phase = QwixxPhase.COLOR_CHOICE)
        } else {
            updated
        }
    }

    /** Active player crosses a chosen white+color sum on [color]. */
    fun crossColorSum(
        state: QwixxState,
        playerId: String,
        color: QwixxColor,
        sum: Int,
    ): QwixxState {
        require(state.phase == QwixxPhase.COLOR_CHOICE) { "Not in color choice phase." }
        require(playerId == state.activePlayerId) { "Only active player can use color dice." }
        require(sum in state.colorSums(color)) { "Invalid color sum $sum for $color." }
        return applyCross(state, playerId, color, sum)
            .copy(activeCrossedThisTurn = true, phase = QwixxPhase.OTHER_PLAYERS)
    }

    private fun applyCross(
        state: QwixxState,
        playerId: String,
        color: QwixxColor,
        number: Int,
    ): QwixxState {
        require(color !in state.globalLockedRows) { "Row $color is globally locked." }
        val pState = state.playerStates[playerId]!!
        val row = pState.rows[color]!!
        require(row.canCross(number)) { "Cannot cross $number on $color for $playerId." }

        // Crossing the rightmost number requires at least 4 prior crosses in official rules.
        var newRow = row.copy(crossedNumbers = row.crossedNumbers + number)
        val lockedRows = state.globalLockedRows.toMutableSet()
        if (newRow.canLock) {
            newRow = newRow.copy(isLocked = true)
            lockedRows.add(color)
        }

        val newPlayer = pState.copy(rows = pState.rows + (color to newRow))
        return state.copy(
            playerStates = state.playerStates + (playerId to newPlayer),
            globalLockedRows = lockedRows,
        )
    }

    fun skipPhase(state: QwixxState): QwixxState = when (state.phase) {
        QwixxPhase.WHITE_CHOICE -> state.copy(phase = QwixxPhase.COLOR_CHOICE)
        QwixxPhase.COLOR_CHOICE -> {
            val penalized = if (!state.activeCrossedThisTurn) {
                addPenalty(state, state.activePlayerId)
            } else {
                state
            }
            penalized.copy(phase = QwixxPhase.OTHER_PLAYERS)
        }
        else -> state
    }

    fun addPenalty(state: QwixxState, playerId: String): QwixxState {
        val pState = state.playerStates[playerId]!!
        return state.copy(
            playerStates = state.playerStates + (playerId to pState.copy(penalties = pState.penalties + 1)),
        )
    }

    fun endTurn(state: QwixxState): QwixxState {
        if (isGameOver(state)) {
            return state.copy(phase = QwixxPhase.FINISHED)
        }
        val nextIdx = (state.currentPlayerIndex + 1) % state.playerOrder.size
        return state.copy(
            currentPlayerIndex = nextIdx,
            activePlayerId = state.playerOrder[nextIdx],
            roundNumber = state.roundNumber + 1,
            activeCrossedThisTurn = false,
            phase = QwixxPhase.ROLLING,
        )
    }

    fun isGameOver(state: QwixxState): Boolean =
        state.globalLockedRows.size >= 2 || state.playerStates.values.any { it.penalties >= 4 }

    /** AI bot helper for white-sum choice (active or passive). Returns null to pass. */
    fun chooseBotWhiteMove(
        state: QwixxState,
        playerId: String,
        difficulty: BotDifficulty = BotDifficulty.MEDIUM,
    ): QwixxColor? {
        val pState = state.playerStates[playerId] ?: return null
        val candidates = QwixxColor.entries.filter { color ->
            color !in state.globalLockedRows && canSafelyCross(pState.rows[color]!!, state.whiteSum)
        }
        if (candidates.isEmpty()) return null
        if (difficulty == BotDifficulty.EASY) {
            return if (random.nextInt(3) == 0) null else candidates[random.nextInt(candidates.size)]
        }
        val best = candidates.minBy { gapSize(pState.rows[it]!!, state.whiteSum) }
        val maxAcceptableGap = if (difficulty == BotDifficulty.HARD) 2 else 3
        return if (gapSize(pState.rows[best]!!, state.whiteSum) <= maxAcceptableGap) best else null
    }

    /** AI bot helper for active player's color choice. Returns null to skip (may take misthrow). */
    fun chooseBotColorMove(
        state: QwixxState,
        playerId: String,
        difficulty: BotDifficulty = BotDifficulty.MEDIUM,
    ): Pair<QwixxColor, Int>? {
        val pState = state.playerStates[playerId] ?: return null
        val candidates = QwixxColor.entries.flatMap { color ->
            if (color in state.globalLockedRows) {
                emptyList()
            } else {
                state.colorSums(color)
                    .filter { sum -> canSafelyCross(pState.rows[color]!!, sum) }
                    .map { sum -> Triple(color, sum, gapSize(pState.rows[color]!!, sum)) }
            }
        }
        if (candidates.isEmpty()) return null
        if (difficulty == BotDifficulty.EASY) {
            val pick = candidates[random.nextInt(candidates.size)]
            return pick.first to pick.second
        }
        val best = candidates.minBy { it.third }
        // Avoid unnecessary misthrows when crossing is reasonably close.
        return if (!state.activeCrossedThisTurn || best.third <= 2) best.first to best.second else null
    }

    private fun canSafelyCross(row: QwixxRowState, number: Int): Boolean {
        if (!row.canCross(number)) return false
        // Avoid prematurely crossing the final box before 4 prior crosses.
        if (number == row.numbers.last() && row.crossedNumbers.size < 4) return false
        return true
    }

    private fun gapSize(row: QwixxRowState, number: Int): Int {
        val nums = row.numbers
        val lastIdx = if (row.crossedNumbers.isEmpty()) -1 else nums.indexOf(row.crossedNumbers.last())
        return nums.indexOf(number) - lastIdx - 1
    }
}
