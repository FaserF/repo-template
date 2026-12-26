package de.faserf.nexscore.digital

import kotlin.random.Random

/** Game phases for digital Kniffel (5-dice category game). */
enum class KniffelPhase {
    ROLLING,
    SCORING,
    FINISHED,
}

/** All 13 standard Kniffel scoring categories. */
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

/** Per-player scorecard for Kniffel. */
data class KniffelPlayerState(
    val scores: Map<KniffelCategory, Int> = emptyMap(),
    val bonusKniffels: Int = 0,
) {
    val upperSum: Int
        get() = KniffelCategory.entries.filter { it.isUpper }.sumOf { scores[it] ?: 0 }

    val upperBonus: Int get() = if (upperSum >= 63) 35 else 0

    val lowerSum: Int
        get() = KniffelCategory.entries.filterNot { it.isUpper }.sumOf { scores[it] ?: 0 }

    val totalScore: Int get() = upperSum + upperBonus + lowerSum + (bonusKniffels * 100)

    val isComplete: Boolean get() = scores.size == KniffelCategory.entries.size
}

/** Immutable snapshot of a Kniffel game. */
data class KniffelState(
    val playerOrder: List<String>,
    val playerStates: Map<String, KniffelPlayerState>,
    val currentPlayerIndex: Int = 0,
    val currentPlayerId: String,
    val dice: List<Int> = List(5) { 1 },
    val held: List<Boolean> = List(5) { false },
    val rollsLeft: Int = 3,
    val roundNumber: Int = 1,
    val phase: KniffelPhase = KniffelPhase.ROLLING,
)

/**
 * Digital Kniffel engine: 5 dice, max 3 rolls per turn, all 13 categories,
 * +35 upper bonus (>= 63), and +100 multi-Kniffel bonus.
 */
