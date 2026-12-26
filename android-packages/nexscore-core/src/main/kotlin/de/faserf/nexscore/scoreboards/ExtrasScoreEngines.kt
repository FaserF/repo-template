// SPDX-License-Identifier: MIT
package de.faserf.nexscore.scoreboards

import de.faserf.nexscore.core.UndoRedoStack

// ---------------------------------------------------------------------------
// Darts (X01: 301 / 501 + double/master out + checkout suggestions)
// ---------------------------------------------------------------------------

enum class DartsFinishType { SINGLE, DOUBLE, MASTER }

enum class DartsStartType { STRAIGHT, DOUBLE, MASTER }

data class DartThrow(val score: Int, val multiplier: Int = 1) {
    val total: Int get() = score * multiplier
}

data class DartRound(
    val throws: List<DartThrow> = emptyList(),
    val isDirect: Boolean = false,
    val directScore: Int? = null,
) {
    val roundTotal: Int get() = if (isDirect) (directScore ?: 0) else throws.sumOf { it.total }
}

data class DartPlayerState(
    val startingScore: Int = 501,
    val rounds: List<DartRound> = emptyList(),
    val finishType: DartsFinishType = DartsFinishType.DOUBLE,
    val startType: DartsStartType = DartsStartType.STRAIGHT,
) {
    val currentScore: Int
        get() {
            var score = startingScore
            var hasStarted = startType == DartsStartType.STRAIGHT
            for (round in rounds) {
                if (round.isDirect) {
                    val roundTotal = round.roundTotal
                    if (!hasStarted && roundTotal > 0) hasStarted = true
                    if (hasStarted) {
                        val candidate = score - roundTotal
                        if (candidate > 1 || candidate == 0) score = candidate
                    }
                    if (score == 0) break
                    continue
                }
                var remaining = score
                var bust = false
                val startedBeforeRound = hasStarted
                for (dart in round.throws) {
                    if (!hasStarted) {
                        val qualifies = (startType == DartsStartType.DOUBLE && dart.multiplier == 2) ||
                            (startType == DartsStartType.MASTER && dart.multiplier >= 2)
                        if (!qualifies) continue
                        hasStarted = true
                    }
                    val candidate = remaining - dart.total
                    if (candidate > 1) {
                        remaining = candidate
                    } else if (candidate == 0) {
                        val validFinish = when (finishType) {
                            DartsFinishType.SINGLE -> true
                            DartsFinishType.DOUBLE -> dart.multiplier == 2
                            DartsFinishType.MASTER -> dart.multiplier >= 2
                        }
                        if (validFinish) {
                            remaining = 0
                            break
                        }
                        bust = true
                        break
                    } else {
                        bust = true
                        break
                    }
                }
                if (!bust) score = remaining else if (!startedBeforeRound) hasStarted = false
                if (score == 0) break
            }
            return score
        }

    val averagePerDart: Double
        get() {
            val totalThrows = rounds.sumOf { if (it.isDirect) 3 else it.throws.size }
            if (totalThrows == 0) return 0.0
            return (startingScore - currentScore).toDouble() / totalThrows
        }
}

data class DartsGameState(
    val playerStates: Map<String, DartPlayerState> = emptyMap(),
    val targetScore: Int = 501,
    val finishType: DartsFinishType = DartsFinishType.DOUBLE,
    val startType: DartsStartType = DartsStartType.STRAIGHT,
)

