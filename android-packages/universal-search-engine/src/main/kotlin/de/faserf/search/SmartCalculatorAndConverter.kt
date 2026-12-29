// SPDX-License-Identifier: MIT
package de.faserf.search

import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.pow

data class QuickCalcResult(
    val expression: String,
    val formattedValue: String,
    val copyValue: String,
    val subtitle: String,
)

/**
 * Pure JVM inline calculator (`+ - * / % ^ ()`, German comma decimals) plus
 * instant unit conversions (distance, weight, temperature, storage, length) and
 * common offline currency reference estimates.
 */
object SmartCalculatorAndConverter {
    private val unitPattern = Regex(
        """^\s*(-?\d+(?:[.,]\d+)?)\s*(km|mi|m|cm|mm|in|inch|ft|kg|g|lb|lbs|oz|l|ml|gb|mb|tb|kb|°?c|°?f|eur|€|usd|\$|gbp|£|chf)\s+(?:in|to|nach|zu|=)\s*(km|mi|m|cm|mm|in|inch|ft|kg|g|lb|lbs|oz|l|ml|gb|mb|tb|kb|°?c|°?f|eur|€|usd|\$|gbp|£|chf)\s*$""",
        RegexOption.IGNORE_CASE,
    )

    private val eurPerUnit = mapOf(
        "eur" to 1.0,
        "usd" to 0.92,
        "gbp" to 1.17,
        "chf" to 1.06,
    )

    private val fmt = DecimalFormat("#,##0.####", DecimalFormatSymbols(Locale.GERMANY))

    private val directUrlPattern = Regex(
        """^(?:https?://\S+|localhost:\d{2,5}(?:/\S*)?|[a-z0-9-]+(?:\.[a-z0-9-]+)*\.(?:com|de|org|net|io|dev|app|ai|eu|co|uk|ch|at|gov|edu|tv|me)(?:/\S*)?)$""",
        RegexOption.IGNORE_CASE,
    )

    private val worldClockPattern = Regex(
        """^(?:time|clock|zeit|uhrzeit)\s+(?:in|im)\s+(.+)$""",
        RegexOption.IGNORE_CASE,
    )

    private val cityTimezones = mapOf(
        "berlin" to "Europe/Berlin",
        "munich" to "Europe/Berlin",
        "münchen" to "Europe/Berlin",
        "hamburg" to "Europe/Berlin",
        "vienna" to "Europe/Vienna",
        "wien" to "Europe/Vienna",
        "zurich" to "Europe/Zurich",
        "zürich" to "Europe/Zurich",
        "london" to "Europe/London",
        "paris" to "Europe/Paris",
        "madrid" to "Europe/Madrid",
        "rome" to "Europe/Rome",
        "rom" to "Europe/Rome",
        "amsterdam" to "Europe/Amsterdam",
        "new york" to "America/New_York",
        "nyc" to "America/New_York",
        "los angeles" to "America/Los_Angeles",
        "la" to "America/Los_Angeles",
        "san francisco" to "America/Los_Angeles",
        "chicago" to "America/Chicago",
        "toronto" to "America/Toronto",
        "tokyo" to "Asia/Tokyo",
        "tokio" to "Asia/Tokyo",
        "seoul" to "Asia/Seoul",
        "singapore" to "Asia/Singapore",
        "dubai" to "Asia/Dubai",
        "sydney" to "Australia/Sydney",
        "utc" to "UTC",
    )

    /** Fast check allowing math expressions (e.g. `2+2`) to bypass short-query app-only gating. */
    fun looksLikeMathExpression(rawQuery: String): Boolean {
        val q = rawQuery.trim().replace(',', '.').replace('×', '*').replace('÷', '/')
        if (q.length < 2) return false
        if (unitPattern.matches(q)) return true
        return q.any { it.isDigit() } &&
            q.any { it in "+-*/%^" } &&
            q.all { it.isDigit() || it in "+-*/%^(). " }
    }

