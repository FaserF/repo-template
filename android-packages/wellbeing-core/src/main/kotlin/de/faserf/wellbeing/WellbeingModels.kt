// SPDX-License-Identifier: MIT
package de.faserf.wellbeing

/** Difficulty level for multi-step math friction chains. */
enum class MathDifficulty {
    EASY,
    MEDIUM,
    HARD,
}

/** Supported anti-bypass friction challenges. */
enum class FrictionChallengeType {
    MATH_CHAIN,
    PATIENCE_HOLD,
}

/** Reason why the wellbeing gate is currently blocking playback. */
enum class BlockReason {
    QUIET_WINDOW,
    DAILY_TIME_LIMIT,
    DAILY_ITEM_LIMIT,
    SESSION_TIME_LIMIT,
    SESSION_ITEM_LIMIT,
    COOLDOWN_ACTIVE,
}

/** One-tap preset profiles; [OFF] keeps every regulation strictly opt-in. */
enum class WellbeingPreset {
    OFF,
    MINDFUL,
    STRICT;

    fun toPolicy(): WellbeingPolicy = when (this) {
        OFF -> WellbeingPolicy()
        MINDFUL -> WellbeingPolicy(
            dailyLimitEnabled = true,
            dailyMaxMinutes = 20,
            dailyMaxItems = 35,
            sessionLimitEnabled = true,
            sessionMaxMinutes = 10,
            sessionMaxItems = 15,
            sessionCooldownSec = 300,
            startDelayEnabled = true,
            startDelaySec = 10,
            microBreakEnabled = true,
            microBreakEveryItems = 8,
            microBreakDurationSec = 10,
            batchBreakerEnabled = true,
            batchSize = 10,
            dopamineDimmingEnabled = true,
            grayscaleAfterMinutes = 25,
            grayscaleRampMinutes = 10,
            friction = FrictionConfig(
                mathChainEnabled = true,
                mathSteps = 5,
                mathDifficulty = MathDifficulty.MEDIUM,
                resetOnWrongAnswer = true,
                patienceHoldEnabled = false,
                patienceDurationSec = 60,
                antiIdleCheckpoints = 3,
                escalateOnRepeatedBypass = true,
                extensionGrantMinutes = 5,
                extensionGrantItems = 5,
                commitmentLockEnabled = false,
                commitmentCooldownMinutes = 15,
            ),
        )
        STRICT -> WellbeingPolicy(
            dailyLimitEnabled = true,
            dailyMaxMinutes = 10,
            dailyMaxItems = 20,
            sessionLimitEnabled = true,
            sessionMaxMinutes = 5,
            sessionMaxItems = 10,
            sessionCooldownSec = 900,
            startDelayEnabled = true,
            startDelaySec = 20,
            microBreakEnabled = true,
            microBreakEveryItems = 5,
            microBreakDurationSec = 15,
            quietWindowsEnabled = true,
            quietWindows = listOf(
                QuietTimeWindow(
                    id = "bedtime",
                    label = "Bedtime",
                    startMinuteOfDay = 22 * 60,
                    endMinuteOfDay = 8 * 60,
                    daysOfWeek = setOf(1, 2, 3, 4, 5, 6, 7),
                    enabled = true,
                ),
            ),
            batchBreakerEnabled = true,
            batchSize = 10,
            disableAutoLoop = true,
            disableAutoAdvance = true,
            dopamineDimmingEnabled = true,
            grayscaleAfterMinutes = 20,
            grayscaleRampMinutes = 8,
            hideLikeAndViewCounts = true,
            hideComments = true,
            friction = FrictionConfig(
                mathChainEnabled = true,
                mathSteps = 7,
                mathDifficulty = MathDifficulty.HARD,
                resetOnWrongAnswer = true,
                patienceHoldEnabled = true,
                patienceDurationSec = 90,
                antiIdleCheckpoints = 4,
                escalateOnRepeatedBypass = true,
                extensionGrantMinutes = 3,
                extensionGrantItems = 4,
                commitmentLockEnabled = true,
                commitmentCooldownMinutes = 60,
            ),
        )
    }
}

/** Recurring quiet/bedtime window supporting overnight ranges (e.g. 22:00 -> 08:00). */
data class QuietTimeWindow(
    val id: String,
    val label: String,
    val startMinuteOfDay: Int,
    val endMinuteOfDay: Int,
    /** ISO-8601 day numbers: 1 = Monday .. 7 = Sunday. */
    val daysOfWeek: Set<Int> = setOf(1, 2, 3, 4, 5, 6, 7),
    val enabled: Boolean = true,
)

