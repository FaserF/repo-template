// SPDX-License-Identifier: MIT
package de.faserf.notify

import de.faserf.notify.focus.AndroidDndFilterMode
import de.faserf.notify.focus.FocusDndConfig
import de.faserf.notify.focus.FocusDndEngine
import de.faserf.notify.focus.FocusDndOverride
import de.faserf.notify.focus.FocusMode
import de.faserf.notify.focus.GermanHolidayCalendar
import de.faserf.notify.focus.RepeatUrgencyGate
import de.faserf.notify.focus.ScheduledSummaryItem
import de.faserf.notify.wellbeing.PresenceSuppression
import de.faserf.notify.wellbeing.WellbeingKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

class FocusDndEngineTest {
    private val berlin = ZoneId.of("Europe/Berlin")

    @Test
    fun easterAndGermanHolidaysCoverAllRegionsAndHybridHaOverride() {
        assertEquals(LocalDate.of(2026, 4, 5), GermanHolidayCalendar.easterSunday(2026))
        assertEquals(LocalDate.of(2025, 4, 20), GermanHolidayCalendar.easterSunday(2025))
        assertEquals("DE-ALL", GermanHolidayCalendar.normalizeRegion(null))
        assertEquals("DE-BY", GermanHolidayCalendar.normalizeRegion("by"))
        assertEquals("DE-NW", GermanHolidayCalendar.normalizeRegion("de_nw"))
        assertEquals("DE-ALL", GermanHolidayCalendar.normalizeRegion("DE-ZZ"))
        assertEquals(17, GermanHolidayCalendar.REGION_LABELS.size)

        val nationwide = GermanHolidayCalendar.holidaysForYear(2026, "DE-ALL")
        assertEquals(9, nationwide.size)
        assertEquals("Tag der Arbeit", nationwide[LocalDate.of(2026, 5, 1)])

        val saxony = GermanHolidayCalendar.holidaysForYear(2026, "DE-SN")
        assertEquals("Reformationstag", saxony[LocalDate.of(2026, 10, 31)])
        assertEquals("Buß- und Bettag", saxony[LocalDate.of(2026, 11, 18)])

        val bavaria = GermanHolidayCalendar.holidaysForYear(2026, "DE-BY")
        assertTrue(bavaria.containsKey(LocalDate.of(2026, 1, 6)))
        assertTrue(bavaria.containsKey(LocalDate.of(2026, 8, 15)))
        assertTrue(bavaria.containsKey(LocalDate.of(2026, 11, 1)))

        val customHa = LocalDate.of(2026, 6, 15)
        val (isHol, name) = GermanHolidayCalendar.isHolidayHybrid(customHa, "DE-ALL", setOf(customHa))
        assertTrue(isHol)
        assertEquals("Home Assistant Holiday", name)
    }

    @Test
    fun configDefaultsRemainOptInAndRoundTripJson() {
        val defaults = FocusDndConfig()
        assertFalse(defaults.enabled)
        assertEquals("DE-ALL", defaults.holidayRegion)
        assertFalse(defaults.scheduledSummaryEnabled)
        assertEquals(listOf("20:00"), defaults.scheduledSummaryTimes)

        val custom = defaults.copy(
            enabled = true,
            defaultFocusMode = FocusMode.SLEEP,
            holidayRegion = "DE-BY",
            androidFilterMode = AndroidDndFilterMode.ALARMS,
            optedOutDevices = setOf("tv-living"),
            scheduledSummaryEnabled = true,
            scheduledSummaryTimes = listOf("08:30", "20:00"),
        )
        val restored = FocusDndConfig.fromJson(custom.toJson())
        assertEquals(custom, restored)
    }

    @Test
    fun scheduleEvaluatesWeekdayWeekendHolidayEveAndWindDown() {
        val cfg = FocusDndConfig(enabled = true, holidayRegion = "DE-ALL", windDownMinutes = 30)

        // Tue 22:15 -> wind-down (15 min until 22:30).
        val tueWindDown = ZonedDateTime.of(2026, 5, 5, 22, 15, 0, 0, berlin).toInstant()
        val sWind = FocusDndEngine.evaluate(cfg, nowUtc = tueWindDown)
        assertFalse(sWind.active)
        assertTrue(sWind.inWindDown)
        assertEquals(15, sWind.minutesUntilStart)
        assertTrue(sWind.visualCalmActive)
        assertFalse(sWind.calmHomeActive)
        assertEquals(FocusMode.OFF, sWind.focusMode)

        // Tue 23:00 -> active weekday.
        val tueNight = ZonedDateTime.of(2026, 5, 5, 23, 0, 0, 0, berlin).toInstant()
        val sNight = FocusDndEngine.evaluate(cfg, nowUtc = tueNight)
        assertTrue(sNight.active)
        assertEquals("schedule_weekday", sNight.reason)
        assertEquals(FocusMode.DND, sNight.focusMode)
        assertTrue(sNight.calmHomeActive)

        // Wed 06:30 -> still inside Tue night's overnight window.
        val wedEarly = ZonedDateTime.of(2026, 5, 6, 6, 30, 0, 0, berlin).toInstant()
        val sEarly = FocusDndEngine.evaluate(cfg, nowUtc = wedEarly)
        assertTrue(sEarly.active)
        assertEquals("schedule_weekday", sEarly.reason)

        // Thu 2026-04-30 23:00 (eve of Tag der Arbeit) -> weekend window starts 23:59, so NOT active yet.
        val holidayEve = ZonedDateTime.of(2026, 4, 30, 23, 0, 0, 0, berlin).toInstant()
        val sEve = FocusDndEngine.evaluate(cfg, nowUtc = holidayEve)
        assertFalse(sEve.active)
        assertTrue(sEve.holidayTomorrow)
        assertEquals("Tag der Arbeit", sEve.holidayNameTomorrow)

        // Fri 2026-05-01 08:30 -> still inside holiday-eve overnight window ending 09:00.
        val holidayMorning = ZonedDateTime.of(2026, 5, 1, 8, 30, 0, 0, berlin).toInstant()
        val sHolMorning = FocusDndEngine.evaluate(cfg, nowUtc = holidayMorning)
        assertTrue(sHolMorning.active)
        assertEquals("schedule_holiday_eve", sHolMorning.reason)
        assertTrue(sHolMorning.holidayToday)
    }

