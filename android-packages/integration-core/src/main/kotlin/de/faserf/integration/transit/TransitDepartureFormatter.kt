// SPDX-License-Identifier: MIT
package de.faserf.integration.transit

import org.json.JSONArray
import org.json.JSONObject

/** Density-scaled formatted representation of a [TransitDeparture]. */
data class FormattedTransitSummary(
    val headline: String,
    val subtitle: String,
    val badge: String,
    val severity: TransitSeverity,
    val platformLabel: String,
    val disruptionNote: String? = null,
)

/**
 * Formats and parses DBF / ha-db_infoscreen departure boards without ever collapsing
 * disruptions into generic "train delayed" labels.
 */
object TransitDepartureFormatter {
    private const val MAX_VIA_STOPS = 4
    private const val DISRUPTION_NOTE_MIN_DELAY = 5

    fun formatDeparture(
        dep: TransitDeparture,
        density: TransitDensity,
        german: Boolean = false,
    ): FormattedTransitSummary {
        val routeHeadline = listOf(dep.train.trim(), dep.destination.trim())
            .filter(String::isNotEmpty)
            .joinToString(" → ")
        val highlightChange = density == TransitDensity.SCREENSAVER_CARD || density == TransitDensity.FULL_BOARD
        val platformLabel = formatPlatform(dep, german, highlightChange)
        val statusText = formatStatusText(dep, german)
        val badge = formatBadge(dep, german)
        val timeText = dep.scheduledDeparture.ifBlank { dep.scheduledArrival }
        val schedLabel = timeText.takeIf(String::isNotBlank)?.let {
            if (highlightChange) (if (german) "Plan $it" else "Sched. $it") else it
        }
        val countdownText = dep.minutesUntilDeparture?.takeIf { it >= 0 }?.let { "in $it min" }
        val showDisruption = dep.isCancelled || dep.effectiveDelayMinutes >= DISRUPTION_NOTE_MIN_DELAY
        val primaryNote = if (showDisruption) dep.primaryMessage?.trim()?.takeIf(String::isNotEmpty) else null

        return when (density) {
            TransitDensity.COMPACT_PILL -> {
                val pillStatus = if (dep.isCancelled) (if (german) "Ausfall!" else "Cancelled!") else statusText
                val meta = listOfNotNull(timeText.takeIf(String::isNotBlank), platformLabel.takeIf(String::isNotBlank))
                    .joinToString(", ")
                val suffix = if (meta.isNotEmpty()) " ($meta)" else ""
                FormattedTransitSummary(
                    headline = "$routeHeadline · $pillStatus$suffix",
                    subtitle = countdownText.orEmpty(),
                    badge = badge,
                    severity = dep.severity,
                    platformLabel = platformLabel,
                    disruptionNote = primaryNote,
                )
            }
            TransitDensity.WIDGET_ROW -> FormattedTransitSummary(
                headline = routeHeadline,
                subtitle = joinParts(schedLabel, countdownText, platformLabel.takeIf(String::isNotBlank), primaryNote),
                badge = badge,
                severity = dep.severity,
                platformLabel = platformLabel,
                disruptionNote = primaryNote,
            )
            TransitDensity.SCREENSAVER_CARD -> FormattedTransitSummary(
                headline = "$routeHeadline · $statusText",
                subtitle = joinParts(schedLabel, countdownText, platformLabel.takeIf(String::isNotBlank), primaryNote),
                badge = badge,
                severity = dep.severity,
                platformLabel = platformLabel,
                disruptionNote = primaryNote,
            )
            TransitDensity.FULL_BOARD -> {
                val viaLabel = dep.via.map(String::trim).filter(String::isNotEmpty).take(MAX_VIA_STOPS)
                    .takeIf(List<String>::isNotEmpty)?.joinToString(", ")
                    ?.let { if (german) "über $it" else "via $it" }
                val occLabel = dep.occupancy.trim().takeIf(String::isNotEmpty)
                    ?.let { if (german) "Auslastung: $it" else "Occupancy: $it" }
                val allMessages = dep.messages.map(String::trim).filter(String::isNotEmpty)
                    .joinToString(" · ").takeIf(String::isNotEmpty)
                FormattedTransitSummary(
                    headline = "$routeHeadline · $statusText",
                    subtitle = joinParts(
                        schedLabel,
                        countdownText,
                        platformLabel.takeIf(String::isNotBlank),
                        viaLabel,
                        occLabel,
                        allMessages,
                    ),
                    badge = badge,
                    severity = dep.severity,
                    platformLabel = platformLabel,
                    disruptionNote = allMessages ?: primaryNote,
                )
            }
        }
    }

