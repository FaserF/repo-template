// SPDX-License-Identifier: MIT
package de.faserf.integration.transit

/** Classification of a departure's punctuality or disruption impact. */
enum class TransitSeverity {
    ON_TIME,
    MINOR_DELAY,
    MAJOR_DELAY,
    CANCELLED,
}

/** Target UI density for formatting a transit departure summary. */
enum class TransitDensity {
    COMPACT_PILL,
    WIDGET_ROW,
    SCREENSAVER_CARD,
    FULL_BOARD,
}

/** Structured representation of a single transit departure from DBF / ha-db_infoscreen. */
data class TransitDeparture(
    val train: String,
    val destination: String,
    val platform: String = "",
    val scheduledPlatform: String = "",
    val scheduledDeparture: String = "",
    val scheduledArrival: String = "",
    val delayDepartureMinutes: Int = 0,
    val delayArrivalMinutes: Int = 0,
    val minutesUntilDeparture: Int? = null,
    val isCancelled: Boolean = false,
    val via: List<String> = emptyList(),
    val messages: List<String> = emptyList(),
    val occupancy: String = "",
) {
    /** Highest known delay across departure and arrival timings. */
    val effectiveDelayMinutes: Int
        get() = maxOf(delayDepartureMinutes, delayArrivalMinutes)

    /** True when both scheduled and actual platforms are known and differ. */
    val platformChanged: Boolean
        get() = scheduledPlatform.isNotBlank() && platform.isNotBlank() && scheduledPlatform != platform

    /** Derived disruption severity based on cancellation and delay thresholds. */
    val severity: TransitSeverity
        get() = when {
            isCancelled -> TransitSeverity.CANCELLED
            effectiveDelayMinutes >= 10 -> TransitSeverity.MAJOR_DELAY
            effectiveDelayMinutes >= 3 -> TransitSeverity.MINOR_DELAY
            else -> TransitSeverity.ON_TIME
        }

    /** First non-blank passenger or disruption message, if any. */
    val primaryMessage: String?
        get() = messages.firstOrNull { it.isNotBlank() }
}

/** Snapshot of upcoming departures for a station. */
data class TransitStationBoard(
    val station: String,
    val departures: List<TransitDeparture>,
    val fetchedAtMs: Long = System.currentTimeMillis(),
)