class DartsScoreEngine(
    initialState: DartsGameState = DartsGameState(),
    maxHistory: Int = UndoRedoStack.DEFAULT_MAX_HISTORY,
) {
    private var history: UndoRedoStack<DartsGameState> = UndoRedoStack.of(initialState, maxHistory)

    val state: DartsGameState get() = history.current
    val canUndo: Boolean get() = history.canUndo
    val canRedo: Boolean get() = history.canRedo

    fun initPlayers(
        playerIds: List<String>,
        targetScore: Int = 501,
        finishType: DartsFinishType = DartsFinishType.DOUBLE,
        startType: DartsStartType = DartsStartType.STRAIGHT,
    ) {
        require(playerIds.isNotEmpty() && targetScore > 1) { "Invalid Darts setup" }
        history = history.reset(
            DartsGameState(
                playerStates = playerIds.associateWith {
                    DartPlayerState(targetScore, emptyList(), finishType, startType)
                },
                targetScore = targetScore,
                finishType = finishType,
                startType = startType,
            ),
        )
    }

    fun addRound(playerId: String, round: DartRound): Boolean {
        val playerState = state.playerStates[playerId] ?: return false
        val updated = playerState.copy(rounds = playerState.rounds + round)
        history = history.push(state.copy(playerStates = state.playerStates + (playerId to updated)))
        return true
    }

    fun remainingScores(): Map<String, Int> = state.playerStates.mapValues { it.value.currentScore }

    fun winner(): String? = state.playerStates.entries.firstOrNull { it.value.currentScore == 0 }?.key

    fun checkoutSuggestionFor(playerId: String): List<String>? =
        state.playerStates[playerId]?.let { checkoutSuggestion(it.currentScore) }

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

    companion object {
        private val BOGEY_NUMBERS = setOf(159, 162, 163, 165, 166, 168, 169)
        private val CHECKOUT_MAP: Map<Int, List<String>> = mapOf(
            2 to listOf("D1"), 3 to listOf("S1", "D1"), 4 to listOf("D2"), 5 to listOf("S1", "D2"),
            6 to listOf("D3"), 7 to listOf("S3", "D2"), 8 to listOf("D4"), 9 to listOf("S1", "D4"),
            10 to listOf("D5"), 11 to listOf("S3", "D4"), 12 to listOf("D6"), 13 to listOf("S5", "D4"),
            14 to listOf("D7"), 15 to listOf("S7", "D4"), 16 to listOf("D8"), 17 to listOf("S1", "D8"),
            18 to listOf("D9"), 19 to listOf("S3", "D8"), 20 to listOf("D10"), 21 to listOf("S5", "D8"),
            22 to listOf("D11"), 23 to listOf("S7", "D8"), 24 to listOf("D12"), 25 to listOf("S9", "D8"),
            26 to listOf("D13"), 27 to listOf("S11", "D8"), 28 to listOf("D14"), 29 to listOf("S13", "D8"),
            30 to listOf("D15"), 31 to listOf("S15", "D8"), 32 to listOf("D16"), 33 to listOf("S1", "D16"),
            34 to listOf("D17"), 35 to listOf("S3", "D16"), 36 to listOf("D18"), 37 to listOf("S5", "D16"),
            38 to listOf("D19"), 39 to listOf("S7", "D16"), 40 to listOf("D20"), 41 to listOf("S9", "D16"),
            42 to listOf("S10", "D16"), 43 to listOf("S11", "D16"), 44 to listOf("S12", "D16"), 45 to listOf("S13", "D16"),
            46 to listOf("S14", "D16"), 47 to listOf("S15", "D16"), 48 to listOf("S16", "D16"), 49 to listOf("S17", "D16"),
            50 to listOf("D25"), 51 to listOf("S19", "D16"), 52 to listOf("S20", "D16"), 53 to listOf("S13", "D20"),
            54 to listOf("S14", "D20"), 55 to listOf("S15", "D20"), 56 to listOf("S16", "D20"), 57 to listOf("S17", "D20"),
            58 to listOf("S18", "D20"), 59 to listOf("S19", "D20"), 60 to listOf("S20", "D20"), 61 to listOf("T15", "D8"),
            62 to listOf("T10", "D16"), 63 to listOf("T13", "D12"), 64 to listOf("T16", "D8"), 65 to listOf("T19", "D4"),
            66 to listOf("T10", "D18"), 67 to listOf("T17", "D8"), 68 to listOf("T16", "D10"), 69 to listOf("T19", "D6"),
            70 to listOf("T10", "D20"), 71 to listOf("T13", "D16"), 72 to listOf("T16", "D12"), 73 to listOf("T19", "D8"),
            74 to listOf("T14", "D16"), 75 to listOf("T17", "D12"), 76 to listOf("T20", "D8"), 77 to listOf("T15", "D16"),
            78 to listOf("T18", "D12"), 79 to listOf("T19", "D11"), 80 to listOf("T20", "D10"), 81 to listOf("T19", "D12"),
            82 to listOf("T14", "D20"), 83 to listOf("T17", "D16"), 84 to listOf("T20", "D12"), 85 to listOf("T15", "D20"),
            86 to listOf("T18", "D16"), 87 to listOf("T19", "D15"), 88 to listOf("T20", "D14"), 89 to listOf("T19", "D16"),
            90 to listOf("T20", "D15"), 91 to listOf("T17", "D20"), 92 to listOf("T20", "D16"), 93 to listOf("T19", "D18"),
            94 to listOf("T18", "D20"), 95 to listOf("T19", "D19"), 96 to listOf("T20", "D18"), 97 to listOf("T19", "D20"),
            98 to listOf("T20", "D19"), 99 to listOf("T19", "S10", "D16"), 100 to listOf("T20", "D20"),
            101 to listOf("T17", "S18", "D16"), 102 to listOf("T20", "S10", "D16"), 103 to listOf("T19", "S10", "D18"),
            104 to listOf("T20", "S12", "D16"), 105 to listOf("T19", "S16", "D16"), 106 to listOf("T20", "S10", "D18"),
            107 to listOf("T19", "S18", "D16"), 108 to listOf("T20", "S16", "D16"), 109 to listOf("T19", "S20", "D16"),
            110 to listOf("T20", "S18", "D16"), 111 to listOf("T20", "S19", "D16"), 112 to listOf("T20", "S12", "D20"),
            113 to listOf("T19", "S16", "D20"), 114 to listOf("T20", "S14", "D20"), 115 to listOf("T20", "S15", "D20"),
            116 to listOf("T20", "S16", "D20"), 117 to listOf("T20", "S17", "D20"), 118 to listOf("T20", "S18", "D20"),
            119 to listOf("T19", "T10", "D16"), 120 to listOf("T20", "S20", "D20"), 121 to listOf("T20", "T11", "D14"),
            122 to listOf("T18", "T16", "D10"), 123 to listOf("T19", "T16", "D9"), 124 to listOf("T20", "T16", "D8"),
            125 to listOf("T20", "T15", "D10"), 126 to listOf("T19", "T19", "D6"), 127 to listOf("T20", "T17", "D8"),
            128 to listOf("T18", "T18", "D10"), 129 to listOf("T19", "T16", "D12"), 130 to listOf("T20", "T18", "D8"),
            131 to listOf("T20", "T13", "D16"), 132 to listOf("T20", "T16", "D12"), 133 to listOf("T20", "T17", "D11"),
            134 to listOf("T20", "T14", "D16"), 135 to listOf("T20", "T17", "D12"), 136 to listOf("T20", "T20", "D8"),
            137 to listOf("T19", "T16", "D16"), 138 to listOf("T20", "T18", "D12"), 139 to listOf("T19", "T14", "D20"),
            140 to listOf("T20", "T20", "D10"), 141 to listOf("T20", "T15", "D18"), 142 to listOf("T20", "T14", "D20"),
            143 to listOf("T20", "T17", "D16"), 144 to listOf("T20", "T20", "D12"), 145 to listOf("T20", "T15", "D20"),
            146 to listOf("T20", "T18", "D16"), 147 to listOf("T19", "T18", "D18"), 148 to listOf("T20", "T16", "D20"),
            149 to listOf("T20", "T19", "D16"), 150 to listOf("T20", "T20", "D15"), 151 to listOf("T20", "T17", "D20"),
            152 to listOf("T20", "T20", "D16"), 153 to listOf("T20", "T19", "D18"), 154 to listOf("T20", "T18", "D20"),
            155 to listOf("T19", "T19", "D20"), 156 to listOf("T20", "T20", "D18"), 157 to listOf("T20", "T19", "D20"),
            158 to listOf("T20", "T20", "D19"), 160 to listOf("T20", "T20", "D20"), 161 to listOf("T20", "T17", "D25"),
            164 to listOf("T20", "T18", "D25"), 167 to listOf("T20", "T19", "D25"), 170 to listOf("T20", "T20", "D25"),
        )

        fun checkoutSuggestion(score: Int): List<String>? {
            if (score !in 2..170 || score in BOGEY_NUMBERS) return null
            return CHECKOUT_MAP[score]
        }
    }
}

