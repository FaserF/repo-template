// SPDX-License-Identifier: MIT
package de.faserf.notify

import de.faserf.notify.escalation.EscalationEngine
import de.faserf.notify.mesh.NotificationSyncLedger
import de.faserf.notify.redroid.RawOsAction
import de.faserf.notify.redroid.RawOsNotification
import de.faserf.notify.redroid.RedroidNotificationTranslator
import de.faserf.notify.wellbeing.PresenceSuppression
import de.faserf.notify.wellbeing.WellbeingKind
import de.faserf.notify.wellbeing.WellbeingReminderEngine
import de.faserf.notify.wellbeing.WellbeingReminderState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationV2PlatformTest {
    @Test
    fun escalationPresetReachesCriticalAfterSnoozeCap() {
        var spec = EscalationEngine.initial(EscalationPreset.SHORTS_AGGRESSIVE)
        assertEquals(EscalationTier.NAGGING, spec.tier)
        spec = EscalationEngine.snooze(spec)
        assertEquals(1, spec.snoozeCount)
        assertEquals(EscalationTier.NAGGING, spec.tier)
        spec = EscalationEngine.snooze(spec)
        assertEquals(EscalationTier.CRITICAL_OVERLAY, spec.tier)
        assertTrue(spec.holdToDismissMs >= 3_000L)
        assertTrue(EscalationEngine.requiresPhoneOverlay(spec))
    }

    @Test
    fun wellbeingRespectsPresenceSuppressionAndEscalates() {
        val initial = WellbeingReminderState(kind = WellbeingKind.STAND_UP, intervalMinutes = 50, elapsedMinutes = 45)
        val suppressed = WellbeingReminderEngine.evaluateTick(initial, 10, nowMs = 1000L, suppression = PresenceSuppression(cinema = true))
        assertNull(suppressed.triggeredEnvelope)
        assertEquals("presence_suppressed", suppressed.suppressedReason)

        val due = WellbeingReminderEngine.evaluateTick(initial, 10, nowMs = 2000L, isGerman = true)
        assertNotNull(due.triggeredEnvelope)
        assertEquals("wellbeing", due.triggeredEnvelope!!.topic)
        assertEquals(NotificationSource.WELLBEING, due.triggeredEnvelope!!.source)

        val acked = WellbeingReminderEngine.acknowledgeBreak(due.state, nowMs = 3000L)
        assertEquals(0, acked.elapsedMinutes)
        assertEquals(1, acked.consecutiveDoneCount)
        assertEquals(0L, acked.cooldownUntilMs)

        // Hold-to-Dismiss minCooldownMinutes enforces cooldown even on first dismiss
        val holdAcked = WellbeingReminderEngine.acknowledgeBreak(due.state, nowMs = 3_000L, minCooldownMinutes = 30)
        assertEquals(0, holdAcked.elapsedMinutes)
        assertEquals(3_000L + 30 * 60_000L, holdAcked.cooldownUntilMs)
        val holdSuppressed = WellbeingReminderEngine.evaluateTick(holdAcked, 60, nowMs = 10 * 60_000L)
        assertNull(holdSuppressed.triggeredEnvelope)
        assertEquals("cooldown", holdSuppressed.suppressedReason)

        // Second & third Done within 3h trigger progressive anti-nag cooldown (maxOf with minCooldownMinutes)
        val acked2 = WellbeingReminderEngine.acknowledgeBreak(acked, nowMs = 60_000L, minCooldownMinutes = 30)
        assertEquals(2, acked2.consecutiveDoneCount)
        assertTrue(acked2.cooldownUntilMs >= 60_000L + 75 * 60_000L)
        val suppressedCd = WellbeingReminderEngine.evaluateTick(acked2, 60, nowMs = 120_000L)
        assertNull(suppressedCd.triggeredEnvelope)
        assertEquals("cooldown", suppressedCd.suppressedReason)

        val acked3 = WellbeingReminderEngine.acknowledgeBreak(acked2, nowMs = 120_000L)
        assertEquals(3, acked3.consecutiveDoneCount)
        assertTrue(acked3.cooldownUntilMs >= 120_000L + 120 * 60_000L)

        // Reprompt cooldown prevents re-firing every tick while already due
        val repromptBlocked = WellbeingReminderEngine.evaluateTick(due.state, 1, nowMs = 32_000L)
        assertNull(repromptBlocked.triggeredEnvelope)
        assertEquals("reprompt_cooldown", repromptBlocked.suppressedReason)

        // Snooze ALWAYS honors full duration even at CRITICAL_OVERLAY
        val critical = due.state.copy(escalation = EscalationEngine.initial(EscalationPreset.EYE_CARE_FIRM).copy(tier = EscalationTier.CRITICAL_OVERLAY, snoozeCount = 2, maxSnoozes = 2))
        val snoozed = WellbeingReminderEngine.snoozeReminder(critical, nowMs = 10_000L, snoozeMinutes = 5)
        assertEquals(10_000L + 5 * 60_000L, snoozed.snoozeUntilMs)
        assertEquals("snoozed", WellbeingReminderEngine.evaluateTick(snoozed, 1, nowMs = 60_000L).suppressedReason)

        // Action ID parser
        assertEquals("ack" to WellbeingKind.STAND_UP, WellbeingReminderEngine.parseAction("wb:ack:stand_up"))
        assertEquals("snooze" to WellbeingKind.EYE_CARE_20_20_20, WellbeingReminderEngine.parseAction("wb:snooze:eye_care_20_20_20"))
        assertNull(WellbeingReminderEngine.parseAction("invalid"))
    }

    @Test
    fun redroidTranslatorRoundtripsActionsAndFiltersMuted() {
        val raw = RawOsNotification(
            osKey = "0|com.example|1",
            deviceId = "redroid-testbed",
            packageName = "com.example.chat",
            appName = "Chat",
            title = "Alex",
            text = "Are you free tomorrow evening for dinner?",
            importance = 4,
            actions = listOf(RawOsAction(id = "r1", label = "Reply", hasRemoteInput = true, replyHint = "Type reply")),
        )
        assertNull(RedroidNotificationTranslator.toEnvelope(raw, mutedPackages = setOf("com.example.chat")))
        val env = RedroidNotificationTranslator.toEnvelope(raw)!!
        assertEquals(NotificationSource.REDROID, env.source)
        assertEquals("redroid-testbed", env.sourceDeviceId)
        assertTrue(env.actions.first().isInlineReply)

        val roundtrip = NotificationEnvelope.fromJson(env.toJsonString())
        assertEquals(NotificationSource.REDROID, roundtrip.source)
        val cmd = RedroidNotificationTranslator.toRoundtripCommand(roundtrip, "reply", "redroid:r1", "Sure, 7pm works great!")!!
        assertEquals("redroid-testbed", cmd.targetDeviceId)
        assertEquals("r1", cmd.actionId)
        assertEquals("Sure, 7pm works great!", cmd.replyText)
    }

    @Test
    fun syncLedgerDedupesSoftDismissesAndPurgesAfterSevenDays() {
        val ledger = NotificationSyncLedger()
        val env = NotificationEnvelope(
            id = "n1",
            meshDedupKey = "msg:123",
            title = "Promo",
            message = "20% off today",
            originOsKeys = mapOf("pixel" to "k1"),
        )
        ledger.upsert(env, nowMs = 1_000L)
        val merged = ledger.upsert(env.copy(originOsKeys = mapOf("windows" to "w1")), nowMs = 2_000L)
        assertEquals(2, merged.occurrenceCount)
        assertEquals(setOf("pixel", "windows"), merged.originOsKeys.keys)

        ledger.dismissByAi("msg:123", nowMs = 3_000L)
        assertEquals(1, ledger.listByTab("dismissed", nowMs = 4_000L).size)
        val restore = ledger.restore("msg:123")!!
        assertTrue(restore.recordNegativeWeight)
        assertEquals(1, ledger.listByTab("active", nowMs = 5_000L).size)

        val userDismiss = ledger.dismissByUser("msg:123", nowMs = 10_000L)!!
        assertEquals(setOf("pixel", "windows"), userDismiss.cancelOriginOsKeys.keys)
        val purged = ledger.purgeExpired(nowMs = 10_000L + NotificationSyncLedger.SEVEN_DAYS_MS + 1L)
        assertEquals(1, purged)
        assertEquals(0, ledger.listByTab("dismissed", nowMs = 20_000L + NotificationSyncLedger.SEVEN_DAYS_MS).size)
    }
}
