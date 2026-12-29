// SPDX-License-Identifier: MIT
package de.faserf.notify.focus

import java.time.DayOfWeek
import java.time.LocalDate

/**
 * Offline German public holiday engine covering all 9 nationwide holidays plus
 * state-specific holidays for all 16 Bundeslaender (`DE-ALL` and `DE-XX`), with
 * optional Home Assistant holiday date overrides.
 */
object GermanHolidayCalendar {
    val GERMAN_REGIONS: List<String> = listOf(
        "DE-ALL",
        "DE-BW",
        "DE-BY",
        "DE-BE",
        "DE-BB",
        "DE-HB",
        "DE-HH",
        "DE-HE",
        "DE-MV",
        "DE-NI",
        "DE-NW",
        "DE-RP",
        "DE-SL",
        "DE-SN",
        "DE-ST",
        "DE-SH",
        "DE-TH",
    )

    val REGION_LABELS: Map<String, String> = linkedMapOf(
        "DE-ALL" to "Germany (Nationwide)",
        "DE-BW" to "Baden-Württemberg",
        "DE-BY" to "Bayern",
        "DE-BE" to "Berlin",
        "DE-BB" to "Brandenburg",
        "DE-HB" to "Bremen",
        "DE-HH" to "Hamburg",
        "DE-HE" to "Hessen",
        "DE-MV" to "Mecklenburg-Vorpommern",
        "DE-NI" to "Niedersachsen",
        "DE-NW" to "Nordrhein-Westfalen",
        "DE-RP" to "Rheinland-Pfalz",
        "DE-SL" to "Saarland",
        "DE-SN" to "Sachsen",
        "DE-ST" to "Sachsen-Anhalt",
        "DE-SH" to "Schleswig-Holstein",
        "DE-TH" to "Thüringen",
    )

    /** Normalize a German holiday region code to canonical uppercase `DE-XX` form. */
    fun normalizeRegion(region: String?): String {
        val raw = region?.trim()?.uppercase()?.replace('_', '-').orEmpty()
        if (raw.isEmpty() || raw == "ALL" || raw == "DE") return "DE-ALL"
        val candidate = if (!raw.startsWith("DE-") && raw.length == 2) "DE-$raw" else raw
        return if (candidate in GERMAN_REGIONS) candidate else "DE-ALL"
    }

    /** Compute Easter Sunday for a Gregorian year using the Anonymous Gregorian Computus. */
    fun easterSunday(year: Int): LocalDate {
        val a = year % 19
        val b = year / 100
        val c = year % 100
        val d = b / 4
        val e = b % 4
        val f = (b + 8) / 25
        val g = (b - f + 1) / 3
        val h = (19 * a + b - d - g + 15) % 30
        val i = c / 4
        val k = c % 4
        val l = (32 + 2 * e + 2 * i - h - k) % 7
        val m = (a + 11 * h + 22 * l) / 451
        val month = (h + l - 7 * m + 114) / 31
        val day = ((h + l - 7 * m + 114) % 31) + 1
        return LocalDate.of(year, month, day)
    }

    private fun bussUndBettag(year: Int): LocalDate {
        val nov23 = LocalDate.of(year, 11, 23)
        // Wednesday strictly before November 23 (Saxony).
        val delta = ((nov23.dayOfWeek.value - DayOfWeek.WEDNESDAY.value) + 7) % 7
        return nov23.minusDays((if (delta == 0) 7 else delta).toLong())
    }

    /** Return a date-sorted map of German public holidays for [year] and [region]. */
    fun holidaysForYear(year: Int, region: String = "DE-ALL"): Map<LocalDate, String> {
        val reg = normalizeRegion(region)
        val state = if (reg == "DE-ALL") "" else reg.substring(3)
        val easter = easterSunday(year)

        val holidays = mutableMapOf(
            LocalDate.of(year, 1, 1) to "Neujahr",
            easter.minusDays(2) to "Karfreitag",
            easter.plusDays(1) to "Ostermontag",
            LocalDate.of(year, 5, 1) to "Tag der Arbeit",
            easter.plusDays(39) to "Christi Himmelfahrt",
            easter.plusDays(50) to "Pfingstmontag",
            LocalDate.of(year, 10, 3) to "Tag der Deutschen Einheit",
            LocalDate.of(year, 12, 25) to "1. Weihnachtstag",
            LocalDate.of(year, 12, 26) to "2. Weihnachtstag",
        )

        if (state in setOf("BW", "BY", "ST")) {
            holidays[LocalDate.of(year, 1, 6)] = "Heilige Drei Könige"
        }
        if (state in setOf("BE", "MV")) {
            holidays[LocalDate.of(year, 3, 8)] = "Internationaler Frauentag"
        }
        if (state in setOf("BW", "BY", "HE", "NW", "RP", "SL")) {
            holidays[easter.plusDays(60)] = "Fronleichnam"
        }
        if (state in setOf("BY", "SL")) {
            holidays[LocalDate.of(year, 8, 15)] = "Mariä Himmelfahrt"
        }
        if (state == "TH") {
            holidays[LocalDate.of(year, 9, 20)] = "Weltkindertag"
        }
        if (state in setOf("BB", "HB", "HH", "MV", "NI", "SN", "ST", "SH", "TH")) {
            holidays[LocalDate.of(year, 10, 31)] = "Reformationstag"
        }
        if (state in setOf("BW", "BY", "NW", "RP", "SL")) {
            holidays[LocalDate.of(year, 11, 1)] = "Allerheiligen"
        }
        if (state == "SN") {
            holidays[bussUndBettag(year)] = "Buß- und Bettag"
        }

        return holidays.toSortedMap()
    }

    /** Check whether [date] is a holiday using [haHolidays] first, then offline math. */
    fun isHolidayHybrid(
        date: LocalDate,
        region: String = "DE-ALL",
        haHolidays: Set<LocalDate> = emptySet(),
    ): Pair<Boolean, String?> {
        val offlineName = holidaysForYear(date.year, region)[date]
        if (haHolidays.contains(date)) {
            return true to (offlineName ?: "Home Assistant Holiday")
        }
        return if (offlineName != null) true to offlineName else false to null
    }
}