    /** Detects a direct URL (`https://...`, `localhost:8080`, `github.com`) and returns a normalized URL. */
    fun parseDirectUrl(rawQuery: String): String? {
        val q = rawQuery.trim()
        if (q.length < 4 || q.contains(' ')) return null
        if (!directUrlPattern.matches(q)) return null
        return if (q.startsWith("http://", ignoreCase = true) || q.startsWith("https://", ignoreCase = true)) {
            q
        } else if (q.startsWith("localhost:", ignoreCase = true)) {
            "http://$q"
        } else {
            "https://$q"
        }
    }

    /** Offline world-clock answer for `time in <city>` / `zeit in <city>`. */
    fun evaluateWorldClock(rawQuery: String, german: Boolean = true): QuickCalcResult? {
        val match = worldClockPattern.matchEntire(rawQuery.trim()) ?: return null
        val cityRaw = match.groupValues[1].trim().lowercase(Locale.ROOT)
        val zoneIdStr = cityTimezones[cityRaw]
            ?: ZoneId.getAvailableZoneIds().firstOrNull { it.lowercase(Locale.ROOT).endsWith("/${cityRaw.replace(' ', '_')}") }
            ?: return null
        val zone = runCatching { ZoneId.of(zoneIdStr) }.getOrNull() ?: return null
        val now = ZonedDateTime.now(zone)
        val timeFmt = DateTimeFormatter.ofPattern("HH:mm", if (german) Locale.GERMANY else Locale.US)
        val dateFmt = DateTimeFormatter.ofPattern("EEE, dd.MM.", if (german) Locale.GERMANY else Locale.US)
        val timeStr = now.format(timeFmt)
        val cityLabel = cityRaw.replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.ROOT) else it.toString() }
        val subtitle = "$cityLabel · ${now.format(dateFmt)} · $zoneIdStr"
        return QuickCalcResult(rawQuery.trim(), timeStr, timeStr, subtitle)
    }

    fun evaluate(rawQuery: String): QuickCalcResult? {
        val q = rawQuery.trim()
        if (q.length < 2) return null
        evaluateWorldClock(q)?.let { return it }
        convertUnits(q)?.let { return it }
        val normalized = q.replace(',', '.').replace('×', '*').replace('÷', '/')
        if (!normalized.any { it in "+-*/%^" }) return null
        if (!normalized.any { it.isDigit() }) return null
        if (normalized.any { !it.isDigit() && it !in "+-*/%^(). " }) return null
        val value = runCatching { ExprParser(normalized).parse() }.getOrNull() ?: return null
        if (!value.isFinite()) return null
        val plain = formatNumber(value)
        return QuickCalcResult(q, plain, plain.replace('.', ','), "Rechner · Tippen zum Kopieren")
    }

    private fun convertUnits(query: String): QuickCalcResult? {
        val match = unitPattern.matchEntire(query) ?: return null
        val amount = match.groupValues[1].replace(',', '.').toDoubleOrNull() ?: return null
        val from = normalizeUnit(match.groupValues[2])
        val to = normalizeUnit(match.groupValues[3])
        if (from == to) return null

        val temp = convertTemperature(amount, from, to)
        if (temp != null) {
            val f = formatNumber(temp)
            val label = if (to == "c") "°C" else "°F"
            return QuickCalcResult(query, "$f $label", f, "Temperatur · Tippen zum Kopieren")
        }

        val linear = convertLinear(amount, from, to)
        if (linear != null) {
            val f = formatNumber(linear)
            return QuickCalcResult(query, "$f ${to.uppercase(Locale.ROOT)}", f, "Einheit · Tippen zum Kopieren")
        }

        val rateFrom = eurPerUnit[from]
        val rateTo = eurPerUnit[to]
        if (rateFrom != null && rateTo != null) {
            val converted = amount * rateFrom / rateTo
            val f = DecimalFormat("#,##0.00", DecimalFormatSymbols(Locale.GERMANY)).format(converted)
            return QuickCalcResult(query, "$f ${to.uppercase(Locale.ROOT)}", f, "Richtkurs (Offline) · Tippen zum Kopieren")
        }
        return null
    }

    private fun normalizeUnit(raw: String): String = when (raw.lowercase(Locale.ROOT).trim()) {
        "°c" -> "c"
        "°f" -> "f"
        "inch" -> "in"
        "lbs" -> "lb"
        "€" -> "eur"
        "$" -> "usd"
        "£" -> "gbp"
        else -> raw.lowercase(Locale.ROOT).trim()
    }

    private fun convertTemperature(v: Double, from: String, to: String): Double? = when {
        from == "c" && to == "f" -> v * 9.0 / 5.0 + 32.0
        from == "f" && to == "c" -> (v - 32.0) * 5.0 / 9.0
        else -> null
    }

    private fun convertLinear(v: Double, from: String, to: String): Double? {
        val meters = mapOf("mm" to 0.001, "cm" to 0.01, "m" to 1.0, "km" to 1000.0, "in" to 0.0254, "ft" to 0.3048, "mi" to 1609.344)
        val grams = mapOf("g" to 1.0, "kg" to 1000.0, "oz" to 28.3495, "lb" to 453.592)
        val liters = mapOf("ml" to 0.001, "l" to 1.0)
        val bytes = mapOf("kb" to 1.0, "mb" to 1024.0, "gb" to 1024.0 * 1024.0, "tb" to 1024.0 * 1024.0 * 1024.0)
        val table = listOf(meters, grams, liters, bytes).firstOrNull { from in it && to in it } ?: return null
        return v * table.getValue(from) / table.getValue(to)
    }

    private fun formatNumber(value: Double): String {
        val rounded = kotlin.math.round(value)
        return if (kotlin.math.abs(value - rounded) < 1e-9 && kotlin.math.abs(rounded) < 1e15) {
            rounded.toLong().toString()
        } else {
            fmt.format(value)
        }
    }

    private class ExprParser(private val s: String) {
        private var pos = 0

        fun parse(): Double {
            val v = parseAddSub()
            skipWs()
            if (pos != s.length) throw IllegalArgumentException("Unexpected trailing char")
            return v
        }

        private fun parseAddSub(): Double {
            var left = parseMulDiv()
            while (true) {
                skipWs()
                left = when (peek()) {
                    '+' -> { pos++; left + parseMulDiv() }
                    '-' -> { pos++; left - parseMulDiv() }
                    else -> return left
                }
            }
        }

        private fun parseMulDiv(): Double {
            var left = parsePower()
            while (true) {
                skipWs()
                left = when (peek()) {
                    '*' -> { pos++; left * parsePower() }
                    '/' -> { pos++; left / parsePower() }
                    '%' -> { pos++; left % parsePower() }
                    else -> return left
                }
            }
        }

        private fun parsePower(): Double {
            val base = parseUnary()
            skipWs()
            return if (peek() == '^') { pos++; base.pow(parsePower()) } else base
        }

        private fun parseUnary(): Double {
            skipWs()
            return when (peek()) {
                '+' -> { pos++; parseUnary() }
                '-' -> { pos++; -parseUnary() }
                '(' -> {
                    pos++
                    val v = parseAddSub()
                    skipWs()
                    if (peek() != ')') throw IllegalArgumentException("Missing ')'")
                    pos++
                    v
                }
                else -> parseNumber()
            }
        }

        private fun parseNumber(): Double {
            val start = pos
            while (pos < s.length && (s[pos].isDigit() || s[pos] == '.')) pos++
            if (start == pos) throw IllegalArgumentException("Expected number")
            return s.substring(start, pos).toDouble()
        }

        private fun skipWs() { while (pos < s.length && s[pos].isWhitespace()) pos++ }
        private fun peek(): Char = if (pos < s.length) s[pos] else '\u0000'
    }
}