// ---------------------------------------------------------------------------
// Phase 10 (phases 1–10 + penalty points)
// ---------------------------------------------------------------------------

enum class Phase10Variant { ORIGINAL, MASTERS, LEVEL_UP, DUEL, CUSTOM }

data class Phase10Phase(val number: Int, val description: String)

object Phase10PhaseSet {
    val ORIGINAL: List<Phase10Phase> = listOf(
        Phase10Phase(1, "2 sets of 3"),
        Phase10Phase(2, "1 set of 3 + 1 run of 4"),
        Phase10Phase(3, "1 set of 4 + 1 run of 4"),
        Phase10Phase(4, "1 run of 7"),
        Phase10Phase(5, "1 run of 8"),
        Phase10Phase(6, "1 run of 9"),
        Phase10Phase(7, "2 sets of 4"),
        Phase10Phase(8, "7 cards of one colour"),
        Phase10Phase(9, "1 set of 5 + 1 set of 2"),
        Phase10Phase(10, "1 set of 5 + 1 set of 3"),
    )

    val MASTERS: List<Phase10Phase> = listOf(
        Phase10Phase(1, "4 Pairs"),
        Phase10Phase(2, "6 cards of one color"),
        Phase10Phase(3, "1 set of 4 + 1 run of 4"),
        Phase10Phase(4, "1 run of 8"),
        Phase10Phase(5, "7 cards of one color"),
        Phase10Phase(6, "1 run of 9"),
        Phase10Phase(7, "2 sets of 4"),
        Phase10Phase(8, "1 color run of 7"),
        Phase10Phase(9, "1 set of 5 + 1 pair"),
        Phase10Phase(10, "1 set of 5 + 1 set of 3"),
    )
}

