// SPDX-License-Identifier: MIT
package de.faserf.notify.wellbeing

import de.faserf.notify.AndroidNotificationExtras
import de.faserf.notify.EscalationPreset
import de.faserf.notify.EscalationSpec
import de.faserf.notify.EscalationTier
import de.faserf.notify.LiveCardSpec
import de.faserf.notify.NotificationEnvelope
import de.faserf.notify.NotificationSource
import de.faserf.notify.NotificationStyle
import de.faserf.notify.NotifyAction
import de.faserf.notify.TriageTier
import de.faserf.notify.TvNotificationExtras
import de.faserf.notify.WindowsNotificationExtras
import de.faserf.notify.escalation.EscalationEngine

enum class WellbeingKind(val wireName: String, val defaultIntervalMin: Int, val defaultPreset: EscalationPreset) {
    STAND_UP("stand_up", 50, EscalationPreset.STAND_UP_GENTLE_TO_FIRM),
    EYE_CARE_20_20_20("eye_care_20_20_20", 20, EscalationPreset.EYE_CARE_FIRM),
    HYDRATION_STRETCH("hydration_stretch", 75, EscalationPreset.STAND_UP_GENTLE_TO_FIRM),
    SHORTS_LIMIT("shorts_limit", 15, EscalationPreset.SHORTS_AGGRESSIVE);

    companion object {
        fun fromWire(raw: String?): WellbeingKind? =
            entries.firstOrNull { it.wireName.equals(raw?.trim(), ignoreCase = true) }
    }
}

data class PresenceSuppression(
    val cinema: Boolean = false,
    val inCall: Boolean = false,
    val workFocus: Boolean = false,
    val sleeping: Boolean = false,
    val quietHours: Boolean = false,
    val away: Boolean = false,
) {
    fun suppresses(kind: WellbeingKind): Boolean = when {
        sleeping || away -> true
        inCall -> true
        cinema -> kind != WellbeingKind.SHORTS_LIMIT
        quietHours -> kind != WellbeingKind.SHORTS_LIMIT
        else -> false
    }
}

data class WellbeingReminderState(
    val kind: WellbeingKind,
    val enabled: Boolean = true,
    val intervalMinutes: Int = kind.defaultIntervalMin,
    val elapsedMinutes: Int = 0,
    val lastBreakMs: Long = 0L,
    val snoozeUntilMs: Long = 0L,
    val lastPromptMs: Long = 0L,
    val consecutiveDoneCount: Int = 0,
    val cooldownUntilMs: Long = 0L,
    val escalation: EscalationSpec = EscalationEngine.initial(kind.defaultPreset),
    val haLightHook: String = "",
    val haDeskHook: String = "",
    val haTtsHook: String = "",
)

data class WellbeingEvaluation(
    val state: WellbeingReminderState,
    val triggeredEnvelope: NotificationEnvelope? = null,
    val suppressedReason: String = "",
)

/**
 * Pure-JVM cross-device Wellbeing & Reminder Engine unifying Stand-Up/Posture,
 * 20-20-20 Eye Care, Hydration/Stretch, and Shorts/Doomscroll reminders.
 */
object WellbeingReminderEngine {
    private const val DONE_STREAK_WINDOW_MS = 3L * 3_600_000L
    private const val MINUTE_MS = 60_000L

    /** Parses `"wb:ack:<kind>"` or `"wb:snooze:<kind>"` notification action IDs. */
    fun parseAction(actionId: String): Pair<String, WellbeingKind>? {
        val parts = actionId.trim().split(":")
        if (parts.size != 3 || parts[0] != "wb") return null
        val verb = parts[1].lowercase()
        if (verb != "ack" && verb != "snooze") return null
        val kind = WellbeingKind.fromWire(parts[2]) ?: return null
        return verb to kind
    }

