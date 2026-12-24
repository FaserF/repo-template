// SPDX-License-Identifier: MIT
package de.faserf.integration.live

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/**
 * Rich, localized weather warning parsed from Home Assistant warning sensors
 * (DWD, MetAlarm, NWS, or generic `warning_1_*` / `headline` / `description` attributes).
 */
data class RichWeatherWarning(
    val level: Int,
    val name: String,
    val headline: String,
    val description: String,
    val instruction: String,
    val timeframe: String,
    val region: String,
) {
    /** Concise single-line banner title including severity level and timeframe when available. */
    fun compactBanner(german: Boolean): String {
        val base = headline.ifBlank { name }.trim()
        val levelText = if (level > 0) (if (german) "Stufe $level" else "Level $level") else ""
        val meta = listOf(levelText, timeframe).filter { it.isNotBlank() }.joinToString(" · ")
        return if (meta.isNotEmpty()) "$base ($meta)" else base
    }

    /** Full human-readable body combining region, description, and safety instruction. */
    fun fullDetailText(german: Boolean): String {
        val parts = mutableListOf<String>()
        if (region.isNotBlank()) parts.add(region)
        if (description.isNotBlank()) parts.add(description)
        if (instruction.isNotBlank()) {
            val prefix = if (german) "Hinweis: " else "Advice: "
            parts.add("$prefix$instruction")
        }
        return parts.joinToString(" · ").ifBlank {
            if (timeframe.isNotBlank()) timeframe else name
        }
    }
}

/**
 * Centralized Home Assistant weather warning extractor ensuring widgets and screensavers
 * display actionable descriptions, instructions, and validity windows instead of a single word.
 */
object RichWeatherWarningParser {
    private val IGNORED_STATES = setOf("", "0", "none", "ok", "off", "unknown", "unavailable", "null")

    fun parseFromHaStates(states: JSONArray, german: Boolean = false): RichWeatherWarning? {
        for (i in 0 until states.length()) {
            val obj = states.optJSONObject(i) ?: continue
            val entityId = obj.optString("entity_id", "").trim().lowercase(Locale.ROOT)
            if (!isWarningEntity(entityId)) continue
            val state = obj.optString("state", "").trim()
            val attrs = obj.optJSONObject("attributes") ?: JSONObject()

            val warning = extractFromAttributes(state, attrs, german)
            if (warning != null) return warning
        }
        return null
    }

    fun extractFromAttributes(
        state: String,
        attrs: JSONObject,
        german: Boolean = false,
    ): RichWeatherWarning? {
        val level = parseLevel(attrs.opt("warning_1_level") ?: attrs.opt("level") ?: state)
        val rawName = firstNonBlank(
            attrs.optString("warning_1_name"),
            attrs.optString("event"),
            attrs.optString("warning_type"),
            if (state.lowercase(Locale.ROOT) !in IGNORED_STATES && state.toIntOrNull() == null) state else "",
        )
        val headline = firstNonBlank(
            attrs.optString("warning_1_headline"),
            attrs.optString("headline"),
            rawName,
        )
        val description = firstNonBlank(
            attrs.optString("warning_1_description"),
            attrs.optString("description"),
            attrs.optString("warning_1_text"),
            attrs.optString("message"),
        )
        val instruction = firstNonBlank(
            attrs.optString("warning_1_instruction"),
            attrs.optString("instruction"),
        )
        val region = firstNonBlank(
            attrs.optString("region_name"),
            attrs.optString("region"),
            attrs.optString("area"),
        )
        val start = formatTimeToken(attrs.optString("warning_1_start").ifBlank { attrs.optString("start") })
        val end = formatTimeToken(attrs.optString("warning_1_end").ifBlank { attrs.optString("end") })
        val timeframe = buildTimeframe(start, end, german)

        if (level <= 0 && headline.isBlank() && description.isBlank()) return null
        if (headline.lowercase(Locale.ROOT) in IGNORED_STATES && description.isBlank()) return null

        return RichWeatherWarning(
            level = level,
            name = rawName.ifBlank { headline },
            headline = headline.ifBlank { rawName },
            description = description.replace(Regex("\\s+"), " ").trim(),
            instruction = instruction.replace(Regex("\\s+"), " ").trim(),
            timeframe = timeframe,
            region = region.trim(),
        )
    }

    private fun isWarningEntity(entityId: String): Boolean {
        val domain = entityId.substringBefore('.')
        if (domain != "sensor" && domain != "binary_sensor") return false
        return entityId.contains("warn") || entityId.contains("dwd") || entityId.contains("metalarm") || entityId.contains("weather_alert")
    }

    private fun parseLevel(raw: Any?): Int {
        if (raw == null || raw == JSONObject.NULL) return 0
        if (raw is Number) return raw.toInt().coerceAtLeast(0)
        return raw.toString().trim().toIntOrNull()?.coerceAtLeast(0) ?: 0
    }

    private fun firstNonBlank(vararg values: String?): String =
        values.firstOrNull { !it.isNullOrBlank() && it.trim().lowercase(Locale.ROOT) !in IGNORED_STATES }?.trim().orEmpty()

    private fun formatTimeToken(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || trimmed.lowercase(Locale.ROOT) == "null") return ""
        val match = Regex("(?:T|\\s)(\\d{2}:\\d{2})").find(trimmed)
        if (match != null) return match.groupValues[1]
        val dateMatch = Regex("^(\\d{4})-(\\d{2})-(\\d{2})").find(trimmed)
        return if (dateMatch != null) "${dateMatch.groupValues[3]}.${dateMatch.groupValues[2]}." else ""
    }

    private fun buildTimeframe(start: String, end: String, german: Boolean): String = when {
        start.isNotEmpty() && end.isNotEmpty() -> "$start–$end"
        end.isNotEmpty() -> if (german) "bis $end" else "until $end"
        start.isNotEmpty() -> if (german) "ab $start" else "from $start"
        else -> ""
    }
}