    @Test
    fun overridesDeviceOptOutBypassReconcileAndCalmHomePauseWork() {
        val cfg = FocusDndConfig(enabled = true, optedOutDevices = setOf("tv-1"), mindfulPauseSeconds = 4)
        val dayInstant = ZonedDateTime.of(2026, 5, 5, 14, 0, 0, 0, berlin).toInstant()
        val ov = FocusDndOverride(
            mode = "force_on",
            expiresAtMs = dayInstant.toEpochMilli() + 3_600_000L,
            reason = "manual_on_1h",
            originDeviceId = "phone-1",
            originDeviceName = "Pixel 10 Pro",
            focusMode = FocusMode.WORK,
        )
        val active = FocusDndEngine.evaluate(cfg, override = ov, nowUtc = dayInstant, seq = 3L)
        assertTrue(active.active)
        assertEquals(FocusMode.WORK, active.focusMode)
        assertEquals("Pixel 10 Pro", active.sourceDeviceName)

        val optedOut = FocusDndEngine.evaluate(cfg, override = ov, nowUtc = dayInstant, deviceId = "tv-1")
        assertFalse(optedOut.active)
        assertTrue(optedOut.deviceOptedOut)
        assertEquals("device_opt_out", optedOut.reason)

        assertTrue(FocusDndEngine.reconcileRemote(1L, 100L, 2L, 50L))
        assertTrue(FocusDndEngine.reconcileRemote(2L, 100L, 2L, 150L))
        assertFalse(FocusDndEngine.reconcileRemote(2L, 200L, 2L, 150L))
        assertFalse(FocusDndEngine.reconcileRemote(3L, 10L, 2L, 999L))

        assertTrue(FocusDndEngine.shouldBypass("security", 1, cfg))
        assertTrue(FocusDndEngine.shouldBypass("general", 5, cfg))
        assertFalse(FocusDndEngine.shouldBypass("social", 3, cfg))

        val pauseNow = FocusDndEngine.evaluateMindfulPause("app.social", active, cfg, 1_000L, 0L)
        assertTrue(pauseNow.shouldPause)
        assertEquals(4, pauseNow.pauseSeconds)

        val pauseCooldown = FocusDndEngine.evaluateMindfulPause("app.social", active, cfg, 1_000L, 11_000L)
        assertFalse(pauseCooldown.shouldPause)
        assertEquals(10, pauseCooldown.cooldownRemainingSec)
    }

    @Test
    fun scheduledSummaryRepeatUrgencyAndWellbeingSuppression() {
        val slotTime = ZonedDateTime.of(2026, 12, 29, 20, 0, 15, 0, berlin)
        val key = FocusDndEngine.isScheduledSummaryDue(listOf("08:00", "20:00"), null, slotTime)
        assertEquals("2026-12-29@20:00", key)
        assertNull(FocusDndEngine.isScheduledSummaryDue(listOf("20:00"), key, slotTime))
        assertNull(FocusDndEngine.isScheduledSummaryDue(listOf("20:00"), null, slotTime.plusMinutes(1)))

        val bundle = FocusDndEngine.buildScheduledSummaryBundle(
            items = listOf(
                ScheduledSummaryItem("Chat", "social", "Hi", "Message", priority = 2, timestampMs = 100L),
                ScheduledSummaryItem("Mail", "work", "Report", "Ready", priority = 4, timestampMs = 200L),
                ScheduledSummaryItem("News", "social", "Update", "Brief", priority = 1, timestampMs = 300L),
            ),
            slotLabel = "20:00",
        )
        assertEquals(3, bundle.totalCount)
        assertEquals(2, bundle.groupCounts["social"])
        assertEquals("Report", bundle.highlights.first().title)
        assertNotNull(bundle.headline)

        val gate = RepeatUrgencyGate(maxHistory = 2)
        assertFalse(gate.shouldBreakThrough("Mom", 1_000L, 180, enabled = true))
        assertTrue(gate.shouldBreakThrough(" mom ", 60_000L, 180, enabled = true))
        assertFalse(gate.shouldBreakThrough("mom", 300_000L, 180, enabled = true))
        assertFalse(gate.shouldBreakThrough("dad", 301_000L, 180, enabled = false))

        val supDefault = PresenceSuppression(dndActive = true, dndPauseShorts = false)
        assertTrue(supDefault.suppresses(WellbeingKind.STAND_UP))
        assertTrue(supDefault.suppresses(WellbeingKind.EYE_CARE_20_20_20))
        assertTrue(supDefault.suppresses(WellbeingKind.HYDRATION_STRETCH))
        assertFalse(supDefault.suppresses(WellbeingKind.SHORTS_LIMIT))

        val supPauseShorts = PresenceSuppression(dndActive = true, dndPauseShorts = true)
        assertTrue(supPauseShorts.suppresses(WellbeingKind.SHORTS_LIMIT))
    }
}
