// SPDX-License-Identifier: MIT
package de.faserf.notify.eyecare

import de.faserf.notify.HumanDurationFormatter
import de.faserf.notify.NotificationEnvelope
import de.faserf.notify.NotifyAction
import de.faserf.notify.TriageTier
import de.faserf.notify.snooze.TopicSnoozeLedger

enum class BreakOutcome(val wireName: String) {
    ACCEPTED("break_accepted"),
    QUICK_DISMISSED("quick_dismissed"),
    SNOOZED_DAY("snoozed_day"),
    SNOOZED_WEEK("snoozed_week"),
}

data class MindfulTickInput(
    val nowMs: Long,
    val dayKey: String,
    val isInteractive: Boolean,
    val suppressedByContext: Boolean = false,
    val naturalBreakSignal: Boolean = false,
    val haSuggestsVentilation: Boolean = false,
    val german: Boolean = true,
)

data class MindfulTickResult(
    val sessionMinutes: Int,
    val reminder: NotificationEnvelope? = null,
    val pulse202020Dot: Boolean = false,
    val acceptedOutcomeEvent: Boolean = false,
    val awaitingNaturalBreak: Boolean = false,
)

/**
 * Context-aware screen-break tracker with strict anti-nag guarantees:
 * - Phone default: `45 min`, TV default: `90 min` (+ optional PG18 adaptive offset `-15..+45 min`).
 * - Short screen-offs `< 3 min` only pause accumulation; pauses `>= 8 min` reset the session.
 * - On TV, waits for a natural break (app switch, media pause, Home) with a `+20 min` grace cap.
 * - Hard cap: max `2` reminders per day/evening cycle, `>= 60 min` cooldown after dismiss.
 */