data class Phase10PlayerState(
    val currentPhase: Int = 1,
    val totalScore: Int = 0,
    val completedPhases: Set<Int> = emptySet(),
) {
    val hasCompletedAllPhases: Boolean get() = completedPhases.size >= 10
}

data class Phase10GameState(
    val playerStates: Map<String, Phase10PlayerState> = emptyMap(),
    val variant: Phase10Variant = Phase10Variant.ORIGINAL,
    val customPhases: List<Phase10Phase> = emptyList(),
) {
    val activePhases: List<Phase10Phase>
        get() = when (variant) {
            Phase10Variant.MASTERS -> Phase10PhaseSet.MASTERS
            Phase10Variant.CUSTOM -> customPhases.ifEmpty { Phase10PhaseSet.ORIGINAL }
            else -> Phase10PhaseSet.ORIGINAL
        }
}

class Phase10ScoreEngine(
    initialState: Phase10GameState = Phase10GameState(),
    maxHistory: Int = UndoRedoStack.DEFAULT_MAX_HISTORY,
) {
    private var history: UndoRedoStack<Phase10GameState> = UndoRedoStack.of(initialState, maxHistory)

    val state: Phase10GameState get() = history.current
    val canUndo: Boolean get() = history.canUndo
    val canRedo: Boolean get() = history.canRedo

    fun initPlayers(playerIds: List<String>, variant: Phase10Variant = Phase10Variant.ORIGINAL) {
        require(playerIds.isNotEmpty()) { "Phase 10 requires at least 1 player" }
        history = history.reset(
            Phase10GameState(
                playerStates = playerIds.associateWith { Phase10PlayerState() },
                variant = variant,
            ),
        )
    }

    fun recordPlayerRound(
        playerId: String,
        penaltyPoints: Int,
        completedPhase: Boolean,
        phaseNumber: Int? = null,
    ): Boolean {
        val current = state.playerStates[playerId] ?: return false
        require(penaltyPoints >= 0) { "Penalty points cannot be negative" }
        val targetPhase = phaseNumber ?: current.currentPhase
        val nextCompleted = if (completedPhase) current.completedPhases + targetPhase else current.completedPhases
        val nextPhase = if (completedPhase && current.currentPhase < 10) current.currentPhase + 1 else current.currentPhase
        val updated = current.copy(
            currentPhase = nextPhase,
            totalScore = current.totalScore + penaltyPoints,
            completedPhases = nextCompleted,
        )
        history = history.push(state.copy(playerStates = state.playerStates + (playerId to updated)))
        return true
    }

    fun leaders(): List<String> = state.playerStates.entries
        .sortedWith { a, b ->
            val phaseCmp = if (state.variant == Phase10Variant.ORIGINAL || state.variant == Phase10Variant.LEVEL_UP) {
                b.value.currentPhase.compareTo(a.value.currentPhase)
            } else {
                b.value.completedPhases.size.compareTo(a.value.completedPhases.size)
            }
            if (phaseCmp != 0) phaseCmp else a.value.totalScore.compareTo(b.value.totalScore)
        }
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
}

