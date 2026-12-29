// SPDX-License-Identifier: MIT
package de.faserf.transit

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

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
 * Formats and parses DBF IRIS, DBF EFA/HAFAS (e.g. `efa=MVV`), and Bahn-Vorhersage payloads.
 */
object TransitDepartureFormatter {
    private const val MAX_VIA_STOPS = 4
    private const val DISRUPTION_NOTE_MIN_DELAY = 5
    private val berlinZone: ZoneId = ZoneId.of("Europe/Berlin")
    private val hhmmFormatter: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT)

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
                    subtitle = joinParts(schedLabel, countdownText, platformLabel.takeIf(String::isNotBlank), viaLabel, occLabel, allMessages),
                    badge = badge,
                    severity = dep.severity,
                    platformLabel = platformLabel,
                    disruptionNote = allMessages ?: primaryNote,
                )
            }
        }
    }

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

    /**
     * Parses both DBF IRIS (`delayDeparture`, `scheduledDeparture`, `isCancelled`, `messages.delay/qos`, `via`)
     * and EFA/HAFAS (`line`, `countdown`, `sched_datetime`/`datetime`, `delay`, `is_cancelled`, `platform_name`,
     * `hints`, `next_route`) JSON payloads into a unified [TransitStationBoard].
     */
    fun parseDbfJson(
        station: String,
        json: String,
        limit: Int = 15,
        resolvedCode: String = "",
        dataSourceUsed: String = "",
    ): TransitStationBoard {
        if (json.isBlank() || limit <= 0) return TransitStationBoard(station, emptyList(), resolvedCode = resolvedCode, dataSourceUsed = dataSourceUsed)
        val array = try {
            val trimmed = json.trim()
            if (trimmed.startsWith("[")) JSONArray(trimmed)
            else JSONObject(trimmed).optJSONArray("departures") ?: JSONArray()
        } catch (_: Exception) {
            return TransitStationBoard(station, emptyList(), resolvedCode = resolvedCode, dataSourceUsed = dataSourceUsed)
        }
        val items = mutableListOf<TransitDeparture>()
        for (i in 0 until minOf(array.length(), limit)) {
            val obj = array.optJSONObject(i) ?: continue
            val train = normalizeTrainLabel(obj.str("train", "line"))
            val destination = obj.str("destination")
            if (train.isBlank() && destination.isBlank()) continue
            val schedDep = obj.str("scheduledDeparture")
                .ifBlank { formatEpochSeconds(obj.optLongNullable("sched_datetime") ?: obj.optLongNullable("datetime")) }
            val delayDep = obj.optIntNullable("delayDeparture")
                ?: obj.optIntNullable("delay")
                ?: 0
            val delayArr = obj.optIntNullable("delayArrival") ?: 0
            val platform = obj.str("platform_name", "platform")
            val schedPlatform = obj.str("scheduledPlatform", "originalPlatform")
            val cancelled = obj.isTruthy("isCancelled") || obj.isTruthy("is_cancelled") || obj.isTruthy("cancelled")
            val productClass = obj.optJSONArray("trainClasses")?.optString(0)?.takeIf(String::isNotBlank)
                ?: obj.str("type")
            items.add(
                TransitDeparture(
                    train = train,
                    destination = destination,
                    platform = platform,
                    scheduledPlatform = schedPlatform,
                    scheduledDeparture = schedDep,
                    scheduledArrival = obj.str("scheduledArrival"),
                    delayDepartureMinutes = delayDep,
                    delayArrivalMinutes = delayArr,
                    minutesUntilDeparture = obj.optIntNullable("minutesUntilDeparture", "countdown"),
                    isCancelled = cancelled,
                    via = parseViaStops(obj),
                    messages = parseMessages(obj),
                    occupancy = obj.str("occupancy"),
                    trainNumber = obj.str("trainNumber", "train_no"),
                    productClass = productClass,
                    source = TransitProviderId.DBF,
                ),
            )
        }
        return TransitStationBoard(
            station = station,
            departures = items,
            source = TransitProviderId.DBF,
            resolvedCode = resolvedCode,
            dataSourceUsed = dataSourceUsed,
        )
    }

    private fun normalizeTrainLabel(raw: String): String {
        val cleaned = raw.trim().replace(Regex("\\s+"), " ")
        val parts = cleaned.split(" ")
        return if (parts.size == 2 && parts[1].startsWith(parts[0], ignoreCase = true)) parts[1] else cleaned
    }

    private fun formatEpochSeconds(epochSeconds: Long?): String {
        if (epochSeconds == null || epochSeconds <= 0L) return ""
        return runCatching {
            Instant.ofEpochSecond(epochSeconds).atZone(berlinZone).format(hhmmFormatter)
        }.getOrDefault("")
    }

    private fun formatPlatform(dep: TransitDeparture, german: Boolean, highlightChange: Boolean): String {
        val word = if (german) "Gl." else "Pl."
        val actual = dep.platform.trim()
        val scheduled = dep.scheduledPlatform.trim()
        if (actual.isEmpty()) return ""
        if (!dep.platformChanged) return "$word $actual"
        return if (highlightChange) {
            if (german) "$word $actual (statt $scheduled)" else "$word $actual (was $scheduled)"
        } else {
            "$word $actual*"
        }
    }

    private fun formatStatusText(dep: TransitDeparture, german: Boolean): String = when {
        dep.isCancelled -> if (german) "Fällt aus" else "Cancelled"
        dep.effectiveDelayMinutes > 0 -> "+${dep.effectiveDelayMinutes} min"
        else -> if (german) "Pünktlich" else "On time"
    }

    private fun formatBadge(dep: TransitDeparture, german: Boolean): String = when {
        dep.isCancelled -> if (german) "AUSFALL" else "CANCELLED"
        dep.effectiveDelayMinutes > 0 -> "+${dep.effectiveDelayMinutes}'"
        else -> "OK"
    }

    private fun parseViaStops(obj: JSONObject): List<String> {
        val out = mutableListOf<String>()
        val viaArr = obj.optJSONArray("via")
        if (viaArr != null) {
            for (i in 0 until viaArr.length()) {
                val entry = viaArr.optString(i).trim()
                if (entry.isNotEmpty()) out.add(entry)
            }
            if (out.isNotEmpty()) return out
        }
        val nextRoute = obj.optJSONArray("next_route") ?: return out
        for (i in 0 until minOf(nextRoute.length(), MAX_VIA_STOPS)) {
            val stop = nextRoute.optJSONObject(i) ?: continue
            val name = stop.str("name", "full_name")
            if (name.isNotEmpty()) out.add(name)
        }
        return out
    }

    private fun parseMessages(obj: JSONObject): List<String> {
        val out = linkedSetOf<String>()
        when (val raw = obj.opt("messages")) {
            is JSONArray -> collectStringEntries(raw, out)
            is JSONObject -> {
                raw.optJSONArray("delay")?.let { collectStringEntries(it, out) }
                raw.optJSONArray("qos")?.let { collectStringEntries(it, out) }
            }
        }
        obj.optJSONArray("hints")?.let { collectStringEntries(it, out) }
        return out.toList()
    }

    private fun collectStringEntries(arr: JSONArray, out: MutableSet<String>) {
        for (i in 0 until arr.length()) {
            val text = when (val entry = arr.opt(i)) {
                is String -> entry.trim()
                is JSONObject -> entry.str("text", "message")
                else -> ""
            }
            if (text.isNotEmpty()) out.add(text)
        }
    }

    private fun joinParts(vararg parts: String?): String =
        parts.filterNotNull().map(String::trim).filter(String::isNotEmpty).joinToString(" · ")

    private fun JSONObject.str(vararg keys: String): String {
        for (key in keys) {
            val raw = opt(key)
            if (raw != null && raw !== JSONObject.NULL) {
                val value = raw.toString().trim()
                if (value.isNotEmpty() && value != "null") return value
            }
        }
        return ""
    }

    private fun JSONObject.optIntNullable(vararg keys: String): Int? {
        for (key in keys) {
            val value = opt(key)
            when (value) {
                is Number -> return value.toInt()
                is String -> value.trim().toIntOrNull()?.let { return it }
            }
        }
        return null
    }

    private fun JSONObject.optLongNullable(key: String): Long? {
        val value = opt(key)
        return when (value) {
            is Number -> value.toLong()
            is String -> value.trim().toLongOrNull()
            else -> null
        }
    }

    private fun JSONObject.isTruthy(key: String): Boolean = when (val v = opt(key)) {
        is Boolean -> v
        is Number -> v.toInt() == 1
        is String -> v.trim() == "1" || v.equals("true", ignoreCase = true)
        else -> false
    }
}
