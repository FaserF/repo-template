// SPDX-License-Identifier: MIT
package de.faserf.wellbeing

import kotlin.math.max

/** Decision returned when a user tries to modify [WellbeingPolicy]. */
sealed interface PolicyChangeResult {
    data class AppliedImmediately(val policy: WellbeingPolicy) : PolicyChangeResult
    data class DeferredByCommitmentLock(val pending: PendingPolicyChange) : PolicyChangeResult
}

/**
 * Enforces Commitment-Lock semantics:
 * - Making rules stricter applies immediately.
 * - Weakening or disabling rules while [FrictionConfig.commitmentLockEnabled] is active
 *   creates a [PendingPolicyChange] that only matures after the cooldown window.
 */
object CommitmentLockEvaluator {
    fun isLoosening(current: WellbeingPolicy, proposed: WellbeingPolicy): Boolean {
        if (current.dailyLimitEnabled && !proposed.dailyLimitEnabled) return true
        if (current.dailyLimitEnabled && proposed.dailyLimitEnabled) {
            if (proposed.dailyMaxMinutes > current.dailyMaxMinutes) return true
            if (proposed.dailyMaxItems > current.dailyMaxItems) return true
        }
        if (current.sessionLimitEnabled && !proposed.sessionLimitEnabled) return true
        if (current.sessionLimitEnabled && proposed.sessionLimitEnabled) {
            if (proposed.sessionMaxMinutes > current.sessionMaxMinutes) return true
            if (proposed.sessionMaxItems > current.sessionMaxItems) return true
            if (isCooldownShorter(current.sessionCooldownSec, proposed.sessionCooldownSec)) return true
        }
        if (current.startDelayEnabled && !proposed.startDelayEnabled) return true
        if (current.startDelayEnabled && proposed.startDelayEnabled && proposed.startDelaySec < current.startDelaySec) return true

        if (current.microBreakEnabled && !proposed.microBreakEnabled) return true
        if (current.microBreakEnabled && proposed.microBreakEnabled) {
            if (proposed.microBreakEveryItems > current.microBreakEveryItems) return true
            if (proposed.microBreakDurationSec < current.microBreakDurationSec) return true
        }
        if (current.quietWindowsEnabled && !proposed.quietWindowsEnabled) return true
        if (current.quietWindowsEnabled && proposed.quietWindowsEnabled) {
            val activeCurrent = current.quietWindows.filter { it.enabled }.associateBy { it.id }
            val activeProposed = proposed.quietWindows.filter { it.enabled }.associateBy { it.id }
            for ((id, curWin) in activeCurrent) {
                val nextWin = activeProposed[id] ?: return true
                if (!curWin.daysOfWeek.all { it in nextWin.daysOfWeek }) return true
                if (windowDurationMinutes(nextWin) < windowDurationMinutes(curWin)) return true
            }
        }
        if (current.batchBreakerEnabled && !proposed.batchBreakerEnabled) return true
        if (current.batchBreakerEnabled && proposed.batchBreakerEnabled && proposed.batchSize > current.batchSize) return true
        if (current.disableAutoLoop && !proposed.disableAutoLoop) return true
        if (current.disableAutoAdvance && !proposed.disableAutoAdvance) return true

        if (current.dopamineDimmingEnabled && !proposed.dopamineDimmingEnabled) return true
        if (current.dopamineDimmingEnabled && proposed.dopamineDimmingEnabled &&
            proposed.grayscaleAfterMinutes > current.grayscaleAfterMinutes
        ) {
            return true
        }
        if (current.hideLikeAndViewCounts && !proposed.hideLikeAndViewCounts) return true
        if (current.hideComments && !proposed.hideComments) return true

        return isFrictionLoosening(current.friction, proposed.friction)
    }

    fun evaluateChange(
        current: WellbeingPolicy,
        proposed: WellbeingPolicy,
        nowMs: Long,
    ): PolicyChangeResult {
        if (!current.friction.commitmentLockEnabled || !isLoosening(current, proposed)) {
            return PolicyChangeResult.AppliedImmediately(proposed)
        }
        val cooldownMs = max(1, current.friction.commitmentCooldownMinutes) * 60_000L
        return PolicyChangeResult.DeferredByCommitmentLock(
            PendingPolicyChange(
                proposedPolicy = proposed,
                requestedAtMs = nowMs,
                effectiveAtMs = nowMs + cooldownMs,
            ),
        )
    }

    /** Applies a pending policy change once its cooldown expires. */
    fun resolvePendingIfMature(
        currentPolicy: WellbeingPolicy,
        usage: WellbeingUsageSnapshot,
        nowMs: Long,
    ): Pair<WellbeingPolicy, WellbeingUsageSnapshot> {
        val pending = usage.pendingPolicyChange ?: return currentPolicy to usage
        if (nowMs < pending.effectiveAtMs) return currentPolicy to usage
        return pending.proposedPolicy to usage.copy(pendingPolicyChange = null)
    }

    private fun isFrictionLoosening(cur: FrictionConfig, next: FrictionConfig): Boolean {
        if (cur.mathChainEnabled && !next.mathChainEnabled) return true
        if (cur.mathChainEnabled && next.mathChainEnabled) {
            if (next.mathSteps < cur.mathSteps) return true
            if (next.mathDifficulty.ordinal < cur.mathDifficulty.ordinal) return true
            if (cur.resetOnWrongAnswer && !next.resetOnWrongAnswer) return true
        }
        if (cur.patienceHoldEnabled && !next.patienceHoldEnabled) return true
        if (cur.patienceHoldEnabled && next.patienceHoldEnabled) {
            if (next.patienceDurationSec < cur.patienceDurationSec) return true
            if (next.antiIdleCheckpoints < cur.antiIdleCheckpoints) return true
        }
        if (cur.escalateOnRepeatedBypass && !next.escalateOnRepeatedBypass) return true
        if (next.extensionGrantMinutes > cur.extensionGrantMinutes) return true
        if (next.extensionGrantItems > cur.extensionGrantItems) return true
        if (cur.commitmentLockEnabled && !next.commitmentLockEnabled) return true
        if (cur.commitmentLockEnabled && next.commitmentLockEnabled &&
            next.commitmentCooldownMinutes < cur.commitmentCooldownMinutes
        ) {
            return true
        }
        return false
    }

    private fun isCooldownShorter(currentSec: Int, proposedSec: Int): Boolean {
        if (currentSec == WellbeingPolicy.COOLDOWN_REST_OF_DAY) {
            return proposedSec != WellbeingPolicy.COOLDOWN_REST_OF_DAY
        }
        if (proposedSec == WellbeingPolicy.COOLDOWN_REST_OF_DAY) return false
        return proposedSec < currentSec
    }

    private fun windowDurationMinutes(w: QuietTimeWindow): Int {
        val s = w.startMinuteOfDay.coerceIn(0, 1439)
        val e = w.endMinuteOfDay.coerceIn(0, 1439)
        return when {
            s == e -> 0
            s < e -> e - s
            else -> (1440 - s) + e
        }
    }
}