    fun evaluateTick(
        state: WellbeingReminderState,
        deltaMinutes: Int,
        nowMs: Long,
        suppression: PresenceSuppression = PresenceSuppression(),
        isGerman: Boolean = false,
    ): WellbeingEvaluation {
        if (!state.enabled) return WellbeingEvaluation(state, suppressedReason = "disabled")
        if (suppression.suppresses(state.kind)) {
            return WellbeingEvaluation(state, suppressedReason = "presence_suppressed")
        }
        if (state.cooldownUntilMs > nowMs) {
            return WellbeingEvaluation(state, suppressedReason = "cooldown")
        }
        val nextElapsed = (state.elapsedMinutes + deltaMinutes.coerceAtLeast(0)).coerceAtLeast(0)
        if (state.snoozeUntilMs > nowMs) {
            return WellbeingEvaluation(state.copy(elapsedMinutes = nextElapsed), suppressedReason = "snoozed")
        }
        val due = nextElapsed >= state.intervalMinutes.coerceAtLeast(1)
        if (!due) {
            return WellbeingEvaluation(state.copy(elapsedMinutes = nextElapsed))
        }
        val alreadyDueBefore = state.elapsedMinutes >= state.intervalMinutes
        val repromptMs = state.escalation.repromptAfterSeconds.coerceAtLeast(60) * 1_000L
        if (alreadyDueBefore && state.lastPromptMs > 0L && (nowMs - state.lastPromptMs) < repromptMs) {
            return WellbeingEvaluation(state.copy(elapsedMinutes = nextElapsed), suppressedReason = "reprompt_cooldown")
        }
        val nextEsc = if (alreadyDueBefore) EscalationEngine.escalate(state.escalation) else EscalationEngine.initial(state.kind.defaultPreset)
        val updated = state.copy(elapsedMinutes = nextElapsed, lastPromptMs = nowMs, escalation = nextEsc)
        return WellbeingEvaluation(
            state = updated,
            triggeredEnvelope = buildReminderEnvelope(updated, nowMs, isGerman),
        )
    }

    fun acknowledgeBreak(
        state: WellbeingReminderState,
        nowMs: Long,
        minCooldownMinutes: Int = 0,
    ): WellbeingReminderState {
        val streak = if (state.lastBreakMs > 0L && (nowMs - state.lastBreakMs) <= DONE_STREAK_WINDOW_MS) {
            state.consecutiveDoneCount + 1
        } else {
            1
        }
        val baseCooldownMs = when {
            streak >= 3 -> maxOf(120L, state.intervalMinutes.toLong() * 2L) * MINUTE_MS
            streak == 2 -> (state.intervalMinutes.toLong() * 3L / 2L).coerceAtLeast(30L) * MINUTE_MS
            else -> 0L
        }
        val cooldownMs = maxOf(baseCooldownMs, minCooldownMinutes.coerceAtLeast(0).toLong() * MINUTE_MS)
        return state.copy(
            elapsedMinutes = 0,
            lastBreakMs = nowMs,
            snoozeUntilMs = 0L,
            lastPromptMs = 0L,
            consecutiveDoneCount = streak,
            cooldownUntilMs = if (cooldownMs > 0L) nowMs + cooldownMs else 0L,
            escalation = EscalationEngine.initial(state.kind.defaultPreset),
        )
    }

    fun snoozeReminder(state: WellbeingReminderState, nowMs: Long, snoozeMinutes: Int = 5): WellbeingReminderState {
        val nextEsc = EscalationEngine.snooze(state.escalation)
        val snoozeMs = snoozeMinutes.coerceAtLeast(1).toLong() * MINUTE_MS
        return state.copy(
            snoozeUntilMs = nowMs + snoozeMs,
            lastPromptMs = nowMs,
            escalation = nextEsc,
        )
    }

