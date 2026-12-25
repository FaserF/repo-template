// SPDX-License-Identifier: MIT
package de.faserf.notify

import de.faserf.notify.eyecare.CircadianEyeCareEngine
import de.faserf.notify.eyecare.EyeCareConfig
import de.faserf.notify.eyecare.MindfulSessionTracker
import de.faserf.notify.eyecare.MindfulTickInput
import de.faserf.notify.insights.LauncherEnrichmentProfile
import de.faserf.notify.insights.LauncherInsightDistiller
import de.faserf.notify.snooze.SnoozePreset
import de.faserf.notify.snooze.TopicSnoozeLedger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime

class EyeCareAndSnoozeTest {
    @Test
    fun snoozeLedgerRespectsRestOfDayOneWeekAndNeverMutesUrgentOrCritical() {
        val zone = ZoneId.of("Europe/Berlin")
        val evening = ZonedDateTime.of(2026, 12, 25, 20, 0, 0, 0, zone).toInstant().toEpochMilli()
        val ledger = TopicSnoozeLedger(clockMs = { evening }, zoneProvider = { zone })

        val normalEnv = NotificationEnvelope(id = "n1", topic = "eye_care", triageTier = TriageTier.AMBIENT, title = "Break")
        val urgentEnv = NotificationEnvelope(id = "u1", topic = "eye_care", triageTier = TriageTier.URGENT, title = "Doorbell")
        val criticalEnv = NotificationEnvelope(id = "c1", topic = "eye_care", triageTier = TriageTier.CRITICAL, title = "Water Leak")

        assertTrue(normalEnv.allowSnooze)
        assertFalse(urgentEnv.allowSnooze)
        assertFalse(criticalEnv.allowSnooze)

        val daySnooze = ledger.snooze("eye_care", SnoozePreset.REST_OF_DAY, nowMs = evening)
        val expectedMorning = ZonedDateTime.of(2026, 12, 26, 6, 30, 0, 0, zone).toInstant().toEpochMilli()
        assertEquals(expectedMorning, daySnooze.untilMs)
        assertTrue(ledger.isSnoozed(normalEnv, evening + 60_000L))
        assertFalse(ledger.isSnoozed(urgentEnv, evening + 60_000L))
        assertFalse(ledger.isSnoozed(criticalEnv, evening + 60_000L))
        assertFalse(ledger.isSnoozed(normalEnv, expectedMorning + 1_000L))

        val lateNight = ZonedDateTime.of(2026, 12, 26, 2, 0, 0, 0, zone).toInstant().toEpochMilli()
        val lateSnooze = ledger.snooze("tips", SnoozePreset.REST_OF_DAY, nowMs = lateNight)
        assertTrue(lateSnooze.untilMs - lateNight >= 6L * 3_600_000L)

        val weekSnooze = ledger.snooze("media_rec", SnoozePreset.ONE_WEEK, nowMs = evening)
        assertEquals(evening + 7L * 86_400_000L, weekSnooze.untilMs)
        // `eye_care` was pruned automatically when checked past expiry above.
        assertEquals(2, ledger.activeSnoozes(evening).size)

        val encoded = ledger.toJson(evening).toString()
        val reloaded = TopicSnoozeLedger(clockMs = { evening }, zoneProvider = { zone })
        reloaded.loadFromJson(encoded, evening)
        assertTrue(reloaded.isTopicSnoozed("media_rec", evening + 86_400_000L))
    }

    @Test
    fun circadianCurveProgressesSmoothlyAndHonorsCinemaPause() {
        val cfg = EyeCareConfig(enabled = true, windDownEnabled = true, readingComfortEnabled = true)
        val day = CircadianEyeCareEngine.evaluate(cfg, 13, 0, nowMs = 1_000L, isDarkOutside = false)
        assertFalse(day.active)
        assertEquals(6500, day.kelvin)

        val evening = CircadianEyeCareEngine.evaluate(cfg, 19, 30, nowMs = 1_000L, isDarkOutside = true)
        assertTrue(evening.active)
        assertEquals(3800, evening.kelvin)
        assertEquals(0f, evening.extraDimFraction, 0.001f)
        assertEquals(1.0f, evening.readingScaleMultiplier, 0.001f)

        val night = CircadianEyeCareEngine.evaluate(cfg, 22, 15, nowMs = 1_000L, isDarkOutside = true)
        assertEquals(3000, night.kelvin)
        assertEquals(0.12f, night.extraDimFraction, 0.001f)
        assertEquals(1.10f, night.readingScaleMultiplier, 0.001f)

        val windDown = CircadianEyeCareEngine.evaluate(cfg, 23, 55, nowMs = 1_000L, isDarkOutside = true)
        assertEquals(2400, windDown.kelvin)
        assertEquals(0.25f, windDown.extraDimFraction, 0.001f)
        assertTrue(windDown.grayscaleRequested)
        assertTrue(windDown.overlayArgb != 0)

        val paused = CircadianEyeCareEngine.evaluate(
            cfg.copy(cinemaPauseUntilMs = 10_000L),
            23,
            55,
            nowMs = 5_000L,
            isDarkOutside = true,
        )
        assertFalse(paused.active)
        assertTrue(paused.cinemaPaused)
        assertEquals(0, paused.overlayArgb)

        val argb = CircadianEyeCareEngine.computeOverlayArgb(2400, 0.55f, maxOverlayAlpha = 0.72f)
        val alpha = (argb ushr 24) and 0xFF
        assertTrue(alpha <= (0.72f * 255f + 1f).toInt())
    }

