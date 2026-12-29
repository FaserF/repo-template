// SPDX-License-Identifier: MIT
package de.faserf.notify.focus

import java.time.DateTimeException
import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/**
 * Pure deterministic cross-platform Focus / DND schedule engine mirroring
 * the Hermes Hub `dnd_engine.py` rules with wind-down, Calm Home mindful pause,
 * scheduled summary bundling, repeat-urgency breakthrough, and LWW reconciliation.
 */
object FocusDndEngine {
    private val HHMM_REGEX = Regex("""^([01]\d|2[0-3]):([0-5]\d)$""")
    private const val MAX_HIGHLIGHTS = 5

    private data class EveningWindow(val start: LocalTime, val end: LocalTime, val reason: String)

    fun evaluate(
        config: FocusDndConfig,
        override: FocusDndOverride? = null,
        nowUtc: Instant = Instant.now(),
        deviceId: String? = null,
        haHolidays: Set<LocalDate> = emptySet(),
        seq: Long = 0L,
    ): FocusDndStatus {
        val zone = resolveZone(config.timezone)
        val localNow = nowUtc.atZone(zone)
        val today = localNow.toLocalDate()
        val yesterday = today.minusDays(1)
        val tomorrow = today.plusDays(1)
        val localTime = localNow.toLocalTime()
        val nowMs = nowUtc.toEpochMilli()

        val effectiveHa = if (config.useHaHolidays) haHolidays else emptySet()
        val (holToday, holNameToday) = GermanHolidayCalendar.isHolidayHybrid(today, config.holidayRegion, effectiveHa)
        val (holTomorrow, holNameTomorrow) = GermanHolidayCalendar.isHolidayHybrid(tomorrow, config.holidayRegion, effectiveHa)

        val yWin = eveningWindow(yesterday, config, effectiveHa)
        val tWin = eveningWindow(today, config, effectiveHa)

        val (scheduleActive, scheduleReason) = when {
            yWin.start.isAfter(yWin.end) && localTime.isBefore(yWin.end) -> true to yWin.reason
            tWin.start.isAfter(tWin.end) && !localTime.isBefore(tWin.start) -> true to tWin.reason
            tWin.start.isBefore(tWin.end) && !localTime.isBefore(tWin.start) && localTime.isBefore(tWin.end) -> true to tWin.reason
            else -> false to "outside_schedule"
        }

        val (nextTransition, nextStart) = computeNextBoundaries(localNow, config, effectiveHa)
        val nextInstant = nextTransition.toInstant()
        val nextIso = DateTimeFormatter.ISO_INSTANT.format(nextInstant)

        val activeOverride = override?.takeIf { ov ->
            (ov.mode == "force_on" || ov.mode == "force_off") &&
                (ov.expiresAtMs == null || ov.expiresAtMs > nowMs)
        }

        val optedOut = !deviceId.isNullOrBlank() && deviceId in config.optedOutDevices
        val (active, reason) = when {
            !config.enabled -> false to "disabled"
            optedOut -> false to "device_opt_out"
            activeOverride != null && activeOverride.mode == "force_on" ->
                true to activeOverride.reason.ifBlank { "manual_on" }
            activeOverride != null ->
                false to activeOverride.reason.ifBlank { "manual_pause" }
            else -> scheduleActive to scheduleReason
        }

        val minutesUntilStart = if (config.enabled && !optedOut && !active && nextStart != null) {
            val seconds = Duration.between(localNow, nextStart).seconds
            if (seconds > 0L) ((seconds + 59L) / 60L).toInt() else null
        } else {
            null
        }
        val inWindDown = !active && config.enabled && !optedOut &&
            config.windDownMinutes > 0 &&
            minutesUntilStart != null &&
            minutesUntilStart in 1..config.windDownMinutes

        val resolvedMode = when {
            !active -> FocusMode.OFF
            activeOverride?.focusMode != null && activeOverride.focusMode != FocusMode.OFF -> activeOverride.focusMode
            else -> config.defaultFocusMode
        }

        return FocusDndStatus(
            enabled = config.enabled,
            active = active,
            scheduleActive = scheduleActive,
            focusMode = resolvedMode,
            inWindDown = inWindDown,
            minutesUntilStart = minutesUntilStart,
            reason = reason,
            deviceOptedOut = optedOut,
            override = activeOverride,
            sourceDeviceName = activeOverride?.originDeviceName.orEmpty(),
            nextTransitionAtIso = nextIso,
            nextTransitionEpochMs = nextInstant.toEpochMilli(),
            holidayToday = holToday,
            holidayNameToday = holNameToday,
            holidayTomorrow = holTomorrow,
            holidayNameTomorrow = holNameTomorrow,
            calmHomeActive = active && config.calmHomeEnabled,
            visualCalmActive = (active || inWindDown) && config.visualCalmTintEnabled,
            seq = seq,
        )
    }

