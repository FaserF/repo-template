// SPDX-License-Identifier: MIT
package de.faserf.wellbeing

import java.time.ZoneOffset
import java.time.ZonedDateTime
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WellbeingEngineTest {
    private val engine = WellbeingEngine(ZoneOffset.UTC)

    private fun utcMs(year: Int, month: Int, day: Int, hour: Int, minute: Int = 0): Long =
        ZonedDateTime.of(year, month, day, hour, minute, 0, 0, ZoneOffset.UTC).toInstant().toEpochMilli()

    @Test
    fun `default policy is completely opt-in and allows everything`() {
        val policy = WellbeingPolicy()
        assertFalse(policy.dailyLimitEnabled)
        assertFalse(policy.sessionLimitEnabled)
        assertFalse(policy.startDelayEnabled)
        assertFalse(policy.quietWindowsEnabled)
        assertFalse(policy.batchBreakerEnabled)
        assertFalse(policy.dopamineDimmingEnabled)
        assertFalse(policy.friction.commitmentLockEnabled)
        val decision = engine.evaluateEntry(policy, WellbeingUsageSnapshot(), utcMs(2026, 12, 25, 23, 30))
        assertTrue(decision is WellbeingGateDecision.Allowed)
    }

    @Test
    fun `daily limit, session cooldown and day rollover work deterministically`() {
        val policy = WellbeingPolicy(
            dailyLimitEnabled = true,
            dailyMaxMinutes = 2,
            dailyMaxItems = 5,
            sessionLimitEnabled = true,
            sessionMaxMinutes = 1,
            sessionMaxItems = 3,
            sessionCooldownSec = 60,
            friction = FrictionConfig(mathChainEnabled = true, mathSteps = 5),
        )
        val t0 = utcMs(2026, 12, 25, 18, 0)
        var usage = engine.rolloverDayIfNeeded(WellbeingUsageSnapshot(), t0)
        usage = engine.recordWatchTick(policy, usage, 65L, t0)
        assertTrue(usage.cooldownUntilMs > t0)

        val blockedCooldown = engine.evaluateEntry(policy, usage, t0 + 10_000L)
        assertTrue(blockedCooldown is WellbeingGateDecision.Blocked)
        assertEquals(BlockReason.COOLDOWN_ACTIVE, (blockedCooldown as WellbeingGateDecision.Blocked).reason)

        // Extension resets cooldown and increments bypass count.
        usage = engine.grantExtension(policy, usage, t0 + 15_000L)
        assertEquals(1, usage.bypassCountToday)
        assertTrue(engine.evaluateEntry(policy, usage, t0 + 20_000L) is WellbeingGateDecision.Allowed)

        // Rollover clears daily counters and bypass count.
        val nextDay = engine.rolloverDayIfNeeded(usage, utcMs(2026, 12, 26, 9, 0))
        assertEquals(0L, nextDay.watchedSecToday)
        assertEquals(0, nextDay.bypassCountToday)
    }

    @Test
    fun `overnight quiet window blocks late night and early morning`() {
        val policy = WellbeingPolicy(
            quietWindowsEnabled = true,
            quietWindows = listOf(
                QuietTimeWindow("bed", "Bedtime", 22 * 60, 8 * 60, setOf(1, 2, 3, 4, 5, 6, 7), true),
            ),
        )
        val late = engine.evaluateEntry(policy, WellbeingUsageSnapshot(), utcMs(2026, 12, 25, 23, 15))
        val early = engine.evaluateEntry(policy, WellbeingUsageSnapshot(), utcMs(2026, 12, 26, 7, 30))
        val noon = engine.evaluateEntry(policy, WellbeingUsageSnapshot(), utcMs(2026, 12, 26, 12, 0))
        assertTrue(late is WellbeingGateDecision.Blocked && late.reason == BlockReason.QUIET_WINDOW)
        assertTrue(early is WellbeingGateDecision.Blocked && early.reason == BlockReason.QUIET_WINDOW)
        assertTrue(noon is WellbeingGateDecision.Allowed)
    }

    @Test
    fun `start delay, micro break, batch breaker and dopamine grayscale curve`() {
        val policy = WellbeingPolicy(
            startDelayEnabled = true,
            startDelaySec = 15,
            microBreakEnabled = true,
            microBreakEveryItems = 3,
            microBreakDurationSec = 10,
            batchBreakerEnabled = true,
            batchSize = 5,
            dopamineDimmingEnabled = true,
            grayscaleAfterMinutes = 2,
            grayscaleRampMinutes = 4,
        )
        val t0 = utcMs(2026, 12, 25, 14, 0)
        assertEquals(WellbeingGateDecision.StartDelayRequired(15), engine.evaluateEntry(policy, WellbeingUsageSnapshot(), t0))
        assertTrue(engine.evaluateEntry(policy, WellbeingUsageSnapshot(), t0, startDelayCompleted = true) is WellbeingGateDecision.Allowed)

        val u3 = WellbeingUsageSnapshot(dayKey = "2026-12-25", sessionItemsWatched = 3, batchItemsWatched = 3)
        assertTrue(engine.evaluateItemTransition(policy, u3, t0) is WellbeingGateDecision.MicroBreakRequired)

        val u5 = WellbeingUsageSnapshot(dayKey = "2026-12-25", sessionItemsWatched = 5, batchItemsWatched = 5)
        assertTrue(engine.evaluateItemTransition(policy, u5, t0) is WellbeingGateDecision.BatchStopRequired)

        assertEquals(1f, engine.calculateDopamineSaturation(policy, 60L), 0.001f)
        assertEquals(0.5f, engine.calculateDopamineSaturation(policy, 240L), 0.001f)
        assertEquals(0f, engine.calculateDopamineSaturation(policy, 400L), 0.001f)
    }

    @Test
    fun `math chain resets on wrong answer and patience checkpoint resets when missed`() {
        val math = MathChainSession(totalSteps = 5, difficulty = MathDifficulty.EASY, resetOnWrongAnswer = true, random = Random(42))
        val firstAnswer = math.currentChallenge()!!.expectedAnswer
        val s1 = math.submitAnswer(firstAnswer)
        assertTrue(s1.correct && s1.currentStep == 1)

        val wrong = math.submitAnswer(math.currentChallenge()!!.expectedAnswer + 999)
        assertFalse(wrong.correct)
        assertTrue(wrong.resetTriggered)
        assertEquals(0, math.currentStep)

        val hold = PatienceHoldSession(durationSec = 60, checkpointCount = 2, checkpointWindowSec = 5, random = Random(7))
        var triggeredCheckpoint = false
        for (i in 0 until 55) {
            hold.tick(1)
            if (hold.isCheckpointActive) {
                triggeredCheckpoint = true
                // Miss the checkpoint window intentionally and stop when reset fires.
                val prevResets = hold.resetsCount
                while (hold.resetsCount == prevResets && !hold.isCompleted) {
                    hold.tick(1)
                }
                break
            }
        }
        assertTrue(triggeredCheckpoint)
        assertEquals(0, hold.elapsedSec)
        assertTrue(hold.resetsCount >= 1)
    }

    @Test
    fun `escalation ladder adds second challenge and increases difficulty`() {
        val cfg = FrictionConfig(mathChainEnabled = true, mathSteps = 5, mathDifficulty = MathDifficulty.MEDIUM, patienceHoldEnabled = false, patienceDurationSec = 60, escalateOnRepeatedBypass = true)
        val first = FrictionChallengeEngine.resolveEscalatedChallenges(cfg, bypassCountToday = 0)
        val second = FrictionChallengeEngine.resolveEscalatedChallenges(cfg, bypassCountToday = 1)
        val third = FrictionChallengeEngine.resolveEscalatedChallenges(cfg, bypassCountToday = 2)
        assertEquals(1, first.size)
        assertEquals(2, second.size)
        assertEquals(7, third.first().mathSteps)
        assertEquals(MathDifficulty.HARD, third.first().mathDifficulty)
        assertEquals(90, third[1].patienceDurationSec)
    }

    @Test
    fun `commitment lock applies tightening immediately and defers loosening`() {
        val strict = WellbeingPreset.STRICT.toPolicy()
        val tighter = strict.copy(dailyMaxMinutes = 5)
        val looser = strict.copy(dailyMaxMinutes = 30)
        val now = utcMs(2026, 12, 25, 16, 0)

        assertTrue(CommitmentLockEvaluator.evaluateChange(strict, tighter, now) is PolicyChangeResult.AppliedImmediately)
        val deferred = CommitmentLockEvaluator.evaluateChange(strict, looser, now)
        assertTrue(deferred is PolicyChangeResult.DeferredByCommitmentLock)
        val pending = (deferred as PolicyChangeResult.DeferredByCommitmentLock).pending
        assertEquals(now + 60 * 60_000L, pending.effectiveAtMs)

        val usage = WellbeingUsageSnapshot(pendingPolicyChange = pending)
        val (notYet, _) = CommitmentLockEvaluator.resolvePendingIfMature(strict, usage, now + 10_000L)
        assertEquals(10, notYet.dailyMaxMinutes)
        val (applied, clearedUsage) = CommitmentLockEvaluator.resolvePendingIfMature(strict, usage, pending.effectiveAtMs)
        assertEquals(30, applied.dailyMaxMinutes)
        assertEquals(null, clearedUsage.pendingPolicyChange)
    }

    @Test
    fun `json codec round-trips policy and usage snapshot`() {
        val policy = WellbeingPreset.STRICT.toPolicy()
        val encoded = WellbeingJsonCodec.encodePolicy(policy)
        assertEquals(policy, WellbeingJsonCodec.decodePolicy(encoded))

        val usage = WellbeingUsageSnapshot(
            dayKey = "2026-12-25",
            watchedSecToday = 123L,
            itemsWatchedToday = 4,
            sessionWatchedSec = 60L,
            sessionItemsWatched = 2,
            batchItemsWatched = 2,
            cooldownUntilMs = 999_999L,
            bypassCountToday = 1,
            bonusSecToday = 300L,
            bonusItemsToday = 5,
            pendingPolicyChange = PendingPolicyChange(WellbeingPreset.MINDFUL.toPolicy(), 100L, 200L),
        )
        assertEquals(usage, WellbeingJsonCodec.decodeUsage(WellbeingJsonCodec.encodeUsage(usage)))
    }
}