// ---------------------------------------------------------------------------
// Romme (meld threshold + penalty scoring + Hand-Romme doubling)
// ---------------------------------------------------------------------------

data class RommeRound(
    val roundIndex: Int,
    val penaltyPoints: Map<String, Int>,
    val winnerId: String,
    val isHandRomme: Boolean = false,
)

data class RommeGameState(
    val playerIds: List<String> = emptyList(),
    val rounds: List<RommeRound> = emptyList(),
    val firstMeldPoints: Int = 40,
    val doubleOnHandRomme: Boolean = true,
)

class RommeScoreEngine(
    initialState: RommeGameState = RommeGameState(),
    maxHistory: Int = UndoRedoStack.DEFAULT_MAX_HISTORY,
) {
    private var history: UndoRedoStack<RommeGameState> = UndoRedoStack.of(initialState, maxHistory)

    val state: RommeGameState get() = history.current
    val canUndo: Boolean get() = history.canUndo
    val canRedo: Boolean get() = history.canRedo

    fun initPlayers(
        playerIds: List<String>,
        firstMeldPoints: Int = 40,
        doubleOnHandRomme: Boolean = true,
    ) {
        require(playerIds.size >= 2) { "Romme requires at least 2 players" }
        history = history.reset(
            RommeGameState(
                playerIds = playerIds,
                firstMeldPoints = firstMeldPoints,
                doubleOnHandRomme = doubleOnHandRomme,
            ),
        )
    }

    fun canOpenFirstMeld(meldPoints: Int): Boolean = meldPoints >= state.firstMeldPoints

    fun addRound(winnerId: String, rawPenaltyPoints: Map<String, Int>, isHandRomme: Boolean = false) {
        val factor = if (isHandRomme && state.doubleOnHandRomme) 2 else 1
        val adjusted = rawPenaltyPoints.mapValues { (playerId, pts) ->
            if (playerId == winnerId) 0 else pts * factor
        }
        val round = RommeRound(
            roundIndex = state.rounds.size + 1,
            penaltyPoints = adjusted,
            winnerId = winnerId,
            isHandRomme = isHandRomme,
        )
        history = history.push(state.copy(rounds = state.rounds + round))
    }

    fun playerScore(playerId: String): Int = state.rounds.sumOf { it.penaltyPoints[playerId] ?: 0 }

    fun scores(): Map<String, Int> = state.playerIds.associateWith { playerScore(it) }

    /** Lowest penalty score wins in Romme. */
    fun leaders(): List<String> = state.playerIds.sortedBy { playerScore(it) }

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
}

