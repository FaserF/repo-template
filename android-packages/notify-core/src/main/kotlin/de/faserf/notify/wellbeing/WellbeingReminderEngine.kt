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
    val dndActive: Boolean = false,
    val dndPauseShorts: Boolean = false,
) {
    fun suppresses(kind: WellbeingKind): Boolean = when {
        sleeping || away -> true
        inCall -> true
        dndActive -> if (kind == WellbeingKind.SHORTS_LIMIT) dndPauseShorts else true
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
    const val UNIFIED_REPLACE_TAG = "wellbeing_break_unified"
    const val UNIFIED_NOTIFICATION_ID = 43_001
    private const val DONE_STREAK_WINDOW_MS = 3L * 3_600_000L
    private const val MINUTE_MS = 60_000L

    /** Parses `"wb:ack:<kind>"` or `"wb:snooze:<kind>"` (returns first kind for single-kind callers). */
    fun parseAction(actionId: String): Pair<String, WellbeingKind>? {
        val (verb, kinds) = parseActionKinds(actionId) ?: return null
        return verb to kinds.first()
    }

    /** Parses single- or multi-kind action IDs such as `"wb:ack:eye_care_20_20_20,hydration_stretch"`. */
    fun parseActionKinds(actionId: String): Pair<String, List<WellbeingKind>>? {
        val parts = actionId.trim().split(":")
        if (parts.size != 3 || parts[0] != "wb") return null
        val verb = parts[1].lowercase()
        if (verb != "ack" && verb != "snooze") return null
        val kinds = parts[2].split(",")
            .mapNotNull { WellbeingKind.fromWire(it) }
            .distinct()
        if (kinds.isEmpty()) return null
        return verb to kinds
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
    ): NotificationEnvelope = buildUnifiedReminderEnvelope(listOf(state), nowMs, isGerman)

    /**
     * Builds one clean, text-only, replaceable break notification covering 1 or more due kinds.
     * Drops the static 100% progress bar, uses metric units (~6 m), and merges duplicate prompts.
     */
    fun buildUnifiedReminderEnvelope(
        states: List<WellbeingReminderState>,
        nowMs: Long,
        isGerman: Boolean = false,
    ): NotificationEnvelope {
        require(states.isNotEmpty()) { "states must not be empty" }
        val distinct = states.distinctBy { it.kind }
        val highestEsc = distinct
            .maxByOrNull { it.escalation.tier.ordinal }
            ?.escalation
            ?: distinct.first().escalation
        val kindsWire = distinct.joinToString(",") { it.kind.wireName }
        val (title, body, badge) = if (distinct.size == 1) {
            copyFor(distinct.first().kind, distinct.first().elapsedMinutes, isGerman)
        } else {
            unifiedCopyFor(distinct.map { it.kind }, isGerman)
        }
        val triage = when (highestEsc.tier) {
            EscalationTier.AMBIENT -> TriageTier.AMBIENT
            EscalationTier.STANDARD -> TriageTier.NORMAL
            EscalationTier.NAGGING -> TriageTier.URGENT
            EscalationTier.CRITICAL_OVERLAY -> TriageTier.CRITICAL
        }
        val actions = buildList {
            add(
                NotifyAction(
                    id = "wb:ack:$kindsWire",
                    label = if (isGerman) "Erledigt" else "Done",
                    semanticAction = "mark_done",
                ),
            )
            if (distinct.any { EscalationEngine.canSnooze(it.escalation) }) {
                add(
                    NotifyAction(
                        id = "wb:snooze:$kindsWire",
                        label = if (isGerman) "5 Min" else "5 min",
                        semanticAction = "snooze",
                    ),
                )
            }
        }
        val isCritical = highestEsc.tier == EscalationTier.CRITICAL_OVERLAY
        val channelId = if (isCritical || highestEsc.tier == EscalationTier.NAGGING) {
            "wellbeing_urgent"
        } else {
            "wellbeing_reminders"
        }
        val primaryId = if (distinct.size == 1) "wellbeing_${distinct.first().kind.wireName}" else UNIFIED_REPLACE_TAG
        return NotificationEnvelope(
            id = primaryId,
            replaceTag = UNIFIED_REPLACE_TAG,
            topic = "wellbeing",
            snoozeTopic = "wellbeing",
            title = title,
            message = body,
            expandableDetails = if (distinct.size > 1) body else "",
            badge = badge,
            triageTier = triage,
            silent = highestEsc.tier == EscalationTier.AMBIENT,
            channel = channelId,
            durationSeconds = if (isCritical) 120 else 15,
            timestampMs = nowMs,
            actions = actions,
            source = NotificationSource.WELLBEING,
            sourceDeviceId = "wellbeing-engine",
            meshDedupKey = "wellbeing:unified",
            escalation = highestEsc,
            liveCard = null,
            androidExtras = AndroidNotificationExtras(
                style = if (distinct.size > 1) NotificationStyle.BIG_TEXT else NotificationStyle.DEFAULT,
                channelId = channelId,
                promotedLiveUpdate = false,
                sticky = isCritical,
                persistent = isCritical,
            ),
            tvExtras = TvNotificationExtras(overscanSafe = true, keepScreenOn = isCritical, focusMode = "primary_action"),
            windowsExtras = WindowsNotificationExtras(
                scenario = if (isCritical) "alarm" else if (highestEsc.tier == EscalationTier.NAGGING) "reminder" else "default",
                suppressPopup = highestEsc.tier == EscalationTier.AMBIENT,
            ),
        )
    }

    private fun unifiedCopyFor(kinds: List<WellbeingKind>, de: Boolean): Triple<String, String, String> {
        val bullets = kinds.map { kind ->
            when (kind) {
                WellbeingKind.EYE_CARE_20_20_20 -> if (de) "• Augen 20 Sek. entspannen (~6 m)" else "• Rest eyes for 20 s (~6 m away)"
                WellbeingKind.HYDRATION_STRETCH -> if (de) "• Wasser trinken & Schultern lockern" else "• Drink water & loosen shoulders"
                WellbeingKind.STAND_UP -> if (de) "• Kurz aufstehen & strecken" else "• Stand up & stretch briefly"
                WellbeingKind.SHORTS_LIMIT -> if (de) "• Shorts-Pause einlegen" else "• Take a break from Shorts"
            }
        }
        return if (de) {
            Triple("Zeit für eine kurze Pause", bullets.joinToString("\n"), "Pause")
        } else {
            Triple("Time for a quick break", bullets.joinToString("\n"), "Break")
        }
    }

    private fun copyFor(kind: WellbeingKind, elapsedMin: Int, de: Boolean): Triple<String, String, String> = when (kind) {
        WellbeingKind.STAND_UP -> if (de) {
            Triple("Zeit aufzustehen", "Kurz aufstehen, strecken und Haltung lockern.", "Wohlbefinden")
        } else {
            Triple("Time to stand up", "Stand up briefly, stretch, and reset your posture.", "Wellbeing")
        }
        WellbeingKind.EYE_CARE_20_20_20 -> if (de) {
            Triple("20-20-20 Augenpause", "20 Sek. entspannt ca. 6 m in die Ferne schauen.", "Augenpause")
        } else {
            Triple("20-20-20 eye break", "Rest your eyes for 20 s — look about 6 m away.", "Eye care")
        }
        WellbeingKind.HYDRATION_STRETCH -> if (de) {
            Triple("Wasser & Dehnen", "Ein Glas Wasser trinken und kurz die Schultern lockern.", "Wohlbefinden")
        } else {
            Triple("Hydrate & stretch", "Drink a glass of water and loosen your shoulders.", "Wellbeing")
        }
        WellbeingKind.SHORTS_LIMIT -> if (de) {
            Triple("Shorts-Limit erreicht", "$elapsedMin Min. Kurzvideos — Zeit für eine kurze Pause.", "Shorts")
        } else {
            Triple("Shorts limit reached", "$elapsedMin min of short video — time for a quick break.", "Shorts")
        }
    }
}
