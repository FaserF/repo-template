// SPDX-License-Identifier: MIT
package de.faserf.transit

import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.time.LocalDate
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Builds Google Maps transit-mode and walking deep-links that preserve exact
 * departure (`6e0`) or arrival (`6e1`) timestamps for journeys and live departures.
 */
object TransitMapsDeepLink {
    private const val MAPS_DIR_PREFIX = "https://www.google.com/maps/dir/"
    private val berlinZone: ZoneId = ZoneId.of("Europe/Berlin")
    private val hhmmFormatter: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT)

    /**
     * Builds a Google Maps transit-mode directions URL between [origin] and [destination].
     * When [epochSeconds] is provided, encodes the exact depart-at (`6e0`) or arrive-by (`6e1`)
     * time window alongside transit mode (`3e3`).
     */
    fun transitRouteUrl(
        origin: String,
        destination: String,
        epochSeconds: Long? = null,
        arriveBy: Boolean = false,
    ): String {
        val cleanOrigin = origin.trim()
        val cleanDest = destination.trim()
        if (cleanDest.isEmpty()) return ""
        val encDest = encode(cleanDest)
        if (cleanOrigin.isEmpty()) {
            return "$MAPS_DIR_PREFIX?api=1&destination=$encDest&travelmode=transit"
        }
        val encOrigin = encode(cleanOrigin)
        if (epochSeconds != null && epochSeconds > 0L) {
            val timeFlag = if (arriveBy) 1 else 0
            return "$MAPS_DIR_PREFIX$encOrigin/$encDest/data=!4m6!4m5!2m3!6e$timeFlag!7e2!8j$epochSeconds!3e3"
        }
        return "$MAPS_DIR_PREFIX?api=1&origin=$encOrigin&destination=$encDest&travelmode=transit"
    }

    /**
     * Opens a [TransitJourney] in Google Maps transit mode using its first-leg origin,
     * last-leg destination, and exact departure (or arrival when [arriveBy] is true) timestamp.
     */
    fun journeyUrl(journey: TransitJourney, arriveBy: Boolean = false): String {
        val first = journey.firstLeg ?: return ""
        val last = journey.lastLeg ?: first
        val origin = first.originName.ifBlank { return "" }
        val destination = last.destinationName.ifBlank { return "" }
        val iso = if (arriveBy) {
            last.arrivalIso.ifBlank { last.plannedArrivalIso }
        } else {
            first.departureIso.ifBlank { first.plannedDepartureIso }
        }
        val epoch = parseIsoEpochSeconds(iso)
        return transitRouteUrl(origin, destination, epochSeconds = epoch, arriveBy = arriveBy)
    }

    /**
     * Opens a single live [TransitDeparture] from [station] toward its destination
     * in Google Maps transit mode at its real-time departure timestamp.
     */
    fun departureUrl(
        station: String,
        departure: TransitDeparture,
        nowEpochSeconds: Long = System.currentTimeMillis() / 1000L,
    ): String {
        val origin = station.trim()
        val dest = departure.destination.trim()
        if (dest.isEmpty()) return ""
        val epoch = resolveDepartureEpochSeconds(departure, nowEpochSeconds)
        return transitRouteUrl(origin, dest, epochSeconds = epoch, arriveBy = false)
    }

    /**
     * Builds a Google Maps walking directions URL to a nearby or favorite [station].
     */
    fun walkToStationUrl(station: NearbyTransitStation): String {
        val dest = if (station.latitude != 0.0 && station.longitude != 0.0) {
            "${station.latitude},${station.longitude}"
        } else {
            station.name.trim()
        }
        if (dest.isEmpty()) return ""
        return "$MAPS_DIR_PREFIX?api=1&destination=${encode(dest)}&travelmode=walking"
    }

    /** Builds a Google Maps walking directions URL to a station name. */
    fun walkToStationUrl(stationName: String): String {
        val clean = stationName.trim()
        if (clean.isEmpty()) return ""
        return "$MAPS_DIR_PREFIX?api=1&destination=${encode(clean)}&travelmode=walking"
    }

    private fun parseIsoEpochSeconds(iso: String): Long? {
        val clean = iso.trim()
        if (clean.isEmpty()) return null
        return runCatching { OffsetDateTime.parse(clean).toEpochSecond() }.getOrNull()
    }

    private fun resolveDepartureEpochSeconds(dep: TransitDeparture, nowEpochSeconds: Long): Long? {
        val countdown = dep.minutesUntilDeparture
        if (countdown != null && countdown >= 0) {
            return nowEpochSeconds + countdown * 60L
        }
        val hhmm = dep.scheduledDeparture.trim()
        if (hhmm.length == 5 && hhmm[2] == ':') {
            return runCatching {
                val time = LocalTime.parse(hhmm, hhmmFormatter)
                val nowBerlin = ZonedDateTime.ofInstant(java.time.Instant.ofEpochSecond(nowEpochSeconds), berlinZone)
                var candidate = ZonedDateTime.of(LocalDate.from(nowBerlin), time, berlinZone)
                if (candidate.plusMinutes(5).isBefore(nowBerlin)) {
                    candidate = candidate.plusDays(1)
                }
                candidate.plusMinutes(dep.delayDepartureMinutes.coerceAtLeast(0).toLong()).toEpochSecond()
            }.getOrNull()
        }
        return null
    }

    private fun encode(value: String): String =
        URLEncoder.encode(value, StandardCharsets.UTF_8.name()).replace("+", "%20")
}
