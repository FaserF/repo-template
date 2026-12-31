// SPDX-License-Identifier: MIT
package de.faserf.notify

/**
 * Centralized human-readable duration formatter shared across notifications,
 * Wellbeing reminders, Live Updates, and status-bar/AOD chips.
 *
 * Switches cleanly from minutes to hours at `>= 60` minutes so users never see
 * cryptic values like `90m` or `120 Min.` without context.
 */
object HumanDurationFormatter {
    const val MAX_CHIP_LENGTH = 7

    /**
     * Formats minutes for body text and UI labels.
     *
     * Examples (DE / EN):
     * - `0` -> `"0 Min."` / `"0 min"`
     * - `45` -> `"45 Min."` / `"45 min"`
     * - `60` -> `"1 Std."` / `"1 hr"` (verbose: `"1 Stunde"` / `"1 hour"`)
     * - `90` -> `"1 Std. 30 Min."` / `"1h 30m"`
     * - `120` -> `"2 Std."` / `"2 hrs"` (verbose: `"2 Stunden"` / `"2 hours"`)
     */
    fun formatMinutes(
        minutes: Int,
        isGerman: Boolean = false,
        verbose: Boolean = false,
    ): String {
        val safe = minutes.coerceAtLeast(0)
        if (safe < 60) {
            return if (isGerman) {
                if (verbose) "$safe Minute${if (safe == 1) "" else "n"}" else "$safe Min."
            } else {
                if (verbose) "$safe minute${if (safe == 1) "" else "s"}" else "$safe min"
            }
        }
        val hours = safe / 60
        val rem = safe % 60
        if (rem == 0) {
            return if (isGerman) {
                if (verbose) "$hours Stunde${if (hours == 1) "" else "n"}" else "$hours Std."
            } else {
                if (verbose) "$hours hour${if (hours == 1) "" else "s"}" else if (hours == 1) "1 hr" else "$hours hrs"
            }
        }
        return if (isGerman) {
            if (verbose) {
                "$hours Stunde${if (hours == 1) "" else "n"} $rem Minute${if (rem == 1) "" else "n"}"
            } else {
                "$hours Std. $rem Min."
            }
        } else {
            if (verbose) {
                "$hours hour${if (hours == 1) "" else "s"} $rem minute${if (rem == 1) "" else "s"}"
            } else {
                "${hours}h ${rem}m"
            }
        }
    }

    /**
     * Formats seconds cleanly: stays in seconds below 60 s, then delegates to [formatMinutes].
     *
     * Examples: `45` -> `"45 Sek."` / `"45s"`, `1800` -> `"30 Min."` / `"30 min"`, `3900` -> `"1 Std. 5 Min."` / `"1h 5m"`.
     */
    fun formatSeconds(seconds: Long, isGerman: Boolean = false): String {
        val safe = seconds.coerceAtLeast(0L)
        if (safe < 60L) {
            return if (isGerman) "$safe Sek." else "${safe}s"
        }
        val totalMinutes = ((safe + 30L) / 60L).toInt().coerceAtLeast(1)
        return formatMinutes(totalMinutes, isGerman = isGerman)
    }

    /**
     * Formats a compact status-bar / AOD Live Update pill strictly within Android 16's
     * 7-character `shortCriticalText` budget (no mid-word truncation).
     *
     * Examples: `45` -> `"45m"`, `60` -> `"1h"`, `90` -> `"1h30"`, `125` -> `"2h05"`, `1200` -> `"20h"`.
     */
    fun formatCompactChip(minutes: Int): String {
        val safe = minutes.coerceAtLeast(0)
        val raw = when {
            safe < 60 -> "${safe}m"
            safe % 60 == 0 -> "${safe / 60}h"
            else -> {
                val hours = safe / 60
                val rem = safe % 60
                val candidate = "${hours}h${rem.toString().padStart(2, '0')}"
                if (candidate.length <= MAX_CHIP_LENGTH) candidate else "${hours}h"
            }
        }
        return raw.take(MAX_CHIP_LENGTH)
    }

    /**
     * Formats an elapsed-time clause suitable for notification subtitles/explanations.
     *
     * Examples: `90` -> `"seit 1 Std. 30 Min."` (DE) / `"for 1h 30m"` (EN).
     */
    fun formatElapsedContext(minutes: Int, isGerman: Boolean = false): String {
        val dur = formatMinutes(minutes, isGerman = isGerman)
        return if (isGerman) "seit $dur" else "for $dur"
    }
}