    @Test
    fun mindfulSessionTrackerEnforcesNaturalBreakCooldownAndHaVentilation() {
        val ledger = TopicSnoozeLedger()
        val tracker = MindfulSessionTracker(isTv = true, baseLimitMinutes = 90, snoozeLedger = ledger)
        val min = 60_000L
        var now = 1_000_000L
        var lastReminder: NotificationEnvelope? = null

        repeat(95) { step ->
            val res = tracker.tick(
                MindfulTickInput(nowMs = now, dayKey = "2026-12-25", isInteractive = true, naturalBreakSignal = false),
                breakRemindersEnabled = true,
                dot202020Enabled = true,
            )
            if (res.reminder != null) lastReminder = res.reminder
            now += min
        }
        assertNull(lastReminder)

        val natural = tracker.tick(
            MindfulTickInput(
                nowMs = now,
                dayKey = "2026-12-25",
                isInteractive = true,
                naturalBreakSignal = true,
                haSuggestsVentilation = true,
                german = true,
            ),
            breakRemindersEnabled = true,
            dot202020Enabled = false,
        )
        assertNotNull(natural.reminder)
        assertTrue(natural.reminder?.message?.contains("durchlüften") == true)
        assertEquals(TriageTier.AMBIENT, natural.reminder?.triageTier)
        tracker.onDismissed(now)

        // Cooldown: 30 minutes later must NOT fire again.
        now += 30 * min
        val suppressed = tracker.tick(
            MindfulTickInput(nowMs = now, dayKey = "2026-12-25", isInteractive = true, naturalBreakSignal = true),
            breakRemindersEnabled = true,
            dot202020Enabled = false,
        )
        assertNull(suppressed.reminder)
    }

    @Test
    fun insightDistillerFiltersNoiseRedactsSecretsAndParsesEnrichment() {
        val distiller = LauncherInsightDistiller(deviceId = "tv-1", deviceRole = "tv")
        assertFalse(distiller.recordTemporalRoutine("com.android.systemui", 120, 4, 21))
        assertFalse(distiller.recordTemporalRoutine("org.jellyfin.mobile", 12, 4, 21))
        assertFalse(distiller.recordMediaTaste("watch", "Short", 2, 4, 21))
        assertTrue(distiller.recordMediaTaste("preset_selected", "movie_night", 0, 4, 21))
        val fakeToken = "sk-" + "secret1234567890"
        assertTrue(distiller.recordActiveContext("search", "anime $fakeToken", 4, 21))
        assertFalse(distiller.recordActiveContext("search", "12345", 4, 21))
        distiller.recordWellnessFeedback("snoozed_week", 92, 4, 22, ttlDays = 7)

        val batch = distiller.drainBatchJson()
        assertNotNull(batch)
        val raw = batch!!.toString()
        assertFalse(raw.contains(fakeToken))
        assertTrue(raw.contains("[REDACTED]"))
        assertEquals(3, batch.getJSONArray("items").length())

        val now = Instant.now().toEpochMilli()
        val profile = LauncherEnrichmentProfile.fromJson(
            org.json.JSONObject(
                """{"adaptive_break_offset_min":20,"active_topic_snoozes":{"eye_care":${now + 60_000}},"boosted_providers":["MEDIA_CONTINUITY_AI"],"preferred_evening_preset":"movie_night"}""",
            ),
            nowMs = now,
        )
        assertEquals(20, profile.adaptiveBreakOffsetMin)
        assertTrue(profile.activeTopicSnoozes.containsKey("eye_care"))
        assertEquals("movie_night", profile.preferredEveningPreset)
    }
}
