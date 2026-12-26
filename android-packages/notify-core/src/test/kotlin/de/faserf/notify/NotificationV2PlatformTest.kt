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