/** Anti-bypass friction configuration. */
data class FrictionConfig(
    val mathChainEnabled: Boolean = false,
    val mathSteps: Int = 5,
    val mathDifficulty: MathDifficulty = MathDifficulty.MEDIUM,
    val resetOnWrongAnswer: Boolean = true,
    val patienceHoldEnabled: Boolean = false,
    val patienceDurationSec: Int = 60,
    val antiIdleCheckpoints: Int = 3,
    val escalateOnRepeatedBypass: Boolean = true,
    val extensionGrantMinutes: Int = 5,
    val extensionGrantItems: Int = 5,
    val commitmentLockEnabled: Boolean = false,
    val commitmentCooldownMinutes: Int = 60,
)

/** Complete opt-in self-regulation policy. All flags default to disabled. */
data class WellbeingPolicy(
    val dailyLimitEnabled: Boolean = false,
    val dailyMaxMinutes: Int = 20,
    val dailyMaxItems: Int = 30,
    val sessionLimitEnabled: Boolean = false,
    val sessionMaxMinutes: Int = 10,
    val sessionMaxItems: Int = 15,
    /** Cooldown in seconds; use [COOLDOWN_REST_OF_DAY] (-1) to lock until midnight. */
    val sessionCooldownSec: Int = 300,
    val startDelayEnabled: Boolean = false,
    val startDelaySec: Int = 15,
    val microBreakEnabled: Boolean = false,
    val microBreakEveryItems: Int = 5,
    val microBreakDurationSec: Int = 10,
    val quietWindowsEnabled: Boolean = false,
    val quietWindows: List<QuietTimeWindow> = emptyList(),
    val batchBreakerEnabled: Boolean = false,
    val batchSize: Int = 10,
    val disableAutoLoop: Boolean = false,
    val disableAutoAdvance: Boolean = false,
    val dopamineDimmingEnabled: Boolean = false,
    val grayscaleAfterMinutes: Int = 25,
    val grayscaleRampMinutes: Int = 10,
    val hideLikeAndViewCounts: Boolean = false,
    val hideComments: Boolean = false,
    val friction: FrictionConfig = FrictionConfig(),
) {
    companion object {
        const val COOLDOWN_REST_OF_DAY = -1
    }
}

/** Deferred policy change queued when [FrictionConfig.commitmentLockEnabled] blocks loosening. */
data class PendingPolicyChange(
    val proposedPolicy: WellbeingPolicy,
    val requestedAtMs: Long,
    val effectiveAtMs: Long,
)

/** Persistent per-device usage counters and active locks. */
data class WellbeingUsageSnapshot(
    val dayKey: String = "",
    val watchedSecToday: Long = 0L,
    val itemsWatchedToday: Int = 0,
    val sessionWatchedSec: Long = 0L,
    val sessionItemsWatched: Int = 0,
    val batchItemsWatched: Int = 0,
    val cooldownUntilMs: Long = 0L,
    val bypassCountToday: Int = 0,
    val bonusSecToday: Long = 0L,
    val bonusItemsToday: Int = 0,
    val pendingPolicyChange: PendingPolicyChange? = null,
)

/** Concrete challenge descriptor resolved after escalation. */
data class FrictionChallengeSpec(
    val type: FrictionChallengeType,
    val mathSteps: Int = 0,
    val mathDifficulty: MathDifficulty = MathDifficulty.MEDIUM,
    val resetOnWrongAnswer: Boolean = true,
    val patienceDurationSec: Int = 0,
    val antiIdleCheckpoints: Int = 0,
)

/** Result of evaluating whether playback is allowed right now. */
sealed interface WellbeingGateDecision {
    data class Allowed(
        val dopamineSaturation: Float = 1f,
        val remainingDailySec: Long? = null,
        val remainingSessionSec: Long? = null,
    ) : WellbeingGateDecision

    data class StartDelayRequired(
        val seconds: Int,
    ) : WellbeingGateDecision

    data class MicroBreakRequired(
        val seconds: Int,
        val itemsWatched: Int,
    ) : WellbeingGateDecision

    data class BatchStopRequired(
        val batchSize: Int,
    ) : WellbeingGateDecision

    data class Blocked(
        val reason: BlockReason,
        val cooldownRemainingSec: Long? = null,
        val requiredChallenges: List<FrictionChallengeSpec> = emptyList(),
        val bypassCountToday: Int = 0,
        val label: String = "",
    ) : WellbeingGateDecision
}