    /**
     * Builds a concise board ticker string prioritizing upcoming departures.
     * When the first departure is cancelled or severely delayed (>= 10 min), appends
     * the next unaffected or less delayed departure as an alternative hint.
     */
    fun formatBoardTicker(board: TransitStationBoard, maxItems: Int = 2, german: Boolean = false): String {
        if (board.departures.isEmpty() || maxItems <= 0) return ""
        val first = board.departures.first()
        val firstDisrupted = first.severity == TransitSeverity.CANCELLED || first.severity == TransitSeverity.MAJOR_DELAY
        if (firstDisrupted && board.departures.size > 1) {
            val alt = board.departures.drop(1).firstOrNull {
                !it.isCancelled && (first.isCancelled || it.effectiveDelayMinutes < first.effectiveDelayMinutes)
            }
            if (alt != null) {
                val extras = if (maxItems > 2) {
                    board.departures.drop(1).filter { it !== alt }.take(maxItems - 2)
                        .map { formatDeparture(it, TransitDensity.COMPACT_PILL, german).headline }
                } else emptyList()
                val primaryText = formatDeparture(first, TransitDensity.COMPACT_PILL, german).headline
                val altText = "Alt: " + formatDeparture(alt, TransitDensity.COMPACT_PILL, german).headline
                return (listOf(primaryText, altText) + extras).joinToString("  |  ")
            }
        }
        return board.departures.take(maxItems).joinToString("  |  ") {
            formatDeparture(it, TransitDensity.COMPACT_PILL, german).headline
        }
    }

    /** Safely parses DBF / ha-db_infoscreen JSON payloads into a [TransitStationBoard]. */
    fun parseDbfJson(station: String, json: String, limit: Int = 15): TransitStationBoard {
        if (json.isBlank() || limit <= 0) return TransitStationBoard(station, emptyList())
        val array = try {
            val trimmed = json.trim()
            if (trimmed.startsWith("[")) JSONArray(trimmed)
            else JSONObject(trimmed).optJSONArray("departures") ?: JSONArray()
        } catch (_: Exception) {
            return TransitStationBoard(station, emptyList())
        }
        val items = mutableListOf<TransitDeparture>()
        for (i in 0 until minOf(array.length(), limit)) {
            val obj = array.optJSONObject(i) ?: continue
            val train = obj.str("train", "line")
            val destination = obj.str("destination")
            if (train.isBlank() && destination.isBlank()) continue
            items.add(
                TransitDeparture(
                    train = train,
                    destination = destination,
                    platform = obj.str("platform_name", "platform"),
                    scheduledPlatform = obj.str("scheduledPlatform", "originalPlatform"),
                    scheduledDeparture = obj.str("scheduledDeparture"),
                    scheduledArrival = obj.str("scheduledArrival"),
                    delayDepartureMinutes = obj.optIntNullable("delayDeparture", "delay") ?: 0,
                    delayArrivalMinutes = obj.optIntNullable("delayArrival") ?: 0,
                    minutesUntilDeparture = obj.optIntNullable("minutesUntilDeparture", "countdown"),
                    isCancelled = obj.optInt("isCancelled", 0) == 1 ||
                        obj.optBoolean("isCancelled", false) ||
                        obj.optInt("is_cancelled", 0) == 1 ||
                        obj.optBoolean("is_cancelled", false) ||
                        obj.optInt("cancelled", 0) == 1 ||
                        obj.optBoolean("cancelled", false),
                    via = obj.parseStringList("via", "route"),
                    messages = obj.parseMessages() + obj.parseStringList("hints"),
                    occupancy = obj.str("occupancy"),
                ),
            )
        }
        return TransitStationBoard(station = station, departures = items)
    }

