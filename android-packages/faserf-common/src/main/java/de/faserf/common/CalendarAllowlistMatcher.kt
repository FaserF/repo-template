// SPDX-License-Identifier: MIT
package de.faserf.common

import java.util.Locale

/**
 * Generic cross-device calendar allowlist matcher (zero hardcoded personal accounts).
 *
 * - When [allowlistCsv] is non-blank, ONLY matching calendars are permitted.
 *   Email-style tokens (e.g. `user@example.com`) match both Android's primary account calendar
 *   (when [isPrimaryAccountCalendar] is `true` or `null`) and normalized Home Assistant entity IDs
 *   (`calendar.user_example_com`).
 * - When [allowlistCsv] is blank, default utility exclusions (`workday`, `feiertag`, `sensor`)
 *   plus any [excludedCsv] tokens apply.
 */
object CalendarAllowlistMatcher {
    private val SPLIT_RE = Regex("[,;\\n]+")
    private val DEFAULT_EXCLUDED = listOf("workday", "feiertag", "sensor")

    fun parseCsv(csv: String): List<String> =
        csv.split(SPLIT_RE)
            .map { it.trim().lowercase(Locale.ROOT) }
            .filter { it.isNotEmpty() }
            .distinct()

    fun normalizeSlug(raw: String): String =
        raw.trim().lowercase(Locale.ROOT)
            .removePrefix("calendar.")
            .replace('@', '_')
            .replace('.', '_')
            .replace('-', '_')
            .replace(' ', '_')

    fun matches(
        allowlistCsv: String,
        candidates: List<String>,
        excludedCsv: String = "",
        isPrimaryAccountCalendar: Boolean? = null,
    ): Boolean {
        val cleanCandidates = candidates.map { it.trim().lowercase(Locale.ROOT) }.filter { it.isNotEmpty() }
        if (cleanCandidates.isEmpty()) return false
        val allow = parseCsv(allowlistCsv)
        val excluded = parseCsv(excludedCsv)

        if (allow.isNotEmpty()) {
            val matched = allow.any { token ->
                val isEmail = token.contains('@')
                val tokenSlug = normalizeSlug(token)
                cleanCandidates.any { cand ->
                    val candSlug = normalizeSlug(cand)
                    when {
                        cand == token -> !isEmail || isPrimaryAccountCalendar != false
                        candSlug == tokenSlug -> !isEmail || isPrimaryAccountCalendar != false
                        else -> false
                    }
                }
            }
            if (!matched) return false
            if (excluded.isNotEmpty() && excluded.any { ex -> cleanCandidates.any { it.contains(ex) || normalizeSlug(it) == normalizeSlug(ex) } }) {
                return false
            }
            return true
        }

        val allExcluded = DEFAULT_EXCLUDED + excluded
        return allExcluded.none { ex ->
            cleanCandidates.any { cand -> cand.contains(ex) || normalizeSlug(cand) == normalizeSlug(ex) }
        }
    }
}