// ---------------------------------------------------------------------------
// Generic Scoreboard (round-by-round & quick entry)
// ---------------------------------------------------------------------------

data class GenericScoreState(
    val playerIds: List<String> = emptyList(),
    val rounds: List<List<Int>> = emptyList(),
    val playerTotals: Map<String, Int> = emptyMap(),
)

class GenericScoreEngine(
    initialState: GenericScoreState = GenericScoreState(),
    maxHistory: Int = UndoRedoStack.DEFAULT_MAX_HISTORY,
) {
    private var history: UndoRedoStack<GenericScoreState> = UndoRedoStack.of(initialState, maxHistory)

    val state: GenericScoreState get() = history.current
    val canUndo: Boolean get() = history.canUndo
    val canRedo: Boolean get() = history.canRedo

    fun initPlayers(playerIds: List<String>) {
        require(playerIds.isNotEmpty()) { "Generic scoreboard requires at least 1 player" }
        history = history.reset(
            GenericScoreState(
                playerIds = playerIds,
                rounds = listOf(List(playerIds.size) { 0 }),
                playerTotals = playerIds.associateWith { 0 },
            ),
        )
    }

    fun addRound(values: List<Int> = List(state.playerIds.size) { 0 }) {
        require(values.size == state.playerIds.size) { "Round values must match player count" }
        val nextRounds = state.rounds + listOf(values)
        history = history.push(state.copy(rounds = nextRounds, playerTotals = computeTotals(state.playerIds, nextRounds)))
    }

    fun removeRound(index: Int): Boolean {
        if (state.rounds.size <= 1 || index !in state.rounds.indices) return false
        val nextRounds = state.rounds.filterIndexed { i, _ -> i != index }
        history = history.push(state.copy(rounds = nextRounds, playerTotals = computeTotals(state.playerIds, nextRounds)))
        return true
    }

    fun updateScore(roundIndex: Int, playerIndex: Int, score: Int): Boolean {
        if (roundIndex !in state.rounds.indices || playerIndex !in state.playerIds.indices) return false
        val nextRounds = state.rounds.mapIndexed { rIdx, row ->
            if (rIdx == roundIndex) row.mapIndexed { pIdx, v -> if (pIdx == playerIndex) score else v } else row
        }
        history = history.push(state.copy(rounds = nextRounds, playerTotals = computeTotals(state.playerIds, nextRounds)))
        return true
    }

    /** Adds [delta] quickly as a new single-player-affected round entry. */
    fun quickAdd(playerId: String, delta: Int): Boolean {
        val playerIndex = state.playerIds.indexOf(playerId)
        if (playerIndex < 0) return false
        val row = List(state.playerIds.size) { idx -> if (idx == playerIndex) delta else 0 }
        addRound(row)
        return true
    }

    fun leaders(lowestWins: Boolean = false): List<String> = if (lowestWins) {
        state.playerIds.sortedBy { state.playerTotals[it] ?: 0 }
    } else {
        state.playerIds.sortedByDescending { state.playerTotals[it] ?: 0 }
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

    private fun computeTotals(playerIds: List<String>, rounds: List<List<Int>>): Map<String, Int> =
        playerIds.mapIndexed { index, id -> id to rounds.sumOf { it[index] } }.toMap()
}