    private fun joinParts(vararg parts: String?): String = parts.filterNotNull().joinToString(" · ")

    private fun formatStatusText(dep: TransitDeparture, german: Boolean): String = when {
        dep.isCancelled -> if (german) "Ausfall" else "Cancelled"
        dep.effectiveDelayMinutes > 0 -> "+${dep.effectiveDelayMinutes} min"
        else -> if (german) "Pünktlich" else "On time"
    }

    private fun formatBadge(dep: TransitDeparture, german: Boolean): String = when {
        dep.isCancelled -> if (german) "Ausfall" else "Cancelled"
        dep.effectiveDelayMinutes > 0 -> "+${dep.effectiveDelayMinutes}m"
        else -> "OK"
    }

    private fun formatPlatform(dep: TransitDeparture, german: Boolean, highlightChange: Boolean): String {
        val prefix = if (german) "Gl." else "Pl."
        val actual = dep.platform.trim()
        val scheduled = dep.scheduledPlatform.trim()
        return when {
            dep.platformChanged -> {
                val base = "$prefix $scheduled → $actual"
                if (highlightChange) (if (german) "Gleiswechsel: $base" else "Platform change: $base") else base
            }
            actual.isNotEmpty() -> "$prefix $actual"
            scheduled.isNotEmpty() -> "$prefix $scheduled"
            else -> ""
        }
    }

    private fun JSONObject.str(vararg keys: String): String =
        keys.firstNotNullOfOrNull { k -> if (has(k) && !isNull(k)) optString(k, "").trim().takeIf(String::isNotEmpty) else null }.orEmpty()

    private fun JSONObject.optIntNullable(vararg keys: String): Int? = keys.firstNotNullOfOrNull { k ->
        if (!has(k) || isNull(k)) null
        else when (val v = opt(k)) {
            is Number -> v.toInt()
            is String -> v.trim().toIntOrNull()
            else -> null
        }
    }

    private fun JSONObject.parseStringList(vararg keys: String): List<String> = keys.firstNotNullOfOrNull { k ->
        if (!has(k) || isNull(k)) return@firstNotNullOfOrNull null
        val list = when (val raw = opt(k)) {
            is JSONArray -> (0 until raw.length()).map { raw.optString(it, "").trim() }
            is String -> raw.split(",").map(String::trim)
            else -> emptyList()
        }.filter(String::isNotEmpty)
        list.takeIf(List<String>::isNotEmpty)
    }.orEmpty()

    private fun JSONObject.parseMessages(): List<String> {
        if (!has("messages") || isNull("messages")) return emptyList()
        return when (val raw = opt("messages")) {
            is JSONArray -> extractMessageArray(raw)
            is JSONObject -> buildList {
                raw.optJSONArray("delay")?.let { addAll(extractMessageArray(it)) }
                raw.optJSONArray("qos")?.let { addAll(extractMessageArray(it)) }
            }
            is String -> raw.trim().takeIf(String::isNotEmpty)?.let(::listOf).orEmpty()
            else -> emptyList()
        }
    }

    private fun extractMessageArray(arr: JSONArray): List<String> = (0 until arr.length()).mapNotNull { i ->
        when (val entry = arr.opt(i)) {
            is String -> entry.trim().takeIf(String::isNotEmpty)
            is JSONObject -> entry.optString("text", "").trim().takeIf(String::isNotEmpty)
            else -> null
        }
    }
}
