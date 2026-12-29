// SPDX-License-Identifier: MIT
package de.faserf.transit

import java.util.Locale

/**
 * Provider-agnostic consolidation engine merging DBF (live boards, platform changes, GPS nearby)
 * and Bahn-Vorhersage (A→B routing, ML transfer scores, delay probability distributions)
 * so the user never has to choose between installed plugins.
 */
class UnifiedTransitRepository(
    val dbfClient: DbfTransitClient,
    val bahnvorhersageClient: BahnvorhersageClient,
) {
    fun capabilities(): TransitCapabilities = TransitCapabilities(
        hasDbf = dbfClient.isConfigured(),
        hasBahnvorhersage = bahnvorhersageClient.isConfigured(),
    )

    suspend fun resolveNearestStation(
        lat: Double,
        lon: Double,
        defaultWalkMinutes: Int = 5,
    ): Result<NearbyTransitStation?> {
        if (!dbfClient.isConfigured()) {
            return Result.failure(TransitNotConfiguredException(TransitProviderId.DBF))
        }
        return dbfClient.fetchNearbyStations(lat, lon, defaultWalkMinutes).map { it.firstOrNull() }
    }

    suspend fun fetchNearbyStations(
        lat: Double,
        lon: Double,
        defaultWalkMinutes: Int = 5,
    ): Result<List<NearbyTransitStation>> {
        if (!dbfClient.isConfigured()) {
            return Result.failure(TransitNotConfiguredException(TransitProviderId.DBF))
        }
        return dbfClient.fetchNearbyStations(lat, lon, defaultWalkMinutes)
    }

    /** Loads a live station board: DBF primary, falling back to Bahn-Vorhersage arrival board if only BV is configured. */
    suspend fun loadLiveBoard(
        station: String,
        limit: Int = 12,
        dataSource: String? = null,
    ): Result<TransitStationBoard> {
        if (dbfClient.isConfigured()) {
            val dbfResult = if (dataSource != null) {
                dbfClient.fetchDepartures(station, limit, dataSource)
            } else {
                dbfClient.fetchDepartures(station, limit)
            }
            if (dbfResult.isSuccess || !bahnvorhersageClient.isConfigured()) {
                return dbfResult
            }
        }
        if (bahnvorhersageClient.isConfigured()) {
            return bahnvorhersageClient.fetchArrivalBoard(station, limit)
        }
        return Result.failure(TransitNotConfiguredException(TransitProviderId.DBF, "No self-hosted transit server configured."))
    }

    /**
     * Plans A→B journeys via Bahn-Vorhersage and enriches leg 1 with live DBF departure
     * status, platform changes, and cancellations whenever DBF is also configured.
     */
    suspend fun planJourneys(query: TransitConnectionQuery): Result<List<TransitJourney>> {
        if (!bahnvorhersageClient.isConfigured()) {
            return Result.failure(TransitNotConfiguredException(TransitProviderId.BAHNVORHERSAGE))
        }
        val bvResult = bahnvorhersageClient.fetchJourneys(query)
        val journeys = bvResult.getOrElse { return Result.failure(it) }
        if (!dbfClient.isConfigured() || journeys.isEmpty()) {
            return Result.success(journeys)
        }
        val originStation = journeys.firstNotNullOfOrNull { it.firstLeg?.originName }?.ifBlank { query.start }
            ?: query.start
        val liveBoard = dbfClient.fetchDepartures(originStation, limit = 20).getOrNull()
            ?: return Result.success(journeys)
        return Result.success(enrichJourneysWithDbf(journeys, liveBoard))
    }

    /**
     * Consolidates station search results across favorites, GPS nearby (DBF),
     * cached Bahn-Vorhersage station list, and DBF candidate lookup.
     */
    suspend fun searchStations(
        query: String,
        favorites: List<String> = emptyList(),
        lat: Double? = null,
        lon: Double? = null,
        limit: Int = 15,
    ): List<NearbyTransitStation> {
        val merged = LinkedHashMap<String, NearbyTransitStation>()
        val qLower = query.trim().lowercase(Locale.ROOT)

        fun addIfMatches(station: NearbyTransitStation) {
            if (station.name.isBlank()) return
            if (qLower.isNotEmpty() && !station.name.lowercase(Locale.ROOT).contains(qLower)) return
            val key = station.name.lowercase(Locale.ROOT)
            if (!merged.containsKey(key)) merged[key] = station
        }

        favorites.map(String::trim).filter(String::isNotEmpty).forEach {
            addIfMatches(NearbyTransitStation(name = it))
        }
        if (lat != null && lon != null && dbfClient.isConfigured()) {
            dbfClient.fetchNearbyStations(lat, lon).getOrNull()?.forEach(::addIfMatches)
        }
        if (qLower.length >= 2 && bahnvorhersageClient.isConfigured()) {
            bahnvorhersageClient.searchStations(query, limit).getOrNull()?.forEach {
                addIfMatches(NearbyTransitStation(name = it))
            }
        }
        if (qLower.length >= 2 && dbfClient.isConfigured() && merged.size < limit) {
            dbfClient.searchStations(query).getOrNull()?.forEach(::addIfMatches)
        }
        return merged.values.take(limit)
    }

    internal fun enrichJourneysWithDbf(
        journeys: List<TransitJourney>,
        liveBoard: TransitStationBoard,
    ): List<TransitJourney> {
        if (liveBoard.departures.isEmpty()) return journeys
        return journeys.map { journey ->
            val firstIdx = journey.legs.indexOfFirst { !it.isTransfer }
            if (firstIdx < 0) return@map journey
            val first = journey.legs[firstIdx]
            val normLine = normalizeLineKey(first.lineName)
            val depTimeHhmm = first.plannedDepartureIso.ifBlank { first.departureIso }.extractHhmm()
            val match = liveBoard.departures.firstOrNull { dep ->
                val lineMatches = normLine.isNotEmpty() && normalizeLineKey(dep.train) == normLine
                val timeMatches = depTimeHhmm.isNotEmpty() && dep.scheduledDeparture == depTimeHhmm
                lineMatches && timeMatches
            } ?: liveBoard.departures.firstOrNull { dep ->
                val lineMatches = normLine.isNotEmpty() && normalizeLineKey(dep.train) == normLine
                val destMatches = first.direction.isNotBlank() && dep.destination.equals(first.direction, ignoreCase = true)
                val timeMatches = depTimeHhmm.isNotEmpty() && dep.scheduledDeparture == depTimeHhmm
                lineMatches && destMatches && (depTimeHhmm.isEmpty() || timeMatches)
            } ?: return@map journey

            val enrichedFirst = first.copy(
                departurePlatform = match.platform.ifBlank { first.departurePlatform },
                plannedDeparturePlatform = match.scheduledPlatform.ifBlank { first.plannedDeparturePlatform },
                isCancelled = first.isCancelled || match.isCancelled,
                liveDelayMinutes = match.effectiveDelayMinutes,
                liveEnrichedBy = TransitProviderId.DBF,
                remarks = (first.remarks + match.messages).distinct(),
            )
            val updatedLegs = journey.legs.toMutableList().apply { this[firstIdx] = enrichedFirst }
            journey.copy(
                legs = updatedLegs,
                sources = journey.sources + TransitProviderId.DBF,
            )
        }
    }

    private fun normalizeLineKey(raw: String): String =
        raw.uppercase(Locale.ROOT).replace(Regex("[^A-Z0-9]"), "")

    private fun String.extractHhmm(): String =
        if (length >= 16 && this[10] == 'T') substring(11, 16)
        else if (length == 5 && this[2] == ':') this
        else ""
}
