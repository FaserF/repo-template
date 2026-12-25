// SPDX-License-Identifier: MIT
package de.faserf.wellbeing

import kotlin.math.max
import kotlin.random.Random

/** Single arithmetic/logic step inside a [MathChainSession]. */
data class MathChallenge(
    val prompt: String,
    val expectedAnswer: Int,
)

/** Outcome of submitting one answer to [MathChainSession]. */
data class MathChainSubmission(
    val correct: Boolean,
    val resetTriggered: Boolean,
    val completed: Boolean,
    val currentStep: Int,
    val totalSteps: Int,
)

/**
 * Multi-step math/logic chain where a wrong answer can reset progress back to step 0
 * and regenerate fresh challenges to prevent brute-force bypassing.
 */
class MathChainSession(
    val totalSteps: Int,
    val difficulty: MathDifficulty,
    val resetOnWrongAnswer: Boolean = true,
    private val random: Random = Random.Default,
) {
    private val safeSteps = totalSteps.coerceIn(1, 20)
    private var challenges: MutableList<MathChallenge> = generateChain().toMutableList()
    var currentStep: Int = 0
        private set
    var failureCount: Int = 0
        private set
    val isCompleted: Boolean
        get() = currentStep >= safeSteps

    fun currentChallenge(): MathChallenge? =
        if (isCompleted) null else challenges[currentStep]

    fun submitAnswer(answer: Int): MathChainSubmission {
        if (isCompleted) {
            return MathChainSubmission(
                correct = true,
                resetTriggered = false,
                completed = true,
                currentStep = currentStep,
                totalSteps = safeSteps,
            )
        }
        val expected = challenges[currentStep].expectedAnswer
        return if (answer == expected) {
            currentStep += 1
            MathChainSubmission(
                correct = true,
                resetTriggered = false,
                completed = isCompleted,
                currentStep = currentStep,
                totalSteps = safeSteps,
            )
        } else {
            failureCount += 1
            val didReset = resetOnWrongAnswer && currentStep > 0
            if (resetOnWrongAnswer) {
                currentStep = 0
                challenges = generateChain().toMutableList()
            }
            MathChainSubmission(
                correct = false,
                resetTriggered = didReset || resetOnWrongAnswer,
                completed = false,
                currentStep = currentStep,
                totalSteps = safeSteps,
            )
        }
    }

    private fun generateChain(): List<MathChallenge> =
        List(safeSteps) { generateProblem(difficulty) }

    private fun generateProblem(diff: MathDifficulty): MathChallenge = when (diff) {
        MathDifficulty.EASY -> {
            val a = random.nextInt(12, 48)
            val b = random.nextInt(7, 29)
            if (random.nextBoolean()) {
                MathChallenge("$a + $b", a + b)
            } else {
                val hi = maxOf(a, b)
                val lo = minOf(a, b)
                MathChallenge("$hi - $lo", hi - lo)
            }
        }
        MathDifficulty.MEDIUM -> when (random.nextInt(3)) {
            0 -> {
                val a = random.nextInt(13, 29)
                val b = random.nextInt(3, 9)
                MathChallenge("$a × $b", a * b)
            }
            1 -> {
                val a = random.nextInt(25, 95)
                val b = random.nextInt(14, 68)
                val c = random.nextInt(5, 22)
                MathChallenge("$a + $b - $c", a + b - c)
            }
            else -> {
                val a = random.nextInt(4, 12)
                val b = random.nextInt(3, 9)
                val c = random.nextInt(10, 40)
                MathChallenge("($a × $b) + $c", a * b + c)
            }
        }
        MathDifficulty.HARD -> when (random.nextInt(3)) {
            0 -> {
                val a = random.nextInt(6, 15)
                val b = random.nextInt(4, 13)
                val c = random.nextInt(3, 8)
                MathChallenge("($a + $b) × $c", (a + b) * c)
            }
            1 -> {
                val a = random.nextInt(12, 26)
                val b = random.nextInt(6, 14)
                val c = random.nextInt(15, 45)
                MathChallenge("($a × $b) - $c", a * b - c)
            }
            else -> {
                val a = random.nextInt(100, 260)
                val b = random.nextInt(27, 89)
                val c = random.nextInt(11, 37)
                MathChallenge("$a - $b + $c", a - b + c)
            }
        }
    }
}

/**
 * Timed patience lock with randomized anti-idle tap checkpoints.
 * Missing a checkpoint or releasing early resets progress to 0 seconds.
 */
