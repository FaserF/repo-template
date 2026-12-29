// SPDX-License-Identifier: MIT
package de.faserf.transit

/** Identifies which backend supplied or enriched a transit record. */
enum class TransitProviderId {
    DBF,
    BAHNVORHERSAGE,
}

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

/** Thrown when a self-hosted transit server URL has not been explicitly configured. */
class TransitNotConfiguredException(
    val provider: TransitProviderId,
    message: String = "Configure a self-hosted ${provider.name} server URL in plugin settings.",
) : IllegalStateException(message)

/** Structured representation of a single transit departure from DBF / EFA / HAFAS / Bahn-Vorhersage. */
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
    val trainNumber: String = "",
    val productClass: String = "",
    val source: TransitProviderId = TransitProviderId.DBF,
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
    val source: TransitProviderId = TransitProviderId.DBF,
    val resolvedCode: String = "",
    val dataSourceUsed: String = "",
)

/** Parsed favorite station configuration entry with optional walking time. */
data class TransitStationEntry(
    val name: String,
    val walkMinutes: Int,
)

/** Nearby or searched transit station metadata. */
data class NearbyTransitStation(
    val name: String,
    val evaId: String = "",
    val ds100: String = "",
    val latitude: Double = 0.0,
    val longitude: Double = 0.0,
    val distanceMeters: Int = 0,
    val walkMinutes: Int = 5,
    val isHafas: Boolean = false,
)

/** Reachability status for a departure relative to the user's walking time. */
enum class TransitReachability {
    UNREACHABLE,
    LEAVE_NOW,
    LEAVE_IN_X,
    UNKNOWN,
}

/** Actionable walking advice for reaching a specific [TransitDeparture]. */
data class TransitWalkAdvice(
    val reachability: TransitReachability,
    val leaveInMinutes: Int?,
    val walkMinutes: Int,
    val label: String,
)

/** Group of departures sharing the same direction / destination label. */
data class TransitDirectionGroup(
    val directionLabel: String,
    val platformHint: String,
    val departures: List<TransitDeparture>,
)