    /** Returns true when an incoming remote revision beats the local revision by monotonic (seq, updatedAtMs). */
    fun reconcileRemote(
        localSeq: Long,
        localUpdatedMs: Long,
        remoteSeq: Long,
        remoteUpdatedMs: Long,
    ): Boolean = remoteSeq > localSeq || (remoteSeq == localSeq && remoteUpdatedMs > localUpdatedMs)

    /** Returns true if a notification bypasses active Focus / DND. */
    fun shouldBypass(category: String, priority: Int, config: FocusDndConfig): Boolean {
        val normCategory = category.trim().lowercase()
        val bypassSet = config.bypassCategories.map { it.trim().lowercase() }.toSet()
        return priority >= config.bypassMinPriority || normCategory in bypassSet
    }

    /** Evaluates whether Calm Home should display a mindful pause before opening [targetId]. */
    fun evaluateMindfulPause(
        targetId: String,
        status: FocusDndStatus,
        config: FocusDndConfig,
        nowMs: Long,
        lastPassExpiryMs: Long,
    ): MindfulPauseDecision {
        if (!status.calmHomeActive || config.mindfulPauseSeconds <= 0) {
            return MindfulPauseDecision(shouldPause = false, pauseSeconds = 0, cooldownRemainingSec = 0, targetId = targetId)
        }
        if (lastPassExpiryMs > nowMs) {
            val remainingSec = ((lastPassExpiryMs - nowMs + 999L) / 1_000L).toInt()
            return MindfulPauseDecision(shouldPause = false, pauseSeconds = 0, cooldownRemainingSec = remainingSec, targetId = targetId)
        }
        return MindfulPauseDecision(
            shouldPause = true,
            pauseSeconds = config.mindfulPauseSeconds,
            cooldownRemainingSec = 0,
            targetId = targetId,
        )
    }

    /** Returns a delivery slot key like `"2026-12-29@20:00"` when a configured summary slot is due. */
    fun isScheduledSummaryDue(
        times: List<String>,
        lastDeliveredKey: String?,
        localNow: ZonedDateTime,
    ): String? {
        val datePrefix = localNow.toLocalDate().toString()
        for (raw in times) {
            val match = HHMM_REGEX.matchEntire(raw.trim()) ?: continue
            val hour = match.groupValues[1].toInt()
            val minute = match.groupValues[2].toInt()
            if (localNow.hour == hour && localNow.minute == minute) {
                val slot = "%02d:%02d".format(hour, minute)
                val key = "$datePrefix@$slot"
                return if (key == lastDeliveredKey) null else key
            }
        }
        return null
    }

    /** Aggregates queued notifications into a concise scheduled summary digest. */
    fun buildScheduledSummaryBundle(
        items: List<ScheduledSummaryItem>,
        slotLabel: String,
        german: Boolean = false,
    ): ScheduledSummaryBundle {
        val counts = linkedMapOf<String, Int>()
        for (item in items) {
            val cat = item.category.trim().lowercase().ifEmpty { "general" }
            counts[cat] = (counts[cat] ?: 0) + 1
        }
        val highlights = items
            .sortedWith(compareByDescending<ScheduledSummaryItem> { it.priority }.thenByDescending { it.timestampMs })
            .take(MAX_HIGHLIGHTS)
        val total = items.size
        val headline = when {
            total == 0 -> if (german) "Keine Meldungen seit dem letzten Digest" else "No notifications since the last summary"
            german -> "$total Meldungen in der Übersicht ($slotLabel)"
            else -> "$total notifications in your $slotLabel summary"
        }
        return ScheduledSummaryBundle(slotLabel, total, counts, highlights, headline)
    }

