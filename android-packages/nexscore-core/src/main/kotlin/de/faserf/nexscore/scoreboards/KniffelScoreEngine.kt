// SPDX-License-Identifier: MIT
package de.faserf.nexscore.scoreboards

import de.faserf.nexscore.core.UndoRedoStack

enum class KniffelCategory(val isUpper: Boolean) {
    ONES(true),
    TWOS(true),
    THREES(true),
    FOURS(true),
    FIVES(true),
    SIXES(true),
    THREE_OF_A_KIND(false),
    FOUR_OF_A_KIND(false),
    FULL_HOUSE(false),
    SMALL_STRAIGHT(false),
    LARGE_STRAIGHT(false),
    KNIFFEL(false),
    CHANCE(false),
}

data class KniffelPlayerSheet(
    val scores: Map<KniffelCategory, Int> = emptyMap(),
    val bonusKniffels: Int = 0,
) {
    val upperSectionSum: Int
        get() = KniffelCategory.entries
            .filter { it.isUpper }
            .sumOf { scores[it] ?: 0 }

    val upperSectionBonus: Int
        get() = if (upperSectionSum >= UPPER_BONUS_THRESHOLD) UPPER_BONUS_POINTS else 0

    val lowerSectionSum: Int
        get() = KniffelCategory.entries
            .filter { !it.isUpper }
            .sumOf { scores[it] ?: 0 } + (bonusKniffels * BONUS_KNIFFEL_POINTS)

    val totalScore: Int
        get() = upperSectionSum + upperSectionBonus + lowerSectionSum

    val isComplete: Boolean
        get() = scores.size == KniffelCategory.entries.size

    companion object {
        const val UPPER_BONUS_THRESHOLD = 63
        const val UPPER_BONUS_POINTS = 35
        const val BONUS_KNIFFEL_POINTS = 50
        const val FULL_HOUSE_POINTS = 25
        const val SMALL_STRAIGHT_POINTS = 30
        const val LARGE_STRAIGHT_POINTS = 40
        const val KNIFFEL_POINTS = 50
    }
}

data class KniffelGameState(
    val playerSheets: Map<String, KniffelPlayerSheet> = emptyMap(),
)

/**
 * Scoreboard engine for Kniffel (Yahtzee) with upper-section 35-point bonus at >= 63
 * and +50 multi-Kniffel bonus tracking.
 */
class KniffelScoreEngine(
    initialState: KniffelGameState = KniffelGameState(),
    maxHistory: Int = UndoRedoStack.DEFAULT_MAX_HISTORY,
) {
    private var history: UndoRedoStack<KniffelGameState> = UndoRedoStack.of(initialState, maxHistory)

    val state: KniffelGameState get() = history.current
    val canUndo: Boolean get() = history.canUndo
    val canRedo: Boolean get() = history.canRedo

    fun initPlayers(playerIds: List<String>) {
        require(playerIds.isNotEmpty()) { "Kniffel requires at least 1 player" }
        history = history.reset(
            KniffelGameState(playerSheets = playerIds.associateWith { KniffelPlayerSheet() }),
        )
    }

    fun recordScore(playerId: String, category: KniffelCategory, score: Int): Boolean {
        val sheet = state.playerSheets[playerId] ?: return false
        require(score >= 0) { "Score cannot be negative" }
        val updatedSheet = sheet.copy(scores = sheet.scores + (category to score))
        history = history.push(state.copy(playerSheets = state.playerSheets + (playerId to updatedSheet)))
        return true
    }

    fun clearCategory(playerId: String, category: KniffelCategory): Boolean {
        val sheet = state.playerSheets[playerId] ?: return false
        if (category !in sheet.scores) return false
        val updatedSheet = sheet.copy(scores = sheet.scores - category)
        history = history.push(state.copy(playerSheets = state.playerSheets + (playerId to updatedSheet)))
        return true
    }

    /**
     * Grants an additional +50 bonus Kniffel. Requires the base Kniffel slot
     * to already hold 50 points.
     */
    fun addBonusKniffel(playerId: String): Boolean {
        val sheet = state.playerSheets[playerId] ?: return false
        if ((sheet.scores[KniffelCategory.KNIFFEL] ?: 0) < KniffelPlayerSheet.KNIFFEL_POINTS) {
            return false
        }
        val updatedSheet = sheet.copy(bonusKniffels = sheet.bonusKniffels + 1)
        history = history.push(state.copy(playerSheets = state.playerSheets + (playerId to updatedSheet)))
        return true
    }

    fun scores(): Map<String, Int> = state.playerSheets.mapValues { it.value.totalScore }

    fun leaders(): List<String> {
        val currentScores = scores()
        if (currentScores.isEmpty()) return emptyList()
        val maxScore = currentScores.values.max()
        return currentScores.filterValues { it == maxScore }.keys.toList()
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
        val ids = state.playerSheets.keys.toList()
        history = history.reset(
            KniffelGameState(playerSheets = ids.associateWith { KniffelPlayerSheet() }),
        )
    }

    companion object {
        fun evaluateDice(dice: List<Int>, category: KniffelCategory): Int {
            require(dice.size == 5 && dice.all { it in 1..6 }) { "Expected 5 dice values in 1..6" }
            val counts = dice.groupingBy { it }.eachCount()
            val sum = dice.sum()
            val sortedUnique = dice.toSet().sorted()
            return when (category) {
                KniffelCategory.ONES -> dice.count { it == 1 } * 1
                KniffelCategory.TWOS -> dice.count { it == 2 } * 2
                KniffelCategory.THREES -> dice.count { it == 3 } * 3
                KniffelCategory.FOURS -> dice.count { it == 4 } * 4
                KniffelCategory.FIVES -> dice.count { it == 5 } * 5
                KniffelCategory.SIXES -> dice.count { it == 6 } * 6
                KniffelCategory.THREE_OF_A_KIND -> if (counts.values.any { it >= 3 }) sum else 0
                KniffelCategory.FOUR_OF_A_KIND -> if (counts.values.any { it >= 4 }) sum else 0
                KniffelCategory.FULL_HOUSE ->
                    if (counts.values.sorted() == listOf(2, 3)) KniffelPlayerSheet.FULL_HOUSE_POINTS else 0
                KniffelCategory.SMALL_STRAIGHT -> {
                    val hasSmall = listOf(listOf(1, 2, 3, 4), listOf(2, 3, 4, 5), listOf(3, 4, 5, 6))
                        .any { sortedUnique.containsAll(it) }
                    if (hasSmall) KniffelPlayerSheet.SMALL_STRAIGHT_POINTS else 0
                }
                KniffelCategory.LARGE_STRAIGHT ->
                    if (sortedUnique == listOf(1, 2, 3, 4, 5) || sortedUnique == listOf(2, 3, 4, 5, 6)) {
                        KniffelPlayerSheet.LARGE_STRAIGHT_POINTS
                    } else {
                        0
                    }
                KniffelCategory.KNIFFEL ->
                    if (counts.values.any { it == 5 }) KniffelPlayerSheet.KNIFFEL_POINTS else 0
                KniffelCategory.CHANCE -> sum
            }
        }
    }
}