class KniffelDigitalEngine(
    private val random: Random = Random.Default,
) {
    fun initializeGame(playerIds: List<String>): KniffelState {
        require(playerIds.isNotEmpty()) { "Kniffel requires at least 1 player." }
        return KniffelState(
            playerOrder = playerIds,
            playerStates = playerIds.associateWith { KniffelPlayerState() },
            currentPlayerId = playerIds.first(),
        )
    }

    fun rollDice(state: KniffelState): KniffelState {
        require(state.phase != KniffelPhase.FINISHED) { "Game is already finished." }
        require(state.rollsLeft > 0) { "No rolls remaining this turn." }
        val newDice = List(5) { idx ->
            if (state.held[idx]) state.dice[idx] else random.nextInt(1, 7)
        }
        return state.copy(
            dice = newDice,
            rollsLeft = state.rollsLeft - 1,
            phase = KniffelPhase.SCORING,
        )
    }

    fun toggleHold(state: KniffelState, dieIndex: Int): KniffelState {
        require(dieIndex in 0..4) { "Die index must be 0..4." }
        require(state.rollsLeft in 1..2) { "Can only hold dice between rolls." }
        val newHeld = state.held.toMutableList().apply { this[dieIndex] = !this[dieIndex] }
        return state.copy(held = newHeld)
    }

    fun setHolds(state: KniffelState, holds: List<Boolean>): KniffelState {
        require(holds.size == 5) { "Holds mask must have 5 booleans." }
        require(state.rollsLeft in 1..2) { "Can only hold dice between rolls." }
        return state.copy(held = holds.toList())
    }

    fun availableCategories(state: KniffelState, playerId: String): List<KniffelCategory> {
        val used = state.playerStates[playerId]?.scores?.keys.orEmpty()
        return KniffelCategory.entries.filterNot { it in used }
    }

    fun scoreCategory(state: KniffelState, category: KniffelCategory): KniffelState {
        require(state.phase == KniffelPhase.SCORING) { "Roll at least once before scoring." }
        val pid = state.currentPlayerId
        val pState = state.playerStates[pid]!!
        require(category !in pState.scores) { "Category $category already filled." }

        val pts = calculateScore(state.dice, category)
        val extraKniffel = if (
            isKniffel(state.dice) &&
            (pState.scores[KniffelCategory.KNIFFEL] ?: 0) > 0
        ) {
            1
        } else {
            0
        }
        val updatedPlayer = pState.copy(
            scores = pState.scores + (category to pts),
            bonusKniffels = pState.bonusKniffels + extraKniffel,
        )
        val updatedStates = state.playerStates + (pid to updatedPlayer)

        val nextIdx = state.currentPlayerIndex + 1
        return if (nextIdx < state.playerOrder.size) {
            state.copy(
                playerStates = updatedStates,
                currentPlayerIndex = nextIdx,
                currentPlayerId = state.playerOrder[nextIdx],
                dice = List(5) { 1 },
                held = List(5) { false },
                rollsLeft = 3,
                phase = KniffelPhase.ROLLING,
            )
        } else if (state.roundNumber >= 13) {
            state.copy(
                playerStates = updatedStates,
                phase = KniffelPhase.FINISHED,
            )
        } else {
            state.copy(
                playerStates = updatedStates,
                roundNumber = state.roundNumber + 1,
                currentPlayerIndex = 0,
                currentPlayerId = state.playerOrder.first(),
                dice = List(5) { 1 },
                held = List(5) { false },
                rollsLeft = 3,
                phase = KniffelPhase.ROLLING,
            )
        }
    }

    fun calculateScore(dice: List<Int>, category: KniffelCategory): Int {
        require(dice.size == 5 && dice.all { it in 1..6 }) { "Invalid dice values: $dice" }
        val counts = dice.groupingBy { it }.eachCount()
        val sum = dice.sum()
        return when (category) {
            KniffelCategory.ONES -> dice.count { it == 1 } * 1
            KniffelCategory.TWOS -> dice.count { it == 2 } * 2
            KniffelCategory.THREES -> dice.count { it == 3 } * 3
            KniffelCategory.FOURS -> dice.count { it == 4 } * 4
            KniffelCategory.FIVES -> dice.count { it == 5 } * 5
            KniffelCategory.SIXES -> dice.count { it == 6 } * 6
            KniffelCategory.THREE_OF_A_KIND -> if (counts.values.any { it >= 3 }) sum else 0
            KniffelCategory.FOUR_OF_A_KIND -> if (counts.values.any { it >= 4 }) sum else 0
            KniffelCategory.FULL_HOUSE -> if (counts.values.contains(3) && counts.values.contains(2)) 25 else 0
            KniffelCategory.SMALL_STRAIGHT -> if (hasRun(dice, 4)) 30 else 0
            KniffelCategory.LARGE_STRAIGHT -> if (hasRun(dice, 5)) 40 else 0
            KniffelCategory.KNIFFEL -> if (isKniffel(dice)) 50 else 0
            KniffelCategory.CHANCE -> sum
        }
    }

    /** AI bot hold mask decision. Returns null if bot chooses to stop rolling and score now. */
    fun chooseBotHolds(
        state: KniffelState,
        difficulty: BotDifficulty = BotDifficulty.MEDIUM,
    ): List<Boolean>? {
        if (state.rollsLeft <= 0) return null
        if (isKniffel(state.dice)) return null

        val available = availableCategories(state, state.currentPlayerId)
        if (difficulty == BotDifficulty.EASY) {
            return if (random.nextBoolean()) List(5) { random.nextBoolean() } else null
        }

        // Keep completed high-value patterns immediately.
        if (hasRun(state.dice, 5) && KniffelCategory.LARGE_STRAIGHT in available) return null
        if (KniffelCategory.FULL_HOUSE in available &&
            state.dice.groupingBy { it }.eachCount().values.sorted() == listOf(2, 3)
        ) {
            return null
        }

        val counts = state.dice.groupingBy { it }.eachCount()
        val bestFace = counts.entries
            .sortedWith(compareByDescending<Map.Entry<Int, Int>> { it.value }.thenByDescending { it.key })
            .first().key
        val bestCount = counts[bestFace] ?: 0

        if (bestCount >= 2) {
            return state.dice.map { it == bestFace }
        }

        // Chase a straight if open.
        if (KniffelCategory.SMALL_STRAIGHT in available || KniffelCategory.LARGE_STRAIGHT in available) {
            val seen = mutableSetOf<Int>()
            return state.dice.map { d -> seen.add(d) && d in 2..5 }
        }
        return state.dice.map { it >= 5 }
    }

    /** AI bot category selector balancing immediate points and upper-bonus pursuit. */
    fun chooseBotCategory(
        state: KniffelState,
        difficulty: BotDifficulty = BotDifficulty.MEDIUM,
    ): KniffelCategory {
        val available = availableCategories(state, state.currentPlayerId)
        require(available.isNotEmpty()) { "No categories left for ${state.currentPlayerId}." }
        if (difficulty == BotDifficulty.EASY) {
            return available[random.nextInt(available.size)]
        }

        return available.maxBy { cat ->
            val raw = calculateScore(state.dice, cat)
            val weight = if (difficulty == BotDifficulty.HARD) {
                when {
                    cat == KniffelCategory.KNIFFEL && raw == 50 -> 200
                    cat == KniffelCategory.LARGE_STRAIGHT && raw == 40 -> 120
                    cat == KniffelCategory.SMALL_STRAIGHT && raw == 30 -> 80
                    cat == KniffelCategory.FULL_HOUSE && raw == 25 -> 70
                    cat.isUpper && raw >= (cat.ordinal + 1) * 3 -> raw + 25
                    cat == KniffelCategory.CHANCE && raw < 18 -> raw - 10
                    raw == 0 && cat == KniffelCategory.ONES -> -1
                    raw == 0 && cat == KniffelCategory.KNIFFEL -> -40
                    raw == 0 && cat.isUpper -> -(cat.ordinal + 1) * 3
                    else -> raw
                }
            } else {
                raw
            }
            weight
        }
    }

    private fun isKniffel(dice: List<Int>): Boolean = dice.all { it == dice.first() }

    private fun hasRun(dice: List<Int>, length: Int): Boolean {
        val sorted = dice.toSet().sorted()
        var streak = 1
        for (i in 1 until sorted.size) {
            streak = if (sorted[i] == sorted[i - 1] + 1) streak + 1 else 1
            if (streak >= length) return true
        }
        return false
    }
}
