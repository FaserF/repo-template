// SPDX-License-Identifier: MIT
package de.faserf.transit

/** Risk classification derived from Bahn-Vorhersage ML transfer reliability scores. */
enum class TransitTransferRisk {
    SAFE,
    TIGHT,
    RISKY,
    UNKNOWN,
}

/** Probability distribution over predicted delays returned by Bahn-Vorhersage. */
data class TransitDelayPrediction(
    val offsetMinutes: Int,
    val probabilities: List<Double>,
) {
    /** Probability of arriving/departing with at least [thresholdMinutes] delay (0.0..1.0). */
    fun probabilityAtLeast(thresholdMinutes: Int): Double {
        if (probabilities.isEmpty()) return 0.0
        val startIndex = (thresholdMinutes + offsetMinutes).coerceAtLeast(0)
        if (startIndex >= probabilities.size) return 0.0
        return probabilities.subList(startIndex, probabilities.size).sum().coerceIn(0.0, 1.0)
    }

    /** Expected delay in minutes computed as the distribution mean clamped at >= 0. */
    fun expectedDelayMinutes(): Double {
        if (probabilities.isEmpty()) return 0.0
        var sum = 0.0
        var total = 0.0
        for (i in probabilities.indices) {
            val p = probabilities[i].coerceAtLeast(0.0)
            sum += (i - offsetMinutes) * p
            total += p
        }
        return if (total > 0.0) (sum / total).coerceAtLeast(0.0) else 0.0
    }
}

/** Single intermediate stopover along a journey leg. */
data class TransitStopover(
    val name: String,
    val evaId: String = "",
    val arrival: String = "",
    val plannedArrival: String = "",
    val arrivalPlatform: String = "",
    val departure: String = "",
    val plannedDeparture: String = "",
    val departurePlatform: String = "",
    val isCancelled: Boolean = false,
)

/** A train, bus, or walking/transfer leg within a [TransitJourney]. */
data class TransitJourneyLeg(
    val originName: String,
    val originEvaId: String = "",
    val destinationName: String,
    val destinationEvaId: String = "",
    val departureIso: String = "",
    val plannedDepartureIso: String = "",
    val departurePlatform: String = "",
    val plannedDeparturePlatform: String = "",
    val arrivalIso: String = "",
    val plannedArrivalIso: String = "",
    val arrivalPlatform: String = "",
    val plannedArrivalPlatform: String = "",
    val lineName: String = "",
    val productName: String = "",
    val direction: String = "",
    val operatorName: String = "",
    val tripId: String = "",
    val isTransfer: Boolean = false,
    val transferDurationMinutes: Int = 0,
    val transferScore: Double? = null,
    val identicalPhysicalPlatform: Boolean = false,
    val isCancelled: Boolean = false,
    val isRegional: Boolean = false,
    val remarks: List<String> = emptyList(),
    val stopovers: List<TransitStopover> = emptyList(),
    val departureDelayPrediction: TransitDelayPrediction? = null,
    val arrivalDelayPrediction: TransitDelayPrediction? = null,
    val liveDelayMinutes: Int? = null,
    val liveEnrichedBy: TransitProviderId? = null,
) {
    val departurePlatformChanged: Boolean
        get() = plannedDeparturePlatform.isNotBlank() &&
            departurePlatform.isNotBlank() &&
            plannedDeparturePlatform != departurePlatform

    val transferRisk: TransitTransferRisk
        get() = classifyTransferScore(transferScore)

    companion object {
        fun classifyTransferScore(score: Double?): TransitTransferRisk = when {
            score == null || !score.isFinite() -> TransitTransferRisk.UNKNOWN
            score >= 0.85 -> TransitTransferRisk.SAFE
            score >= 0.60 -> TransitTransferRisk.TIGHT
            else -> TransitTransferRisk.RISKY
        }
    }
}

/** Complete A→B journey with optional ML transfer reliability and live DBF enrichment. */
data class TransitJourney(
    val legs: List<TransitJourneyLeg>,
    val refreshToken: String = "",
    val sources: Set<TransitProviderId> = setOf(TransitProviderId.BAHNVORHERSAGE),
) {
    val trainLegs: List<TransitJourneyLeg>
        get() = legs.filterNot(TransitJourneyLeg::isTransfer)

    val transferLegs: List<TransitJourneyLeg>
        get() = legs.filter(TransitJourneyLeg::isTransfer)

    val transfersCount: Int
        get() = (trainLegs.size - 1).coerceAtLeast(0)

    val firstLeg: TransitJourneyLeg?
        get() = trainLegs.firstOrNull()

    val lastLeg: TransitJourneyLeg?
        get() = trainLegs.lastOrNull()

    val isCancelled: Boolean
        get() = trainLegs.any(TransitJourneyLeg::isCancelled)

    /** Worst (minimum) ML transfer reliability score across all transfers, or null if direct / unscored. */
    val minTransferScore: Double?
        get() = transferLegs.mapNotNull(TransitJourneyLeg::transferScore).minOrNull()

    /** Overall transfer risk classification based on [minTransferScore]. */
    val transferRisk: TransitTransferRisk
        get() = TransitJourneyLeg.classifyTransferScore(minTransferScore)

    val hasLiveEnrichment: Boolean
        get() = trainLegs.any { it.liveEnrichedBy == TransitProviderId.DBF }
}

/** Query parameters for A→B connection planning. */
data class TransitConnectionQuery(
    val start: String,
    val destination: String,
    val dateTimeBerlin: String = "",
    val searchForArrival: Boolean = false,
    val onlyRegional: Boolean = false,
    val bike: Boolean = false,
    val minTransferMinutes: Int? = null,
)

/** Capability flags derived strictly from configured self-hosted plugin URLs. */
data class TransitCapabilities(
    val hasDbf: Boolean,
    val hasBahnvorhersage: Boolean,
) {
    val isConfigured: Boolean get() = hasDbf || hasBahnvorhersage
    val hasLiveDepartures: Boolean get() = hasDbf || hasBahnvorhersage
    val hasGeolocation: Boolean get() = hasDbf
    val hasJourneyPlanning: Boolean get() = hasBahnvorhersage
    val hasDelayPredictions: Boolean get() = hasBahnvorhersage
}

/** Consolidated view combining nearest station, live board, and optional journey results. */
data class ConsolidatedTransitSnapshot(
    val capabilities: TransitCapabilities,
    val activeStation: String = "",
    val nearestStation: NearbyTransitStation? = null,
    val liveBoard: TransitStationBoard? = null,
    val journeys: List<TransitJourney> = emptyList(),
    val updatedAtMs: Long = System.currentTimeMillis(),
)