class MindfulSessionTracker(
    private val isTv: Boolean,
    private val baseLimitMinutes: Int = if (isTv) DEFAULT_TV_LIMIT_MIN else DEFAULT_PHONE_LIMIT_MIN,
    private val maxRemindersPerDay: Int = DEFAULT_MAX_REMINDERS_PER_DAY,
    private val snoozeLedger: TopicSnoozeLedger? = null,
) {
    private var currentDayKey: String = ""
    private var lastTickMs: Long = 0L
    private var inactiveSinceMs: Long = 0L
    private var activeMs: Long = 0L
    private var dotElapsedMs: Long = 0L
    private var remindersSentToday: Int = 0
    private var lastDismissMs: Long = 0L
    private var lastReminderMs: Long = 0L
    private var awaitingNaturalBreakSinceMs: Long = 0L
    private var tipCursor: Int = 0
    var adaptiveOffsetMinutes: Int = 0
        set(value) {
            field = value.coerceIn(-15, 45)
        }

    val sessionMinutes: Int get() = (activeMs / MINUTE_MS).toInt()
    val effectiveLimitMinutes: Int get() = (baseLimitMinutes + adaptiveOffsetMinutes).coerceIn(20, 180)
    val remindersTodayCount: Int get() = remindersSentToday

    fun tick(input: MindfulTickInput, breakRemindersEnabled: Boolean, dot202020Enabled: Boolean): MindfulTickResult {
        if (currentDayKey != input.dayKey) {
            currentDayKey = input.dayKey
            remindersSentToday = 0
            lastDismissMs = 0L
            awaitingNaturalBreakSinceMs = 0L
        }

        val dtMs = if (lastTickMs > 0L) (input.nowMs - lastTickMs).coerceIn(0L, 10 * MINUTE_MS) else 0L
        lastTickMs = input.nowMs
        var accepted = false

        if (!input.isInteractive) {
            if (inactiveSinceMs == 0L) inactiveSinceMs = input.nowMs
            val idleMs = input.nowMs - inactiveSinceMs
            if (idleMs >= REAL_BREAK_MIN * MINUTE_MS) {
                if (lastReminderMs > 0L && (inactiveSinceMs - lastReminderMs) in 0L..(5 * MINUTE_MS)) {
                    accepted = true
                }
                resetSession()
            }
            return MindfulTickResult(sessionMinutes = sessionMinutes, acceptedOutcomeEvent = accepted)
        }

        if (inactiveSinceMs > 0L) {
            val idleMs = input.nowMs - inactiveSinceMs
            inactiveSinceMs = 0L
            if (idleMs >= REAL_BREAK_MIN * MINUTE_MS) {
                if (lastReminderMs > 0L && (input.nowMs - idleMs - lastReminderMs) in 0L..(5 * MINUTE_MS)) {
                    accepted = true
                }
                resetSession()
            }
        }

        activeMs += dtMs
        dotElapsedMs += dtMs

        var fireDot = false
        if (dot202020Enabled && dotElapsedMs >= DOT_INTERVAL_MIN * MINUTE_MS) {
            dotElapsedMs = 0L
            fireDot = !input.suppressedByContext && snoozeLedger?.isTopicSnoozed(TOPIC_EYE_CARE, input.nowMs) != true
        }

        if (!breakRemindersEnabled || input.suppressedByContext) {
            return MindfulTickResult(sessionMinutes = sessionMinutes, pulse202020Dot = fireDot, acceptedOutcomeEvent = accepted)
        }
        if (snoozeLedger?.isTopicSnoozed(TOPIC_EYE_CARE, input.nowMs) == true) {
            awaitingNaturalBreakSinceMs = 0L
            return MindfulTickResult(sessionMinutes = sessionMinutes, pulse202020Dot = fireDot, acceptedOutcomeEvent = accepted)
        }
        if (remindersSentToday >= maxRemindersPerDay) {
            return MindfulTickResult(sessionMinutes = sessionMinutes, pulse202020Dot = fireDot, acceptedOutcomeEvent = accepted)
        }
        if (lastDismissMs > 0L && input.nowMs - lastDismissMs < COOLDOWN_MIN * MINUTE_MS) {
            return MindfulTickResult(sessionMinutes = sessionMinutes, pulse202020Dot = fireDot, acceptedOutcomeEvent = accepted)
        }
        if (lastReminderMs > 0L && input.nowMs - lastReminderMs < COOLDOWN_MIN * MINUTE_MS) {
            return MindfulTickResult(sessionMinutes = sessionMinutes, pulse202020Dot = fireDot, acceptedOutcomeEvent = accepted)
        }

        if (activeMs < effectiveLimitMinutes * MINUTE_MS) {
            return MindfulTickResult(sessionMinutes = sessionMinutes, pulse202020Dot = fireDot, acceptedOutcomeEvent = accepted)
        }

        val shouldFireNow = if (!isTv) {
            true
        } else {
            if (awaitingNaturalBreakSinceMs == 0L) awaitingNaturalBreakSinceMs = input.nowMs
            val waitedMs = input.nowMs - awaitingNaturalBreakSinceMs
            input.naturalBreakSignal || waitedMs >= TV_NATURAL_BREAK_GRACE_MIN * MINUTE_MS
        }

        if (!shouldFireNow) {
            return MindfulTickResult(
                sessionMinutes = sessionMinutes,
                pulse202020Dot = fireDot,
                acceptedOutcomeEvent = accepted,
                awaitingNaturalBreak = true,
            )
        }

        awaitingNaturalBreakSinceMs = 0L
        remindersSentToday++
        lastReminderMs = input.nowMs
        val env = buildReminderEnvelope(
            nowMs = input.nowMs,
            sessionMin = sessionMinutes,
            haSuggestsVentilation = input.haSuggestsVentilation,
            german = input.german,
        )
        return MindfulTickResult(
            sessionMinutes = sessionMinutes,
            reminder = env,
            pulse202020Dot = fireDot,
            acceptedOutcomeEvent = accepted,
        )
    }

    fun onDismissed(nowMs: Long) {
        lastDismissMs = nowMs
        awaitingNaturalBreakSinceMs = 0L
    }

    fun resetSession() {
        activeMs = 0L
        dotElapsedMs = 0L
        awaitingNaturalBreakSinceMs = 0L
        lastReminderMs = 0L
    }

    fun buildReminderEnvelope(
        nowMs: Long,
        sessionMin: Int,
        haSuggestsVentilation: Boolean,
        german: Boolean,
        idOverride: String = "",
    ): NotificationEnvelope {
        val tipsDe = listOf(
            "Kurz aufstehen & Schultern lockern.",
            "20 Sek. in die Ferne schauen — entlastet die Augen.",
            "Kurze Pause oder ein Glas Wasser?",
        )
        val tipsEn = listOf(
            "Stand up briefly and stretch your shoulders.",
            "Look far away for 20s to relax your eyes.",
            "Quick stretch or a glass of water?",
        )
        val tip = when {
            haSuggestsVentilation && german -> "Kurz durchlüften? Die Raumluft könnte frische Luft brauchen."
            haSuggestsVentilation -> "Quick fresh air break? Room air sensors suggest ventilating."
            german -> tipsDe[tipCursor++ % tipsDe.size]
            else -> tipsEn[tipCursor++ % tipsEn.size]
        }
        val dur = HumanDurationFormatter.formatMinutes(sessionMin, german)
        val hasSession = sessionMin > 0
        val title = if (isTv) {
            if (german) {
                if (hasSession) "Kurze TV-Pause? Nach $dur" else "Kurze TV-Pause?"
            } else {
                if (hasSession) "Quick TV break? After $dur" else "Time for a quick TV break?"
            }
        } else {
            if (german) {
                if (hasSession) "Augenpause? Nach $dur" else "Kurze Augenpause?"
            } else {
                if (hasSession) "Eye break? After $dur" else "Time for an eye break?"
            }
        }
        return NotificationEnvelope(
            id = idOverride.ifBlank { "wellbeing_break_unified" },
            replaceTag = de.faserf.notify.wellbeing.WellbeingReminderEngine.UNIFIED_REPLACE_TAG,
            topic = TOPIC_EYE_CARE,
            snoozeTopic = TOPIC_EYE_CARE,
            title = title,
            message = tip,
            badge = if (german) "Augenschutz" else "Eye care",
            triageTier = TriageTier.AMBIENT,
            silent = false,
            accentHex = "#F59E0B",
            channel = "eye_care",
            position = "bottom_end",
            durationSeconds = 12,
            postSystemNotification = true,
            timestampMs = nowMs,
            actions = listOf(NotifyAction(id = "dismiss_ok", label = if (german) "Erledigt" else "Done")),
        )
    }

    companion object {
        const val TOPIC_EYE_CARE = "eye_care"
        const val DEFAULT_PHONE_LIMIT_MIN = 45
        const val DEFAULT_TV_LIMIT_MIN = 90
        const val DEFAULT_MAX_REMINDERS_PER_DAY = 2
        const val DOT_INTERVAL_MIN = 20
        const val COOLDOWN_MIN = 60
        const val REAL_BREAK_MIN = 8
        const val TV_NATURAL_BREAK_GRACE_MIN = 20
        private const val MINUTE_MS = 60_000L
    }
}
