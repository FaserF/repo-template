// SPDX-License-Identifier: MIT
package de.faserf.notify.wellbeing

import de.faserf.notify.AndroidNotificationExtras
import de.faserf.notify.EscalationPreset
import de.faserf.notify.EscalationSpec
import de.faserf.notify.EscalationTier
import de.faserf.notify.HumanDurationFormatter
import de.faserf.notify.NotificationEnvelope
import de.faserf.notify.NotificationSource
import de.faserf.notify.NotificationStyle
import de.faserf.notify.NotifyAction
import de.faserf.notify.TriageTier
import de.faserf.notify.TvNotificationExtras
import de.faserf.notify.WindowsNotificationExtras
import de.faserf.notify.escalation.EscalationEngine

enum class WellbeingKind(val wireName: String, val defaultIntervalMin: Int, val defaultPreset: EscalationPreset) {
    STAND_UP("stand_up", 60, EscalationPreset.STAND_UP_GENTLE_TO_FIRM),
    EYE_CARE_20_20_20("eye_care_20_20_20", 30, EscalationPreset.EYE_CARE_FIRM),
    HYDRATION_STRETCH("hydration_stretch", 90, EscalationPreset.STAND_UP_GENTLE_TO_FIRM),
    SHORTS_LIMIT("shorts_limit", 30, EscalationPreset.SHORTS_AGGRESSIVE);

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
    val fullscreenGame: Boolean = false,
    val dayKey: String = "",
    val naturalBreakSignal: Boolean = false,
    val waitForNaturalBreak: Boolean = false,
) {
    fun suppresses(kind: WellbeingKind): Boolean = when {
        sleeping || away -> true
        inCall -> true
        fullscreenGame -> true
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
    val snoozeMinutes: Int = 15,
    val dailyCap: Int = 4,
    val remindersSentToday: Int = 0,
    val dayKey: String = "",
    val maxTier: EscalationTier = EscalationTier.STANDARD,
    val escalateOptIn: Boolean = false,
    val awaitingNaturalBreakSinceMs: Long = 0L,
    val naturalBreakGraceMin: Int = 20,
)

data class WellbeingEvaluation(
    val state: WellbeingReminderState,
    val triggeredEnvelope: NotificationEnvelope? = null,
    val suppressedReason: String = "",
)

data class ParsedWellbeingAction(
    val verb: String,
    val kinds: List<WellbeingKind>,
    val snoozeMinutes: Int? = null,
)

/**
 * Single unified calm-first cross-device Wellbeing & Reminder Engine covering
 * Stand-Up/Posture, 20-20-20 Eye Care, Hydration/Stretch, and Shorts limits.
 * Firm escalation (`NAGGING` / `CRITICAL_OVERLAY`) is strictly opt-in per reminder.
 */
object WellbeingReminderEngine {
    const val UNIFIED_REPLACE_TAG = "wellbeing_break_unified"
    const val UNIFIED_NOTIFICATION_ID = 43_001
    private const val DONE_STREAK_WINDOW_MS = 3L * 3_600_000L
    private const val MINUTE_MS = 60_000L

    /** Parses `"wb:ack:<kind>"`, `"wb:snooze:<kind>"`, or `"wb:snooze:<kind>:<minutes>"`. */
    fun parseAction(actionId: String): Pair<String, WellbeingKind>? {
        val parsed = parseActionFull(actionId) ?: return null
        return parsed.verb to parsed.kinds.first()
    }

    /** Parses single- or multi-kind action IDs (backward-compatible 3-part & new 4-part with snooze mins). */
    fun parseActionKinds(actionId: String): Pair<String, List<WellbeingKind>>? {
        val parsed = parseActionFull(actionId) ?: return null
        return parsed.verb to parsed.kinds
    }

    fun parseActionFull(actionId: String): ParsedWellbeingAction? {
        val parts = actionId.trim().split(":")
        if (parts.size !in 3..4 || parts[0] != "wb") return null
        val verb = parts[1].lowercase()
        if (verb != "ack" && verb != "snooze") return null
        val kinds = parts[2].split(",")
            .mapNotNull { WellbeingKind.fromWire(it) }
            .distinct()
        if (kinds.isEmpty()) return null
        val mins = parts.getOrNull(3)?.toIntOrNull()?.coerceIn(1, 120)
        return ParsedWellbeingAction(verb = verb, kinds = kinds, snoozeMinutes = mins)
    }

    fun evaluateTick(
        state: WellbeingReminderState,
        deltaMinutes: Int,
        nowMs: Long,
        suppression: PresenceSuppression = PresenceSuppression(),
        isGerman: Boolean = false,
    ): WellbeingEvaluation {
        val rolled = if (suppression.dayKey.isNotBlank() && state.dayKey != suppression.dayKey) {
            state.copy(
                dayKey = suppression.dayKey,
                remindersSentToday = 0,
                awaitingNaturalBreakSinceMs = 0L,
            )
        } else {
            state
        }
        if (!rolled.enabled) return WellbeingEvaluation(rolled, suppressedReason = "disabled")
        if (suppression.suppresses(rolled.kind)) {
            return WellbeingEvaluation(rolled, suppressedReason = "presence_suppressed")
        }
        if (rolled.cooldownUntilMs > nowMs) {
            return WellbeingEvaluation(rolled, suppressedReason = "cooldown")
        }
        if (rolled.dailyCap > 0 && rolled.remindersSentToday >= rolled.dailyCap) {
            return WellbeingEvaluation(rolled, suppressedReason = "daily_cap")
        }
        val nextElapsed = (rolled.elapsedMinutes + deltaMinutes.coerceAtLeast(0)).coerceAtLeast(0)
        if (rolled.snoozeUntilMs > nowMs) {
            return WellbeingEvaluation(rolled.copy(elapsedMinutes = nextElapsed), suppressedReason = "snoozed")
        }
        val due = nextElapsed >= rolled.intervalMinutes.coerceAtLeast(1)
        if (!due) {
            return WellbeingEvaluation(rolled.copy(elapsedMinutes = nextElapsed))
        }
        val alreadyDueBefore = rolled.elapsedMinutes >= rolled.intervalMinutes
        val repromptMs = rolled.escalation.repromptAfterSeconds.coerceAtLeast(60) * 1_000L
        if (alreadyDueBefore && rolled.lastPromptMs > 0L && (nowMs - rolled.lastPromptMs) < repromptMs) {
            return WellbeingEvaluation(rolled.copy(elapsedMinutes = nextElapsed), suppressedReason = "reprompt_cooldown")
        }
        if (suppression.waitForNaturalBreak && !suppression.naturalBreakSignal) {
            val waitStart = if (rolled.awaitingNaturalBreakSinceMs == 0L) nowMs else rolled.awaitingNaturalBreakSinceMs
            val graceMs = rolled.naturalBreakGraceMin.coerceAtLeast(1).toLong() * MINUTE_MS
            if ((nowMs - waitStart) < graceMs) {
                return WellbeingEvaluation(
                    rolled.copy(elapsedMinutes = nextElapsed, awaitingNaturalBreakSinceMs = waitStart),
                    suppressedReason = "awaiting_natural_break",
                )
            }
        }
        val rawEsc = if (alreadyDueBefore) EscalationEngine.escalate(rolled.escalation) else EscalationEngine.initial(rolled.kind.defaultPreset)
        val cappedEsc = clampCalmEscalation(rawEsc, rolled.maxTier, rolled.escalateOptIn)
        val updated = rolled.copy(
            elapsedMinutes = nextElapsed,
            lastPromptMs = nowMs,
            escalation = cappedEsc,
            remindersSentToday = rolled.remindersSentToday + 1,
            awaitingNaturalBreakSinceMs = 0L,
        )
        return WellbeingEvaluation(
            state = updated,
            triggeredEnvelope = buildReminderEnvelope(updated, nowMs, isGerman),
        )
    }

    private fun clampCalmEscalation(
        spec: EscalationSpec,
        maxTier: EscalationTier,
        escalateOptIn: Boolean,
    ): EscalationSpec {
        val allowedMax = if (escalateOptIn) maxTier else minTier(maxTier, EscalationTier.STANDARD)
        val nextTier = minTier(spec.tier, allowedMax)
        return if (nextTier == spec.tier && escalateOptIn) {
            spec
        } else {
            spec.copy(
                tier = nextTier,
                holdToDismissMs = if (nextTier == EscalationTier.CRITICAL_OVERLAY && escalateOptIn) spec.holdToDismissMs else 0L,
                requireAck = nextTier == EscalationTier.CRITICAL_OVERLAY && escalateOptIn,
            )
        }
    }

    private fun minTier(a: EscalationTier, b: EscalationTier): EscalationTier =
        if (a.ordinal <= b.ordinal) a else b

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
            awaitingNaturalBreakSinceMs = 0L,
            escalation = EscalationEngine.initial(state.kind.defaultPreset),
        )
    }

    fun snoozeReminder(
        state: WellbeingReminderState,
        nowMs: Long,
        snoozeMinutes: Int = state.snoozeMinutes,
    ): WellbeingReminderState {
        val nextEsc = clampCalmEscalation(EscalationEngine.snooze(state.escalation), state.maxTier, state.escalateOptIn)
        val snoozeMs = snoozeMinutes.coerceIn(1, 1440).toLong() * MINUTE_MS
        return state.copy(
            snoozeUntilMs = nowMs + snoozeMs,
            lastPromptMs = nowMs,
            awaitingNaturalBreakSinceMs = 0L,
            escalation = nextEsc,
        )
    }

    /** Reconciles local reminder state with a Hub SSE snapshot (cross-device Ack/Snooze/Config). */
    fun applyRemoteSync(
        state: WellbeingReminderState,
        remoteEnabled: Boolean? = null,
        remoteIntervalMin: Int? = null,
        remoteSnoozeMin: Int? = null,
        remoteDailyCap: Int? = null,
        remoteMaxTier: EscalationTier? = null,
        remoteEscalateOptIn: Boolean? = null,
        remoteSnoozedUntilMs: Long? = null,
        remoteAckedAtMs: Long? = null,
        remoteActiveMinutes: Int? = null,
    ): WellbeingReminderState {
        var next = state
        if (remoteEnabled != null) next = next.copy(enabled = remoteEnabled)
        if (remoteIntervalMin != null && remoteIntervalMin >= 1) next = next.copy(intervalMinutes = remoteIntervalMin)
        if (remoteSnoozeMin != null && remoteSnoozeMin >= 1) next = next.copy(snoozeMinutes = remoteSnoozeMin)
        if (remoteDailyCap != null && remoteDailyCap >= 0) next = next.copy(dailyCap = remoteDailyCap)
        if (remoteMaxTier != null) next = next.copy(maxTier = remoteMaxTier)
        if (remoteEscalateOptIn != null) next = next.copy(escalateOptIn = remoteEscalateOptIn)
        if (remoteAckedAtMs != null && remoteAckedAtMs > next.lastBreakMs) {
            next = next.copy(
                elapsedMinutes = remoteActiveMinutes ?: 0,
                lastBreakMs = remoteAckedAtMs,
                snoozeUntilMs = 0L,
                lastPromptMs = 0L,
                awaitingNaturalBreakSinceMs = 0L,
                escalation = EscalationEngine.initial(next.kind.defaultPreset),
            )
        } else if (remoteSnoozedUntilMs != null && remoteSnoozedUntilMs > 0L) {
            next = next.copy(snoozeUntilMs = remoteSnoozedUntilMs)
        } else if (remoteSnoozedUntilMs == 0L && next.snoozeUntilMs > 0L) {
            next = next.copy(snoozeUntilMs = 0L)
        }
        return next
    }

    fun buildReminderEnvelope(
        state: WellbeingReminderState,
        nowMs: Long,
        isGerman: Boolean = false,
    ): NotificationEnvelope = buildUnifiedReminderEnvelope(listOf(state), nowMs, isGerman)

    /** Builds one clean, text-only, replaceable break notification covering 1 or more due kinds. */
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
        val snoozeMins = distinct.first().snoozeMinutes.coerceIn(1, 120)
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
                val snoozeLabel = HumanDurationFormatter.formatMinutes(snoozeMins, isGerman)
                add(
                    NotifyAction(
                        id = "wb:snooze:$kindsWire:$snoozeMins",
                        label = snoozeLabel,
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

    private fun copyFor(kind: WellbeingKind, elapsedMin: Int, de: Boolean): Triple<String, String, String> {
        val dur = HumanDurationFormatter.formatMinutes(elapsedMin, de)
        val hasElapsed = elapsedMin > 0
        return when (kind) {
            WellbeingKind.STAND_UP -> if (de) {
                val body = if (hasElapsed) {
                    "Du bist seit $dur aktiv. Kurz aufstehen, strecken und Haltung lockern."
                } else {
                    "Kurz aufstehen, strecken und Haltung lockern."
                }
                Triple("Zeit aufzustehen", body, "Wohlbefinden")
            } else {
                val body = if (hasElapsed) {
                    "Active for $dur. Stand up briefly, stretch, and reset your posture."
                } else {
                    "Stand up briefly, stretch, and reset your posture."
                }
                Triple("Time to stand up", body, "Wellbeing")
            }
            WellbeingKind.EYE_CARE_20_20_20 -> if (de) {
                val body = if (hasElapsed) {
                    "Nach $dur Bildschirmzeit: 20 Sek. entspannt ca. 6 m in die Ferne schauen."
                } else {
                    "20 Sek. entspannt ca. 6 m in die Ferne schauen."
                }
                Triple("20-20-20 Augenpause", body, "Augenpause")
            } else {
                val body = if (hasElapsed) {
                    "After $dur of screen time: rest your eyes for 20 s — look about 6 m away."
                } else {
                    "Rest your eyes for 20 s — look about 6 m away."
                }
                Triple("20-20-20 eye break", body, "Eye care")
            }
            WellbeingKind.HYDRATION_STRETCH -> if (de) {
                val body = if (hasElapsed) {
                    "Seit $dur am Bildschirm: Ein Glas Wasser trinken und kurz die Schultern lockern."
                } else {
                    "Ein Glas Wasser trinken und kurz die Schultern lockern."
                }
                Triple("Wasser & Dehnen", body, "Wohlbefinden")
            } else {
                val body = if (hasElapsed) {
                    "On screen for $dur: drink a glass of water and loosen your shoulders."
                } else {
                    "Drink a glass of water and loosen your shoulders."
                }
                Triple("Hydrate & stretch", body, "Wellbeing")
            }
            WellbeingKind.SHORTS_LIMIT -> if (de) {
                val body = if (hasElapsed) {
                    "Du schaust seit $dur Kurzvideos — Zeit für eine bewusste Pause."
                } else {
                    "Zeit für eine bewusste Pause von Kurzvideos."
                }
                Triple("Shorts-Limit erreicht", body, "Shorts")
            } else {
                val body = if (hasElapsed) {
                    "Watching short video for $dur — time for a mindful break."
                } else {
                    "Time for a mindful break from short video."
                }
                Triple("Shorts limit reached", body, "Shorts")
            }
        }
    }
}
