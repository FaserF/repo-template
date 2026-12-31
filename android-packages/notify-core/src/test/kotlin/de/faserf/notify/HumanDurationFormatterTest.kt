// SPDX-License-Identifier: MIT
package de.faserf.notify

import de.faserf.notify.wellbeing.WellbeingKind
import de.faserf.notify.wellbeing.WellbeingReminderEngine
import de.faserf.notify.wellbeing.WellbeingReminderState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HumanDurationFormatterTest {
    @Test
    fun formatsMinutesAndSwitchesToHoursAtSixty() {
        assertEquals("0 Min.", HumanDurationFormatter.formatMinutes(0, isGerman = true))
        assertEquals("0 min", HumanDurationFormatter.formatMinutes(0, isGerman = false))
        assertEquals("45 Min.", HumanDurationFormatter.formatMinutes(45, isGerman = true))
        assertEquals("45 min", HumanDurationFormatter.formatMinutes(45, isGerman = false))
        assertEquals("59 Min.", HumanDurationFormatter.formatMinutes(59, isGerman = true))
        assertEquals("1 Std.", HumanDurationFormatter.formatMinutes(60, isGerman = true))
        assertEquals("1 hr", HumanDurationFormatter.formatMinutes(60, isGerman = false))
        assertEquals("1 Std. 1 Min.", HumanDurationFormatter.formatMinutes(61, isGerman = true))
        assertEquals("1h 30m", HumanDurationFormatter.formatMinutes(90, isGerman = false))
        assertEquals("1 Std. 30 Min.", HumanDurationFormatter.formatMinutes(90, isGerman = true))
        assertEquals("2 Std.", HumanDurationFormatter.formatMinutes(120, isGerman = true))
        assertEquals("2 hrs", HumanDurationFormatter.formatMinutes(120, isGerman = false))
        assertEquals("2 Std. 5 Min.", HumanDurationFormatter.formatMinutes(125, isGerman = true))
    }

    @Test
    fun formatsVerboseAndSecondsAndElapsedContext() {
        assertEquals("1 Stunde", HumanDurationFormatter.formatMinutes(60, isGerman = true, verbose = true))
        assertEquals("2 hours", HumanDurationFormatter.formatMinutes(120, isGerman = false, verbose = true))
        assertEquals("45 Sek.", HumanDurationFormatter.formatSeconds(45, isGerman = true))
        assertEquals("45s", HumanDurationFormatter.formatSeconds(45, isGerman = false))
        assertEquals("30 Min.", HumanDurationFormatter.formatSeconds(1800, isGerman = true))
        assertEquals("1h 5m", HumanDurationFormatter.formatSeconds(3900, isGerman = false))
        assertEquals("seit 1 Std. 30 Min.", HumanDurationFormatter.formatElapsedContext(90, isGerman = true))
        assertEquals("for 1h 30m", HumanDurationFormatter.formatElapsedContext(90, isGerman = false))
    }

    @Test
    fun formatsCompactChipWithinAndroidSevenCharBudget() {
        assertEquals("45m", HumanDurationFormatter.formatCompactChip(45))
        assertEquals("1h", HumanDurationFormatter.formatCompactChip(60))
        assertEquals("1h30", HumanDurationFormatter.formatCompactChip(90))
        assertEquals("2h05", HumanDurationFormatter.formatCompactChip(125))
        assertEquals("20h", HumanDurationFormatter.formatCompactChip(1200))
        assertTrue(HumanDurationFormatter.formatCompactChip(99_999).length <= HumanDurationFormatter.MAX_CHIP_LENGTH)
    }

    @Test
    fun wellbeingEnvelopeUsesHoursAtAndAboveSixtyMinutes() {
        val state = WellbeingReminderState(
            kind = WellbeingKind.HYDRATION_STRETCH,
            intervalMinutes = 90,
            elapsedMinutes = 90,
            snoozeMinutes = 60,
        )
        val envDe = WellbeingReminderEngine.buildReminderEnvelope(state, nowMs = 1_000L, isGerman = true)
        assertTrue("Expected DE body to contain '1 Std. 30 Min.', got: ${envDe.message}", envDe.message.contains("1 Std. 30 Min."))
        assertEquals("1 Std.", envDe.actions.first { it.id.startsWith("wb:snooze:") }.label)

        val envEn = WellbeingReminderEngine.buildReminderEnvelope(state, nowMs = 1_000L, isGerman = false)
        assertTrue("Expected EN body to contain '1h 30m', got: ${envEn.message}", envEn.message.contains("1h 30m"))
        assertEquals("1 hr", envEn.actions.first { it.id.startsWith("wb:snooze:") }.label)
    }
}