    fun buildReminderEnvelope(
        state: WellbeingReminderState,
        nowMs: Long,
        isGerman: Boolean = false,
    ): NotificationEnvelope {
        val esc = state.escalation
        val (title, body, badge) = copyFor(state.kind, state.elapsedMinutes, isGerman)
        val triage = when (esc.tier) {
            EscalationTier.AMBIENT -> TriageTier.AMBIENT
            EscalationTier.STANDARD -> TriageTier.NORMAL
            EscalationTier.NAGGING -> TriageTier.URGENT
            EscalationTier.CRITICAL_OVERLAY -> TriageTier.CRITICAL
        }
        val actions = buildList {
            add(NotifyAction(id = "wb:ack:${state.kind.wireName}", label = if (isGerman) "Erledigt" else "Done", semanticAction = "mark_done"))
            if (EscalationEngine.canSnooze(esc)) {
                add(NotifyAction(id = "wb:snooze:${state.kind.wireName}", label = if (isGerman) "5 Min" else "5 min", semanticAction = "snooze"))
            }
        }
        val isCritical = esc.tier == EscalationTier.CRITICAL_OVERLAY
        return NotificationEnvelope(
            id = "wellbeing_${state.kind.wireName}",
            replaceTag = "wellbeing_${state.kind.wireName}",
            topic = "wellbeing",
            snoozeTopic = "wellbeing_${state.kind.wireName}",
            title = title,
            message = body,
            badge = badge,
            triageTier = triage,
            silent = esc.tier == EscalationTier.AMBIENT,
            channel = if (isCritical || esc.tier == EscalationTier.NAGGING) "wellbeing_urgent" else "wellbeing_reminders",
            durationSeconds = if (isCritical) 120 else 15,
            timestampMs = nowMs,
            actions = actions,
            source = NotificationSource.WELLBEING,
            sourceDeviceId = "wellbeing-engine",
            meshDedupKey = "wellbeing:${state.kind.wireName}",
            escalation = esc,
            liveCard = LiveCardSpec(
                progress = ((state.elapsedMinutes.toDouble() / state.intervalMinutes.coerceAtLeast(1)) * 100.0).toInt().coerceIn(0, 100),
                statusText = "${state.elapsedMinutes}m",
                etaText = if (isCritical) (if (isGerman) "Pause jetzt" else "Break now") else "",
            ),
            androidExtras = AndroidNotificationExtras(
                style = NotificationStyle.PROGRESS,
                channelId = if (isCritical || esc.tier == EscalationTier.NAGGING) "wellbeing_urgent" else "wellbeing_reminders",
                promotedLiveUpdate = esc.tier == EscalationTier.NAGGING || isCritical,
                shortCriticalText = "${state.elapsedMinutes}m",
                sticky = isCritical,
                persistent = isCritical,
            ),
            tvExtras = TvNotificationExtras(overscanSafe = true, keepScreenOn = isCritical, focusMode = "primary_action"),
            windowsExtras = WindowsNotificationExtras(
                scenario = if (isCritical) "alarm" else if (esc.tier == EscalationTier.NAGGING) "reminder" else "default",
                suppressPopup = esc.tier == EscalationTier.AMBIENT,
            ),
        )
    }

    private fun copyFor(kind: WellbeingKind, elapsedMin: Int, de: Boolean): Triple<String, String, String> = when (kind) {
        WellbeingKind.STAND_UP -> if (de) {
            Triple("Zeit aufzustehen", "Du bist seit $elapsedMin Min. aktiv. Kurz strecken & Haltung checken.", "HALTUNG")
        } else {
            Triple("Time to stand up", "Active for $elapsedMin min. Stretch briefly and check posture.", "POSTURE")
        }
        WellbeingKind.EYE_CARE_20_20_20 -> if (de) {
            Triple("20-20-20 Augenpause", "20 Sekunden in ca. 6 m Entfernung schauen ($elapsedMin Min. Bildschirmzeit).", "AUGEN")
        } else {
            Triple("20-20-20 Eye Break", "Look 20 ft away for 20 seconds ($elapsedMin min screen time).", "EYES")
        }
        WellbeingKind.HYDRATION_STRETCH -> if (de) {
            Triple("Wasser & Dehnen", "Ein Glas Wasser trinken & Schultern lockern ($elapsedMin Min.).", "FIT")
        } else {
            Triple("Hydrate & Stretch", "Drink a glass of water and loosen shoulders ($elapsedMin min).", "WELLBEING")
        }
        WellbeingKind.SHORTS_LIMIT -> if (de) {
            Triple("Shorts-Limit erreicht", "$elapsedMin Min. Kurzvideos. Zeit für eine bewusste Pause!", "SHORTS")
        } else {
            Triple("Shorts limit reached", "$elapsedMin min of short video. Time for a mindful pause!", "SHORTS")
        }
    }
}