    private fun eveningWindow(eveningDate: LocalDate, config: FocusDndConfig, haHolidays: Set<LocalDate>): EveningWindow {
        val (isHolidayNext, _) = GermanHolidayCalendar.isHolidayHybrid(eveningDate.plusDays(1), config.holidayRegion, haHolidays)
        val isWeekendEve = eveningDate.dayOfWeek == DayOfWeek.FRIDAY || eveningDate.dayOfWeek == DayOfWeek.SATURDAY
        return when {
            isHolidayNext -> EveningWindow(parseHhMm(config.weekendStart, "23:59"), parseHhMm(config.weekendEnd, "09:00"), "schedule_holiday_eve")
            isWeekendEve -> EveningWindow(parseHhMm(config.weekendStart, "23:59"), parseHhMm(config.weekendEnd, "09:00"), "schedule_weekend")
            else -> EveningWindow(parseHhMm(config.weekdayStart, "22:30"), parseHhMm(config.weekdayEnd, "07:00"), "schedule_weekday")
        }
    }

    private fun computeNextBoundaries(
        localNow: ZonedDateTime,
        config: FocusDndConfig,
        haHolidays: Set<LocalDate>,
    ): Pair<ZonedDateTime, ZonedDateTime?> {
        val zone = localNow.zone
        val transitions = mutableListOf<ZonedDateTime>()
        val starts = mutableListOf<ZonedDateTime>()
        for (offset in -1L..2L) {
            val evDate = localNow.toLocalDate().plusDays(offset)
            val win = eveningWindow(evDate, config, haHolidays)
            val startDt = evDate.atTime(win.start).atZone(zone)
            val endDate = if (win.start.isAfter(win.end)) evDate.plusDays(1) else evDate
            val endDt = endDate.atTime(win.end).atZone(zone)
            if (startDt.isAfter(localNow)) {
                transitions.add(startDt)
                starts.add(startDt)
            }
            if (endDt.isAfter(localNow)) {
                transitions.add(endDt)
            }
        }
        return transitions.min() to starts.minOrNull()
    }

    private fun parseHhMm(raw: String, fallback: String): LocalTime {
        val candidate = raw.trim().takeIf { HHMM_REGEX.matches(it) } ?: fallback
        val parts = candidate.split(":")
        return LocalTime.of(parts[0].toInt(), parts[1].toInt())
    }

    private fun resolveZone(tzName: String): ZoneId = try {
        ZoneId.of(tzName.ifBlank { "Europe/Berlin" })
    } catch (_: DateTimeException) {
        ZoneId.of("Europe/Berlin")
    }
}

/** Thread-safe bounded tracker allowing 2nd+ alerts from the same source within a short window to break through. */
class RepeatUrgencyGate(private val maxHistory: Int = 64) {
    private val lock = Any()
    private val limit = maxHistory.coerceAtLeast(1)
    private val lastSeen = LinkedHashMap<String, Long>()

    fun shouldBreakThrough(sourceKey: String, nowMs: Long, windowSec: Int, enabled: Boolean): Boolean {
        if (!enabled || windowSec <= 0) return false
        val key = sourceKey.trim().lowercase()
        if (key.isEmpty()) return false
        val windowMs = windowSec.toLong() * 1_000L
        synchronized(lock) {
            val prevMs = lastSeen.remove(key)
            lastSeen[key] = nowMs
            while (lastSeen.size > limit) lastSeen.entries.iterator().let { it.next(); it.remove() }
            return prevMs != null && (nowMs - prevMs) in 0L..windowMs
        }
    }

    fun clear() = synchronized(lock) { lastSeen.clear() }
}
