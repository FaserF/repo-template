// SPDX-License-Identifier: MIT
package de.faserf.notify.escalation

import de.faserf.notify.EscalationPreset
import de.faserf.notify.EscalationSpec
import de.faserf.notify.EscalationTier

/** Configuration for a 4-tier progressive escalation preset. */
data class PresetConfig(
    val preset: EscalationPreset,
    val maxSnoozes: Int,
    val repromptIntervalsSeconds: List<Int>,
    val criticalHoldToDismissMs: Long,
    val startsAtTier: EscalationTier,
    val requireAckAtCritical: Boolean,
)

/**
 * Deterministic 4-tier escalation FSM:
 * `AMBIENT` -> `STANDARD` -> `NAGGING` -> `CRITICAL_OVERLAY`.
 */
object EscalationEngine {
    val presetConfigs: Map<EscalationPreset, PresetConfig> = mapOf(
        EscalationPreset.DEFAULT to PresetConfig(
            preset = EscalationPreset.DEFAULT,
            maxSnoozes = 3,
            repromptIntervalsSeconds = listOf(600, 300, 180),
            criticalHoldToDismissMs = 0L,
            startsAtTier = EscalationTier.STANDARD,
            requireAckAtCritical = false,
        ),
        EscalationPreset.SHORTS_AGGRESSIVE to PresetConfig(
            preset = EscalationPreset.SHORTS_AGGRESSIVE,
            maxSnoozes = 1,
            repromptIntervalsSeconds = listOf(120, 60, 45),
            criticalHoldToDismissMs = 3_000L,
            startsAtTier = EscalationTier.NAGGING,
            requireAckAtCritical = true,
        ),
        EscalationPreset.EYE_CARE_FIRM to PresetConfig(
            preset = EscalationPreset.EYE_CARE_FIRM,
            maxSnoozes = 2,
            repromptIntervalsSeconds = listOf(300, 180, 90),
            criticalHoldToDismissMs = 2_000L,
            startsAtTier = EscalationTier.STANDARD,
            requireAckAtCritical = true,
        ),
        EscalationPreset.STAND_UP_GENTLE_TO_FIRM to PresetConfig(
            preset = EscalationPreset.STAND_UP_GENTLE_TO_FIRM,
            maxSnoozes = 3,
            repromptIntervalsSeconds = listOf(480, 240, 120),
            criticalHoldToDismissMs = 1_500L,
            startsAtTier = EscalationTier.AMBIENT,
            requireAckAtCritical = false,
        ),
    )

    fun initial(preset: EscalationPreset): EscalationSpec {
        val cfg = presetConfigs.getValue(preset)
        return EscalationSpec(
            tier = cfg.startsAtTier,
            preset = preset,
            stepIndex = 0,
            snoozeCount = 0,
            maxSnoozes = cfg.maxSnoozes,
            holdToDismissMs = if (cfg.startsAtTier == EscalationTier.CRITICAL_OVERLAY) cfg.criticalHoldToDismissMs else 0L,
            repromptAfterSeconds = cfg.repromptIntervalsSeconds.firstOrNull() ?: 0,
            requireAck = cfg.requireAckAtCritical && cfg.startsAtTier == EscalationTier.CRITICAL_OVERLAY,
        )
    }

    /** Escalate one step due to an ignored prompt or expired reprompt timer. */
    fun escalate(current: EscalationSpec): EscalationSpec {
        val cfg = presetConfigs.getValue(current.preset)
        val nextStep = current.stepIndex + 1
        val nextTier = when (current.tier) {
            EscalationTier.AMBIENT -> EscalationTier.STANDARD
            EscalationTier.STANDARD -> EscalationTier.NAGGING
            EscalationTier.NAGGING -> EscalationTier.CRITICAL_OVERLAY
            EscalationTier.CRITICAL_OVERLAY -> EscalationTier.CRITICAL_OVERLAY
        }
        val reprompt = cfg.repromptIntervalsSeconds.getOrElse(nextStep) {
            cfg.repromptIntervalsSeconds.lastOrNull() ?: 60
        }
        return current.copy(
            tier = nextTier,
            stepIndex = nextStep,
            holdToDismissMs = if (nextTier == EscalationTier.CRITICAL_OVERLAY) cfg.criticalHoldToDismissMs else 0L,
            repromptAfterSeconds = reprompt,
            requireAck = cfg.requireAckAtCritical && nextTier == EscalationTier.CRITICAL_OVERLAY,
        )
    }

    /** Record a snooze attempt. When snooze cap is exceeded, escalates directly to [EscalationTier.CRITICAL_OVERLAY]. */
    fun snooze(current: EscalationSpec): EscalationSpec {
        val cfg = presetConfigs.getValue(current.preset)
        val nextSnooze = current.snoozeCount + 1
        if (nextSnooze > cfg.maxSnoozes) {
            return current.copy(
                tier = EscalationTier.CRITICAL_OVERLAY,
                snoozeCount = nextSnooze,
                stepIndex = current.stepIndex + 1,
                holdToDismissMs = cfg.criticalHoldToDismissMs,
                repromptAfterSeconds = cfg.repromptIntervalsSeconds.lastOrNull() ?: 60,
                requireAck = cfg.requireAckAtCritical,
            )
        }
        val reprompt = cfg.repromptIntervalsSeconds.getOrElse(nextSnooze - 1) { 300 }
        return current.copy(
            snoozeCount = nextSnooze,
            repromptAfterSeconds = reprompt,
        )
    }

    fun canSnooze(current: EscalationSpec): Boolean = current.snoozeCount < current.maxSnoozes

    /** Returns true when a Phone should escalate beyond native OS NotificationManager to an overlay. */
    fun requiresPhoneOverlay(spec: EscalationSpec?, osSupportsPersistentNagging: Boolean = false): Boolean {
        if (spec == null) return false
        return when (spec.tier) {
            EscalationTier.CRITICAL_OVERLAY -> true
            EscalationTier.NAGGING -> !osSupportsPersistentNagging
            EscalationTier.AMBIENT, EscalationTier.STANDARD -> false
        }
    }
}
