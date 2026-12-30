// SPDX-License-Identifier: MIT
package de.faserf.common

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CalendarAllowlistMatcherTest {
    @Test
    fun `email allowlist matches primary account calendar and normalized HA entity`() {
        val allow = "user@example.com"
        assertTrue(CalendarAllowlistMatcher.matches(allow, listOf("user@example.com", "Personal"), isPrimaryAccountCalendar = true))
        assertFalse(CalendarAllowlistMatcher.matches(allow, listOf("user@example.com", "Holidays in Germany"), isPrimaryAccountCalendar = false))
        assertTrue(CalendarAllowlistMatcher.matches(allow, listOf("calendar.user_example_com", "Primary")))
        assertFalse(CalendarAllowlistMatcher.matches(allow, listOf("calendar.birthdays", "Birthdays")))
        assertFalse(CalendarAllowlistMatcher.matches(allow, listOf("calendar.work", "Work")))
    }

    @Test
    fun `blank allowlist falls back to default utility exclusions`() {
        assertFalse(CalendarAllowlistMatcher.matches("", listOf("calendar.workday_sensor", "Workday")))
        assertFalse(CalendarAllowlistMatcher.matches("", listOf("calendar.feiertage", "Feiertage")))
        assertTrue(CalendarAllowlistMatcher.matches("", listOf("calendar.family", "Family")))
    }
}
