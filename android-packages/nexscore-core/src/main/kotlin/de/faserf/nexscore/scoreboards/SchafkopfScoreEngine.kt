// SPDX-License-Identifier: MIT
package de.faserf.nexscore.scoreboards

import de.faserf.nexscore.core.UndoRedoStack
import kotlin.math.roundToInt

enum class SchafkopfGameType {
    SAUSPIEL,
    WENZ,
    FARBWENZ,
    GEIER,
    SOLO,
    TOUT,
    SIE,
    RAMSCH,
}

/**
 * Single 4-player Schafkopf round with Bavarian payout rules.
 * Base tariff is expressed in cents (default 10 cents = 0.10 EUR) for exact zero-sum math.
 */
data class SchafkopfRound(
    val roundIndex: Int,
    val gameType: SchafkopfGameType,
    val activePlayerId: String,
    val partnerPlayerId: String? = null,
    val points: Map<String, Int> = emptyMap(),
    val schneider: Boolean = false,
    val schwarz: Boolean = false,
    val runners: Int = 0,
    val baseTariffCents: Int = 10,
    val isBockRound: Boolean = false,
    val isMussSpiel: Boolean = false,
    val jungfrauCount: Int? = null,
) {
    val baseTariff: Double get() = baseTariffCents / 100.0

    fun calculateGameValueCents(): Int {
        var value = baseTariffCents
        when (gameType) {
            SchafkopfGameType.TOUT -> value *= 4
            SchafkopfGameType.SIE -> value *= 8
            SchafkopfGameType.SAUSPIEL, SchafkopfGameType.RAMSCH -> Unit
            else -> value *= 2
        }
        if (schneider) value += baseTariffCents
        if (schwarz) value += baseTariffCents
        if (runners >= 3) value += runners * baseTariffCents
        if (isBockRound) value *= 2
        return value
    }

    fun calculatePayoutsCents(allPlayerIds: List<String>): Map<String, Int> {
        require(allPlayerIds.size == 4) { "Schafkopf requires exactly 4 players" }
        val gameValue = calculateGameValueCents()
        val payouts = allPlayerIds.associateWith { 0 }.toMutableMap()

        when (gameType) {
            SchafkopfGameType.SAUSPIEL -> {
                val activeTeamPoints =
                    (points[activePlayerId] ?: 0) + (partnerPlayerId?.let { points[it] ?: 0 } ?: 0)
                val activeWon = activeTeamPoints > 60
                val delta = if (activeWon) gameValue else -gameValue
                payouts[activePlayerId] = delta
                if (partnerPlayerId != null) {
                    payouts[partnerPlayerId] = delta
                }
                allPlayerIds
                    .filter { it != activePlayerId && it != partnerPlayerId }
                    .forEach { payouts[it] = -delta }
            }

            SchafkopfGameType.RAMSCH -> {
                val loserId = allPlayerIds.maxByOrNull { points[it] ?: 0 } ?: activePlayerId
                val loserPoints = points[loserId] ?: 0
                val effectiveJungfrau = jungfrauCount ?: if (points.isNotEmpty() && allPlayerIds.any { it != loserId && (points[it] ?: 0) == 0 }) 1 else 0
                val ramschValue = if (effectiveJungfrau > 0) gameValue shl effectiveJungfrau else gameValue
                if (loserPoints > 0) {
                    payouts[loserId] = -ramschValue * 3
                    allPlayerIds.filter { it != loserId }.forEach { payouts[it] = ramschValue }
                }
            }

            else -> {
                val activePoints = points[activePlayerId] ?: 0
                val activeWon = activePoints > 60
                val soloTotal = gameValue * 3
                val winAmount = if (activeWon) soloTotal else -soloTotal
                payouts[activePlayerId] = winAmount
                val perOpponent = -(winAmount / 3)
                allPlayerIds
                    .filter { it != activePlayerId }
                    .forEach { payouts[it] = perOpponent }
            }
        }

        return payouts
    }

    fun calculatePayouts(allPlayerIds: List<String>): Map<String, Double> =
        calculatePayoutsCents(allPlayerIds).mapValues { it.value / 100.0 }
}

data class SchafkopfGameState(
    val playerIds: List<String> = emptyList(),
    val rounds: List<SchafkopfRound> = emptyList(),
    val stockCents: Int = 0,
    val bockRoundsRemaining: Int = 0,
    val startedAtIso: String? = null,
    val endedAtIso: String? = null,
) {
    val stock: Double get() = stockCents / 100.0

    fun getPlayerBalanceCents(playerId: String): Int =
        rounds.sumOf { it.calculatePayoutsCents(playerIds)[playerId] ?: 0 }

    fun getPlayerBalance(playerId: String): Double =
        getPlayerBalanceCents(playerId) / 100.0
}

/**
 * 4-player Bavarian Schafkopf scoreboard engine with zero-sum cent payouts.
 */
class SchafkopfScoreEngine(
    initialState: SchafkopfGameState = SchafkopfGameState(),
    maxHistory: Int = UndoRedoStack.DEFAULT_MAX_HISTORY,
) {
    private var history: UndoRedoStack<SchafkopfGameState> = UndoRedoStack.of(initialState, maxHistory)

    val state: SchafkopfGameState get() = history.current
    val canUndo: Boolean get() = history.canUndo
    val canRedo: Boolean get() = history.canRedo

    fun initPlayers(playerIds: List<String>, startedAtIso: String? = null) {
        require(playerIds.size == 4) { "Schafkopf requires exactly 4 players" }
        history = history.reset(
            SchafkopfGameState(playerIds = playerIds, startedAtIso = startedAtIso),
        )
    }

    fun addRound(round: SchafkopfRound) {
        val effectiveRound = if (state.bockRoundsRemaining > 0 && !round.isBockRound) {
            round.copy(isBockRound = true)
        } else {
            round
        }
        val nextBock = if (state.bockRoundsRemaining > 0) state.bockRoundsRemaining - 1 else 0
        history = history.push(
            state.copy(
                rounds = state.rounds + effectiveRound,
                bockRoundsRemaining = nextBock,
            ),
        )
    }

    fun updateStock(deltaEuro: Double) {
        val deltaCents = (deltaEuro * 100.0).roundToInt()
        history = history.push(state.copy(stockCents = state.stockCents + deltaCents))
    }

    fun setBockRounds(count: Int) {
        require(count >= 0) { "Bock rounds must be non-negative" }
        history = history.push(state.copy(bockRoundsRemaining = count))
    }

    fun finishGame(endedAtIso: String) {
        history = history.push(state.copy(endedAtIso = endedAtIso))
    }

    fun balancesCents(): Map<String, Int> =
        state.playerIds.associateWith { state.getPlayerBalanceCents(it) }

    fun balances(): Map<String, Double> =
        balancesCents().mapValues { it.value / 100.0 }

    fun leaders(): List<String> {
        val current = balancesCents()
        if (current.isEmpty()) return emptyList()
        val maxBalance = current.values.max()
        return current.filterValues { it == maxBalance }.keys.toList()
    }

    fun undo(): Boolean {
        if (!history.canUndo) return false
        history = history.undo()
        return true
    }

    fun redo(): Boolean {
        if (!history.canRedo) return false
        history = history.redo()
        return true
    }

    fun reset() {
        history = history.reset(SchafkopfGameState(playerIds = state.playerIds))
    }
}
