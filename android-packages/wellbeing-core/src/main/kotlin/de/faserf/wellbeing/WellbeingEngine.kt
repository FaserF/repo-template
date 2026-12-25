// SPDX-License-Identifier: MIT
package de.faserf.wellbeing

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.math.max
import kotlin.math.min

/**
 * Pure, deterministic self-regulation evaluator supporting daily/session limits,
 * cooldowns, overnight quiet windows, start delays, micro-breaks, batch stops,
 * dopamine grayscale dimming, and escalated anti-bypass extensions.
 */
class WellbeingEngine(
    private val zoneId: ZoneId = ZoneId.systemDefault(),
) {
    fun currentDayKey(nowMs: Long): String =
        Instant.ofEpochMilli(nowMs).atZone(zoneId).toLocalDate().toString()

    fun rolloverDayIfNeeded(usage: WellbeingUsageSnapshot, nowMs: Long): WellbeingUsageSnapshot {
        val today = currentDayKey(nowMs)
        if (usage.dayKey == today) return usage
        return usage.copy(
            dayKey = today,
            watchedSecToday = 0L,
            itemsWatchedToday = 0,
            sessionWatchedSec = 0L,
            sessionItemsWatched = 0,
            batchItemsWatched = 0,
            cooldownUntilMs = if (usage.cooldownUntilMs > nowMs) usage.cooldownUntilMs else 0L,
            bypassCountToday = 0,
            bonusSecToday = 0L,
            bonusItemsToday = 0,
        )
    }

    fun startNewSession(usage: WellbeingUsageSnapshot, nowMs: Long): WellbeingUsageSnapshot {
        val rolled = rolloverDayIfNeeded(usage, nowMs)
        return rolled.copy(
            sessionWatchedSec = 0L,
            sessionItemsWatched = 0,
            batchItemsWatched = 0,
        )
    }

    fun evaluateEntry(
        policy: WellbeingPolicy,
        usage: WellbeingUsageSnapshot,
        nowMs: Long,
        startDelayCompleted: Boolean = false,
    ): WellbeingGateDecision {
        val current = rolloverDayIfNeeded(usage, nowMs)
        checkBlockers(policy, current, nowMs)?.let { return it }
        if (policy.startDelayEnabled && policy.startDelaySec > 0 && !startDelayCompleted) {
            return WellbeingGateDecision.StartDelayRequired(policy.startDelaySec.coerceIn(5, 60))
        }
        return allowedDecision(policy, current)
    }

    fun evaluateItemTransition(
        policy: WellbeingPolicy,
        usage: WellbeingUsageSnapshot,
        nowMs: Long,
    ): WellbeingGateDecision {
        val current = rolloverDayIfNeeded(usage, nowMs)
        checkBlockers(policy, current, nowMs)?.let { return it }
        if (policy.batchBreakerEnabled && policy.batchSize > 0 && current.batchItemsWatched >= policy.batchSize) {
            return WellbeingGateDecision.BatchStopRequired(batchSize = policy.batchSize)
        }
        if (
            policy.microBreakEnabled &&
            policy.microBreakEveryItems > 0 &&
            current.sessionItemsWatched > 0 &&
            current.sessionItemsWatched % policy.microBreakEveryItems == 0
        ) {
            return WellbeingGateDecision.MicroBreakRequired(
                seconds = policy.microBreakDurationSec.coerceIn(5, 120),
                itemsWatched = current.sessionItemsWatched,
            )
        }
        return allowedDecision(policy, current)
    }

    fun recordWatchTick(
        policy: WellbeingPolicy,
        usage: WellbeingUsageSnapshot,
        deltaSec: Long,
        nowMs: Long,
    ): WellbeingUsageSnapshot {
        val safeDelta = max(0L, deltaSec)
        val rolled = rolloverDayIfNeeded(usage, nowMs)
        val updated = rolled.copy(
            watchedSecToday = rolled.watchedSecToday + safeDelta,
            sessionWatchedSec = rolled.sessionWatchedSec + safeDelta,
        )
        return applySessionCooldownIfTriggered(policy, updated, nowMs)
    }

    fun recordItemCompleted(
        policy: WellbeingPolicy,
        usage: WellbeingUsageSnapshot,
        nowMs: Long,
    ): WellbeingUsageSnapshot {
        val rolled = rolloverDayIfNeeded(usage, nowMs)
        val updated = rolled.copy(
            itemsWatchedToday = rolled.itemsWatchedToday + 1,
            sessionItemsWatched = rolled.sessionItemsWatched + 1,
            batchItemsWatched = rolled.batchItemsWatched + 1,
        )
        return applySessionCooldownIfTriggered(policy, updated, nowMs)
    }

    fun resetBatchCounter(usage: WellbeingUsageSnapshot): WellbeingUsageSnapshot =
        usage.copy(batchItemsWatched = 0)

    fun grantExtension(
        policy: WellbeingPolicy,
        usage: WellbeingUsageSnapshot,
        nowMs: Long,
    ): WellbeingUsageSnapshot {
        val rolled = rolloverDayIfNeeded(usage, nowMs)
        val grantSec = max(1, policy.friction.extensionGrantMinutes) * 60L
        val grantItems = max(1, policy.friction.extensionGrantItems)
        return rolled.copy(
            cooldownUntilMs = 0L,
            sessionWatchedSec = 0L,
            sessionItemsWatched = 0,
            batchItemsWatched = 0,
            bypassCountToday = rolled.bypassCountToday + 1,
            bonusSecToday = rolled.bonusSecToday + grantSec,
            bonusItemsToday = rolled.bonusItemsToday + grantItems,
        )
    }

    fun calculateDopamineSaturation(
        policy: WellbeingPolicy,
        sessionWatchedSec: Long,
    ): Float {
        if (!policy.dopamineDimmingEnabled) return 1f
        val startSec = max(0, policy.grayscaleAfterMinutes) * 60f
        if (sessionWatchedSec <= startSec) return 1f
        val rampSec = max(1, policy.grayscaleRampMinutes) * 60f
        val progress = ((sessionWatchedSec - startSec) / rampSec).coerceIn(0f, 1f)
        return 1f - progress
    }

    fun activeQuietWindow(
        policy: WellbeingPolicy,
        nowMs: Long,
    ): QuietTimeWindow? {
        if (!policy.quietWindowsEnabled) return null
        val zdt = Instant.ofEpochMilli(nowMs).atZone(zoneId)
        val minute = zdt.hour * 60 + zdt.minute
        val dow = zdt.dayOfWeek.value // 1=Mon..7=Sun
        val prevDow = if (dow == 1) 7 else dow - 1
        return policy.quietWindows.firstOrNull { win ->
            if (!win.enabled) return@firstOrNull false
            val start = win.startMinuteOfDay.coerceIn(0, 1439)
            val end = win.endMinuteOfDay.coerceIn(0, 1439)
            if (start == end) {
                false
            } else if (start < end) {
                dow in win.daysOfWeek && minute in start until end
            } else {
                // Overnight window (e.g. 22:00..08:00): evening belongs to start day, morning to previous day.
                (dow in win.daysOfWeek && minute >= start) || (prevDow in win.daysOfWeek && minute < end)
            }
        }
    }

    fun endOfDayMs(nowMs: Long): Long {
        val tomorrow: LocalDate = Instant.ofEpochMilli(nowMs).atZone(zoneId).toLocalDate().plusDays(1)
        val startOfTomorrow: ZonedDateTime = tomorrow.atStartOfDay(zoneId)
        return startOfTomorrow.toInstant().toEpochMilli()
    }

    private fun checkBlockers(
        policy: WellbeingPolicy,
        current: WellbeingUsageSnapshot,
        nowMs: Long,
    ): WellbeingGateDecision.Blocked? {
        activeQuietWindow(policy, nowMs)?.let { win ->
            return WellbeingGateDecision.Blocked(
                reason = BlockReason.QUIET_WINDOW,
                requiredChallenges = FrictionChallengeEngine.resolveEscalatedChallenges(
                    policy.friction,
                    current.bypassCountToday,
                ),
                bypassCountToday = current.bypassCountToday,
                label = win.label,
            )
        }
        if (current.cooldownUntilMs > nowMs) {
            val remainingSec = (current.cooldownUntilMs - nowMs + 999L) / 1000L
            return WellbeingGateDecision.Blocked(
                reason = BlockReason.COOLDOWN_ACTIVE,
                cooldownRemainingSec = remainingSec,
                requiredChallenges = FrictionChallengeEngine.resolveEscalatedChallenges(
                    policy.friction,
                    current.bypassCountToday,
                ),
                bypassCountToday = current.bypassCountToday,
            )
        }
        if (policy.dailyLimitEnabled) {
            val maxDailySec = max(1, policy.dailyMaxMinutes) * 60L + current.bonusSecToday
            if (current.watchedSecToday >= maxDailySec) {
                return blockedWithChallenges(BlockReason.DAILY_TIME_LIMIT, policy, current)
            }
            val maxDailyItems = max(1, policy.dailyMaxItems) + current.bonusItemsToday
            if (current.itemsWatchedToday >= maxDailyItems) {
                return blockedWithChallenges(BlockReason.DAILY_ITEM_LIMIT, policy, current)
            }
        }
        if (policy.sessionLimitEnabled) {
            val maxSessionSec = max(1, policy.sessionMaxMinutes) * 60L
            if (current.sessionWatchedSec >= maxSessionSec) {
                return blockedWithChallenges(BlockReason.SESSION_TIME_LIMIT, policy, current)
            }
            if (current.sessionItemsWatched >= max(1, policy.sessionMaxItems)) {
                return blockedWithChallenges(BlockReason.SESSION_ITEM_LIMIT, policy, current)
            }
        }
        return null
    }

    private fun blockedWithChallenges(
        reason: BlockReason,
        policy: WellbeingPolicy,
        current: WellbeingUsageSnapshot,
    ): WellbeingGateDecision.Blocked = WellbeingGateDecision.Blocked(
        reason = reason,
        requiredChallenges = FrictionChallengeEngine.resolveEscalatedChallenges(
            policy.friction,
            current.bypassCountToday,
        ),
        bypassCountToday = current.bypassCountToday,
    )

    private fun applySessionCooldownIfTriggered(
        policy: WellbeingPolicy,
        updated: WellbeingUsageSnapshot,
        nowMs: Long,
    ): WellbeingUsageSnapshot {
        if (!policy.sessionLimitEnabled || updated.cooldownUntilMs > nowMs) return updated
        val hitTime = updated.sessionWatchedSec >= max(1, policy.sessionMaxMinutes) * 60L
        val hitItems = updated.sessionItemsWatched >= max(1, policy.sessionMaxItems)
        if (!hitTime && !hitItems) return updated
        val untilMs = if (policy.sessionCooldownSec == WellbeingPolicy.COOLDOWN_REST_OF_DAY) {
            endOfDayMs(nowMs)
        } else {
            nowMs + max(60, policy.sessionCooldownSec) * 1000L
        }
        return updated.copy(cooldownUntilMs = untilMs)
    }

    private fun allowedDecision(
        policy: WellbeingPolicy,
        current: WellbeingUsageSnapshot,
    ): WellbeingGateDecision.Allowed {
        val remDaily = if (policy.dailyLimitEnabled) {
            max(0L, (max(1, policy.dailyMaxMinutes) * 60L + current.bonusSecToday) - current.watchedSecToday)
        } else {
            null
        }
        val remSession = if (policy.sessionLimitEnabled) {
            max(0L, (max(1, policy.sessionMaxMinutes) * 60L) - current.sessionWatchedSec)
        } else {
            null
        }
        val sat = min(1f, max(0f, calculateDopamineSaturation(policy, current.sessionWatchedSec)))
        return WellbeingGateDecision.Allowed(
            dopamineSaturation = sat,
            remainingDailySec = remDaily,
            remainingSessionSec = remSession,
        )
    }
}
