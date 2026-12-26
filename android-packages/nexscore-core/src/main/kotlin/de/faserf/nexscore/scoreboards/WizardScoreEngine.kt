// SPDX-License-Identifier: MIT
package de.faserf.nexscore.scoreboards

import de.faserf.nexscore.core.UndoRedoStack
import kotlin.math.abs

enum class WizardScoringVariant {
    STANDARD,
    LENIENT,
    EXTREME,
}

data class WizardRound(
    val roundIndex: Int,
    val bids: Map<String, Int> = emptyMap(),
    val tricks: Map<String, Int> = emptyMap(),
    val blownTricks: Int = 0,
    val playedDragon: Map<String, Boolean> = emptyMap(),
    val playedFairy: Map<String, Boolean> = emptyMap(),
)

data class WizardGameState(
    val playerIds: List<String> = emptyList(),
    val rounds: List<WizardRound> = emptyList(),
    val scoringVariant: WizardScoringVariant = WizardScoringVariant.STANDARD,
    val cannotEqualRoundIndex: Boolean = false,
    val anniversaryCards: Boolean = false,
    val customStartRound: Int = 1,
    val customTotalRounds: Int? = null,
    val currentRoundBids: Map<String, Int> = emptyMap(),
    val startedAtIso: String? = null,
    val endedAtIso: String? = null,
)

/**
 * Scoreboard engine for Wizard supporting standard, lenient, extreme,
 * anniversary card bonuses, and full undo/redo history.
 */
class WizardScoreEngine(
    initialState: WizardGameState = WizardGameState(),
    maxHistory: Int = UndoRedoStack.DEFAULT_MAX_HISTORY,
) {
    private var history: UndoRedoStack<WizardGameState> = UndoRedoStack.of(initialState, maxHistory)

    val state: WizardGameState get() = history.current
    val canUndo: Boolean get() = history.canUndo
    val canRedo: Boolean get() = history.canRedo

    fun initGame(
        playerIds: List<String>,
        scoringVariant: WizardScoringVariant = WizardScoringVariant.STANDARD,
        cannotEqualRoundIndex: Boolean = false,
        anniversaryCards: Boolean = false,
        customStartRound: Int = 1,
        customTotalRounds: Int? = null,
        startedAtIso: String? = null,
    ) {
        require(playerIds.size >= 2) { "Wizard requires at least 2 players" }
        history = history.reset(
            WizardGameState(
                playerIds = playerIds,
                scoringVariant = scoringVariant,
                cannotEqualRoundIndex = cannotEqualRoundIndex,
                anniversaryCards = anniversaryCards,
                customStartRound = customStartRound,
                customTotalRounds = customTotalRounds,
                startedAtIso = startedAtIso,
            ),
        )
    }

    fun recordBids(bids: Map<String, Int>, roundIndex: Int): Boolean {
        if (state.cannotEqualRoundIndex && bids.values.sum() == roundIndex) {
            return false
        }
        history = history.push(state.copy(currentRoundBids = bids))
        return true
    }

    fun addRound(round: WizardRound) {
        history = history.push(
            state.copy(
                rounds = state.rounds + round,
                currentRoundBids = emptyMap(),
            ),
        )
    }

    fun updateState(next: WizardGameState) {
        history = history.push(next)
    }

    fun finishGame(endedAtIso: String) {
        history = history.push(state.copy(endedAtIso = endedAtIso))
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

    fun reset(newState: WizardGameState = WizardGameState(playerIds = state.playerIds, scoringVariant = state.scoringVariant)) {
        history = history.reset(newState)
    }

    fun calculatePlayerScore(playerId: String): Int =
        calculatePlayerScore(playerId, state.rounds, state.scoringVariant)

    fun scores(): Map<String, Int> {
        val ids = state.playerIds.ifEmpty {
            state.rounds.flatMap { it.bids.keys + it.tricks.keys }.distinct()
        }
        return ids.associateWith { calculatePlayerScore(it) }
    }

    fun leaders(): List<String> {
        val currentScores = scores()
        if (currentScores.isEmpty()) return emptyList()
        val maxScore = currentScores.values.max()
        return currentScores.filterValues { it == maxScore }.keys.toList()
    }

    fun validateTricks(tricks: Map<String, Int>, blownTricks: Int, targetRoundIndex: Int): Boolean {
        val total = tricks.values.sum() + (if (state.anniversaryCards) blownTricks else 0)
        return total == targetRoundIndex
    }

    companion object {
        /**
         * Standard: exact = +20 + tricks*10, miss = -(diff*10).
         * Lenient:  exact = +20 + tricks*10, miss = (tricks*10) - (diff*10).
         * Extreme:  exact = +30 + tricks*10, miss = -(diff*20).
         * Anniversary: Dragon = +10, Fairy = -10.
         */
        fun calculateRoundScore(
            playerId: String,
            round: WizardRound,
            variant: WizardScoringVariant = WizardScoringVariant.STANDARD,
        ): Int {
            val bid = round.bids[playerId] ?: return 0
            val trick = round.tricks[playerId] ?: return 0
            var score = if (bid == trick) {
                val bonus = if (variant == WizardScoringVariant.EXTREME) 30 else 20
                bonus + trick * 10
            } else {
                val diff = abs(bid - trick)
                when (variant) {
                    WizardScoringVariant.LENIENT -> (trick * 10) - (diff * 10)
                    WizardScoringVariant.EXTREME -> -(diff * 20)
                    WizardScoringVariant.STANDARD -> -(diff * 10)
                }
            }
            if (round.playedDragon[playerId] == true) score += 10
            if (round.playedFairy[playerId] == true) score -= 10
            return score
        }

        fun calculatePlayerScore(
            playerId: String,
            rounds: List<WizardRound>,
            variant: WizardScoringVariant = WizardScoringVariant.STANDARD,
        ): Int = rounds.sumOf { calculateRoundScore(playerId, it, variant) }
    }
}