class PatienceHoldSession(
    val durationSec: Int,
    checkpointCount: Int = 3,
    val checkpointWindowSec: Int = 6,
    private val random: Random = Random.Default,
) {
    val safeDurationSec: Int = durationSec.coerceIn(10, 300)
    private val safeCheckpoints: Int = checkpointCount.coerceIn(0, 8)
    private var checkpointTriggersSec: List<Int> = generateCheckpoints()
    private var nextCheckpointIndex: Int = 0
    private var activeCheckpointDeadlineSec: Int? = null

    var elapsedSec: Int = 0
        private set
    var resetsCount: Int = 0
        private set

    val isCompleted: Boolean
        get() = elapsedSec >= safeDurationSec

    val isCheckpointActive: Boolean
        get() = activeCheckpointDeadlineSec != null

    val progressFraction: Float
        get() = (elapsedSec.toFloat() / safeDurationSec.toFloat()).coerceIn(0f, 1f)

    fun remainingSec(): Int = max(0, safeDurationSec - elapsedSec)

    fun checkpointRemainingSec(): Int =
        activeCheckpointDeadlineSec?.let { max(0, it - elapsedSec) } ?: 0

    /** Advances the session by [deltaSec] seconds while the user stays attentive. */
    fun tick(deltaSec: Int = 1): Boolean {
        if (isCompleted || deltaSec <= 0) return isCompleted
        elapsedSec = (elapsedSec + deltaSec).coerceAtMost(safeDurationSec)

        val deadline = activeCheckpointDeadlineSec
        if (deadline != null && elapsedSec > deadline) {
            reset()
            return false
        }

        if (deadline == null && nextCheckpointIndex < checkpointTriggersSec.size) {
            val trigger = checkpointTriggersSec[nextCheckpointIndex]
            if (elapsedSec >= trigger && elapsedSec < safeDurationSec) {
                activeCheckpointDeadlineSec = (trigger + checkpointWindowSec).coerceAtMost(safeDurationSec)
            }
        }
        return isCompleted
    }

    /** Confirms the currently active anti-idle checkpoint. */
    fun acknowledgeCheckpoint(): Boolean {
        if (activeCheckpointDeadlineSec == null) return false
        activeCheckpointDeadlineSec = null
        nextCheckpointIndex += 1
        return true
    }

    /** Resets progress back to zero (e.g. hold released, app backgrounded, or checkpoint missed). */
    fun reset() {
        elapsedSec = 0
        nextCheckpointIndex = 0
        activeCheckpointDeadlineSec = null
        resetsCount += 1
        checkpointTriggersSec = generateCheckpoints()
    }

    private fun generateCheckpoints(): List<Int> {
        if (safeCheckpoints == 0 || safeDurationSec < 20) return emptyList()
        val usableStart = (safeDurationSec * 0.15f).toInt().coerceAtLeast(4)
        val usableEnd = (safeDurationSec * 0.88f).toInt().coerceAtMost(safeDurationSec - checkpointWindowSec - 2)
        if (usableEnd <= usableStart) return emptyList()
        val span = (usableEnd - usableStart).toFloat() / safeCheckpoints
        return List(safeCheckpoints) { idx ->
            val segStart = usableStart + (idx * span).toInt()
            val segEnd = (usableStart + ((idx + 1) * span).toInt()).coerceAtLeast(segStart + 1)
            random.nextInt(segStart, segEnd)
        }
    }
}

/** Resolves the required challenge chain including optional repeated-bypass escalation. */
object FrictionChallengeEngine {
    fun resolveEscalatedChallenges(
        config: FrictionConfig,
        bypassCountToday: Int,
    ): List<FrictionChallengeSpec> {
        val result = mutableListOf<FrictionChallengeSpec>()
        val count = max(0, bypassCountToday)
        val useMath = config.mathChainEnabled || (config.escalateOnRepeatedBypass && count >= 1 && config.patienceHoldEnabled)
        val usePatience = config.patienceHoldEnabled || (config.escalateOnRepeatedBypass && count >= 1 && config.mathChainEnabled)

        if (useMath) {
            val extraSteps = if (config.escalateOnRepeatedBypass && count >= 2) (count - 1) * 2 else 0
            val diff = if (config.escalateOnRepeatedBypass && count >= 2) {
                MathDifficulty.HARD
            } else {
                config.mathDifficulty
            }
            result += FrictionChallengeSpec(
                type = FrictionChallengeType.MATH_CHAIN,
                mathSteps = (config.mathSteps + extraSteps).coerceIn(3, 15),
                mathDifficulty = diff,
                resetOnWrongAnswer = config.resetOnWrongAnswer,
            )
        }
        if (usePatience) {
            val extraSec = if (config.escalateOnRepeatedBypass && count >= 2) (count - 1) * 30 else 0
            result += FrictionChallengeSpec(
                type = FrictionChallengeType.PATIENCE_HOLD,
                patienceDurationSec = (config.patienceDurationSec + extraSec).coerceIn(30, 180),
                antiIdleCheckpoints = config.antiIdleCheckpoints.coerceIn(1, 6),
            )
        }
        return result
    }
}
