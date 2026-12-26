// SPDX-License-Identifier: MIT
package de.faserf.nexscore.scoreboards

import de.faserf.nexscore.core.UndoRedoStack

enum class ArschlochRank(val labelDe: String, val labelEn: String, val points: Int) {
    PRESIDENT("Präsident", "President", 2),
    VICE_PRESIDENT("Vizepräsident", "Vice President", 1),
    NEUTRAL("Bürger", "Citizen", 0),
    VICE_ARSCHLOCH("Vize-Arschloch", "Vice Arschloch", -1),
    ARSCHLOCH("Arschloch", "Arschloch", -2),
}

data class CardExchangePrompt(
    val fromPlayerId: String,
    val fromPlayerName: String,
    val toPlayerId: String,
    val toPlayerName: String,
    val cardCount: Int,
    val cardQuality: String,
)

data class ArschlochPlayerState(
    val roundsAsPresident: Int = 0,
    val roundsAsArschloch: Int = 0,
    val lastRank: ArschlochRank? = null,
    val points: Int = 0,
)

data class ArschlochRound(
    val roundIndex: Int,
    val finishOrder: Map<String, Int>,
)

data class ArschlochGameState(
    val playerStates: Map<String, ArschlochPlayerState> = emptyMap(),
    val rounds: List<ArschlochRound> = emptyList(),
    val usePoints: Boolean = true,
    val cardSwappingCount: Int = 2,
)

/**
 * Rank and card-exchange scoreboard engine for Arschloch / President (2–8 players).
 */
class ArschlochScoreEngine(
    initialState: ArschlochGameState = ArschlochGameState(),
    maxHistory: Int = UndoRedoStack.DEFAULT_MAX_HISTORY,
) {
    private var history: UndoRedoStack<ArschlochGameState> = UndoRedoStack.of(initialState, maxHistory)

    val state: ArschlochGameState get() = history.current
    val canUndo: Boolean get() = history.canUndo
    val canRedo: Boolean get() = history.canRedo

    fun initPlayers(
        playerIds: List<String>,
        usePoints: Boolean = true,
        cardSwappingCount: Int = 2,
    ) {
        require(playerIds.size in MIN_PLAYERS..MAX_PLAYERS) {
            "Arschloch requires between $MIN_PLAYERS and $MAX_PLAYERS players"
        }
        history = history.reset(
            ArschlochGameState(
                playerStates = playerIds.associateWith { ArschlochPlayerState() },
                usePoints = usePoints,
                cardSwappingCount = cardSwappingCount,
            ),
        )
    }

    /**
     * Records a completed round where [finishOrder] maps playerId -> 1-based position.
     */
    fun recordRound(finishOrder: Map<String, Int>) {
        val totalPlayers = finishOrder.size
        require(totalPlayers in MIN_PLAYERS..MAX_PLAYERS) {
            "Round finish order must contain $MIN_PLAYERS..$MAX_PLAYERS players"
        }
        val updatedStates = state.playerStates.toMutableMap()
        finishOrder.forEach { (playerId, position) ->
            val current = updatedStates[playerId] ?: ArschlochPlayerState()
            val rank = rankFromPosition(position, totalPlayers)
            updatedStates[playerId] = current.copy(
                roundsAsPresident = current.roundsAsPresident + (if (rank == ArschlochRank.PRESIDENT) 1 else 0),
                roundsAsArschloch = current.roundsAsArschloch + (if (rank == ArschlochRank.ARSCHLOCH) 1 else 0),
                lastRank = rank,
                points = current.points + (if (state.usePoints) rank.points else 0),
            )
        }
        val nextRound = ArschlochRound(roundIndex = state.rounds.size + 1, finishOrder = finishOrder)
        history = history.push(
            state.copy(
                playerStates = updatedStates,
                rounds = state.rounds + nextRound,
            ),
        )
    }

    fun cardExchangePrompts(playerNames: Map<String, String> = emptyMap()): List<CardExchangePrompt> {
        val lastRound = state.rounds.lastOrNull() ?: return emptyList()
        return buildCardExchangePrompts(
            lastFinishOrder = lastRound.finishOrder,
            playerNames = playerNames,
            cardSwappingCount = state.cardSwappingCount,
        )
    }

    fun leaders(): List<String> = state.playerStates.entries
        .sortedWith(
            compareByDescending<Map.Entry<String, ArschlochPlayerState>> { it.value.points }
                .thenBy { it.value.roundsAsArschloch },
        )
        .map { it.key }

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
        val ids = state.playerStates.keys.toList()
        history = history.reset(
            ArschlochGameState(
                playerStates = ids.associateWith { ArschlochPlayerState() },
                usePoints = state.usePoints,
                cardSwappingCount = state.cardSwappingCount,
            ),
        )
    }

    companion object {
        const val MIN_PLAYERS = 2
        const val MAX_PLAYERS = 8

        fun rankFromPosition(position: Int, totalPlayers: Int): ArschlochRank = when {
            position == 1 -> ArschlochRank.PRESIDENT
            position == 2 && totalPlayers == 2 -> ArschlochRank.ARSCHLOCH
            position == 2 && totalPlayers >= 4 -> ArschlochRank.VICE_PRESIDENT
            position == totalPlayers -> ArschlochRank.ARSCHLOCH
            position == totalPlayers - 1 && totalPlayers >= 3 -> ArschlochRank.VICE_ARSCHLOCH
            else -> ArschlochRank.NEUTRAL
        }

        fun buildCardExchangePrompts(
            lastFinishOrder: Map<String, Int>,
            playerNames: Map<String, String> = emptyMap(),
            cardSwappingCount: Int = 2,
        ): List<CardExchangePrompt> {
            val totalPlayers = lastFinishOrder.size
            if (totalPlayers < 2 || cardSwappingCount <= 0) return emptyList()

            val sorted = lastFinishOrder.entries.sortedBy { it.value }
            val presidentId = sorted.first().key
            val arschlochId = sorted.last().key
            val presidentName = playerNames[presidentId] ?: presidentId
            val arschlochName = playerNames[arschlochId] ?: arschlochId

            val prompts = mutableListOf(
                CardExchangePrompt(
                    fromPlayerId = arschlochId,
                    fromPlayerName = arschlochName,
                    toPlayerId = presidentId,
                    toPlayerName = presidentName,
                    cardCount = cardSwappingCount,
                    cardQuality = "highest",
                ),
                CardExchangePrompt(
                    fromPlayerId = presidentId,
                    fromPlayerName = presidentName,
                    toPlayerId = arschlochId,
                    toPlayerName = arschlochName,
                    cardCount = cardSwappingCount,
                    cardQuality = "lowest",
                ),
            )

            if (totalPlayers >= 5 && cardSwappingCount > 1) {
                val vicePresidentId = sorted[1].key
                val viceArschlochId = sorted[sorted.lastIndex - 1].key
                val vicePresidentName = playerNames[vicePresidentId] ?: vicePresidentId
                val viceArschlochName = playerNames[viceArschlochId] ?: viceArschlochId
                prompts += CardExchangePrompt(
                    fromPlayerId = viceArschlochId,
                    fromPlayerName = viceArschlochName,
                    toPlayerId = vicePresidentId,
                    toPlayerName = vicePresidentName,
                    cardCount = 1,
                    cardQuality = "highest",
                )
                prompts += CardExchangePrompt(
                    fromPlayerId = vicePresidentId,
                    fromPlayerName = vicePresidentName,
                    toPlayerId = viceArschlochId,
                    toPlayerName = viceArschlochName,
                    cardCount = 1,
                    cardQuality = "lowest",
                )
            }

            return prompts
        }
    }
}
