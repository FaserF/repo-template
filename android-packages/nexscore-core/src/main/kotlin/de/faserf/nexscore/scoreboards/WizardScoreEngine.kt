// SPDX-License-Identifier: MIT
package de.faserf.nexscore.scoreboards

import de.faserf.nexscore.core.UndoRedoStack
import kotlin.math.abs

enum class WizardScoringVariant {
    STANDARD,
    LENIENT,
    EXTREME,
}

enum class JesterTrumpRule {
    NO_TRUMP,
    FIRST_CARD_SUIT,
    DEALER_CHOOSE,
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
    val ruleSticheDuertenNichtAufgehen: Boolean = false,
    val jesterTrumpRules: JesterTrumpRule = JesterTrumpRule.NO_TRUMP,
) {
    /** Effective forbidden-bid rule (alias supporting both legacy and German flag names). */
    val isForbiddenBidActive: Boolean
        get() = cannotEqualRoundIndex || ruleSticheDuertenNichtAufgehen

    /** Total number of rounds to play, honoring custom start/total overrides. */
    fun effectiveTotalRounds(): Int {
        val defaultTotal = if (playerIds.isNotEmpty()) 60 / playerIds.size else 10
        val raw = customTotalRounds ?: defaultTotal
        return maxOf(1, raw)
    }

    /** Ordered round hand-size sequence starting at [customStartRound]. */
    fun roundSequence(): List<Int> {
        val start = maxOf(1, customStartRound)
        val end = maxOf(start, effectiveTotalRounds())
        return (start..end).toList()
    }
}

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
        ruleSticheDuertenNichtAufgehen: Boolean = false,
        jesterTrumpRules: JesterTrumpRule = JesterTrumpRule.NO_TRUMP,
    ) {
        require(playerIds.size >= 2) { "Wizard requires at least 2 players" }
        history = history.reset(
            WizardGameState(
                playerIds = playerIds,
                scoringVariant = scoringVariant,
                cannotEqualRoundIndex = cannotEqualRoundIndex || ruleSticheDuertenNichtAufgehen,
                anniversaryCards = anniversaryCards,
                customStartRound = maxOf(1, customStartRound),
                customTotalRounds = customTotalRounds,
                startedAtIso = startedAtIso,
                ruleSticheDuertenNichtAufgehen = ruleSticheDuertenNichtAufgehen,
                jesterTrumpRules = jesterTrumpRules,
            ),
        )
    }

    /**
     * Returns the disallowed bid for the final bidder when forbidden-bid mode is enabled,
     * or null when any bid is allowed.
     */
    fun forbiddenBid(bidsSoFar: Map<String, Int>, roundIndex: Int): Int? {
        if (!state.isForbiddenBidActive) return null
        val forbidden = roundIndex - bidsSoFar.values.sum()
        return if (forbidden in 0..roundIndex) forbidden else null
    }

    fun recordBids(bids: Map<String, Int>, roundIndex: Int): Boolean {
        if (state.isForbiddenBidActive && bids.values.sum() == roundIndex) {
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
