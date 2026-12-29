// SPDX-License-Identifier: MIT
package de.faserf.transit

import de.faserf.network.FaserfHttpPool
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

/**
 * Pure-JVM HTTP client for self-hosted DBF (`hassio-addons/dbf` port 8092 or compatible).
 * Strictly requires an explicit base URL (no silent fallback to public servers).
 */
class DbfTransitClient(
    private val baseUrlProvider: () -> String,
    private val defaultDataSourceProvider: () -> String = { DATA_SOURCE_AUTO },
    private val client: OkHttpClient = defaultClient,
) {
    fun normalizedBaseUrl(): String = baseUrlProvider().trim().trimEnd('/')

    fun isConfigured(): Boolean = normalizedBaseUrl().isNotBlank()

    suspend fun fetchDepartures(
        station: String,
        limit: Int = 12,
        dataSource: String = defaultDataSourceProvider(),
    ): Result<TransitStationBoard> = withContext(Dispatchers.IO) {
        val base = normalizedBaseUrl()
        if (base.isEmpty()) {
            return@withContext Result.failure(TransitNotConfiguredException(TransitProviderId.DBF))
        }
        val cleanStation = station.trim()
        if (cleanStation.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Station name is empty"))
        }
        val source = dataSource.trim().ifEmpty { DATA_SOURCE_AUTO }
        runCatching {
            val first = executeBoardRequest(base, cleanStation, limit, source)
            if (first.ambiguousCode != null) {
                val retry = executeBoardRequest(base, first.ambiguousCode, limit, source)
                if (retry.board.departures.isNotEmpty() || retry.errorMessage == null) {
                    return@runCatching retry.board.copy(
                        station = cleanStation,
                        resolvedCode = first.ambiguousCode,
                    )
                }
            }
            if (first.board.departures.isEmpty() && source == DATA_SOURCE_AUTO && first.errorMessage != null) {
                return@runCatching TransitStationBoard(
                    station = cleanStation,
                    departures = emptyList(),
                    source = TransitProviderId.DBF,
                    resolvedCode = first.ambiguousCode.orEmpty(),
                    dataSourceUsed = source,
                )
            }
            first.board
        }
    }

    /**
     * Resolves nearby stations via DBF `POST /_geolocation` (`lat`, `lon` form parameters).
     * Distances returned by DBF in kilometers are converted to meters and deduplicated.
     */
    suspend fun fetchNearbyStations(
        lat: Double,
        lon: Double,
        defaultWalkMinutes: Int = 5,
    ): Result<List<NearbyTransitStation>> = withContext(Dispatchers.IO) {
        val base = normalizedBaseUrl()
        if (base.isEmpty()) {
            return@withContext Result.failure(TransitNotConfiguredException(TransitProviderId.DBF))
        }
        if (!lat.isFinite() || !lon.isFinite()) {
            return@withContext Result.failure(IllegalArgumentException("Invalid coordinates"))
        }
        runCatching {
            val body = FormBody.Builder()
                .add("lat", lat.toString())
                .add("lon", lon.toString())
                .build()
            val req = Request.Builder()
                .url("$base/_geolocation")
                .header("Accept", "application/json")
                .post(body)
                .build()
            client.newCall(req).execute().use { resp ->
                check(resp.isSuccessful) { "DBF geolocation HTTP ${resp.code}" }
                TransitLocationResolver.parseNearbyStationsJson(
                    json = resp.body?.string().orEmpty(),
                    userLat = lat,
                    userLon = lon,
                    defaultWalkMinutes = defaultWalkMinutes,
                )
            }
        }
    }

    /** Looks up ambiguous station candidates directly from DBF JSON response. */
    suspend fun searchStations(query: String): Result<List<NearbyTransitStation>> = withContext(Dispatchers.IO) {
        val base = normalizedBaseUrl()
        if (base.isEmpty()) {
            return@withContext Result.failure(TransitNotConfiguredException(TransitProviderId.DBF))
        }
        val clean = query.trim()
        if (clean.length < 2) return@withContext Result.success(emptyList())
        runCatching {
            val encoded = encodePathSegment(clean)
            val req = Request.Builder()
                .url("$base/$encoded.json?version=3&limit=1")
                .header("Accept", "application/json")
                .get()
                .build()
            client.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if ((!resp.isSuccessful && resp.code != 300) || raw.isBlank()) return@use emptyList()
                val root = runCatching { JSONObject(raw) }.getOrNull() ?: return@use emptyList()
                val candidates = root.optJSONArray("candidates") ?: return@use if (root.has("departures")) {
                    listOf(NearbyTransitStation(name = clean))
                } else {
                    emptyList()
                }
                buildList {
                    for (i in 0 until candidates.length()) {
                        val obj = candidates.optJSONObject(i) ?: continue
                        val name = obj.optString("name").trim()
                        val code = obj.optString("code").trim()
                        if (name.isNotEmpty()) {
                            add(NearbyTransitStation(name = name, ds100 = code))
                        }
                    }
                }
            }
        }
    }

    private data class BoardFetchOutcome(
        val board: TransitStationBoard,
        val ambiguousCode: String? = null,
        val errorMessage: String? = null,
    )

    private fun executeBoardRequest(
        base: String,
        stationOrCode: String,
        limit: Int,
        dataSource: String,
    ): BoardFetchOutcome {
        val encoded = encodePathSegment(stationOrCode)
        val params = buildList {
            if (dataSource != DATA_SOURCE_AUTO && dataSource.contains('=')) {
                add(dataSource)
            }
            add("version=3")
            add("limit=${limit.coerceIn(1, 50)}")
        }.joinToString("&")
        val url = "$base/$encoded.json?$params"
        val req = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .get()
            .build()
        client.newCall(req).execute().use { resp ->
            check(resp.isSuccessful || resp.code == 300) { "DBF HTTP ${resp.code} for $stationOrCode" }
            val raw = resp.body?.string().orEmpty()
            val root = runCatching { JSONObject(raw) }.getOrNull()
            val error = root?.optString("error")?.trim()?.takeIf(String::isNotEmpty)
            if (error != null) {
                val candidateCode = root.optJSONArray("candidates")
                    ?.optJSONObject(0)
                    ?.optString("code")
                    ?.trim()
                    ?.takeIf(String::isNotEmpty)
                val empty = TransitStationBoard(
                    station = stationOrCode,
                    departures = emptyList(),
                    source = TransitProviderId.DBF,
                    dataSourceUsed = dataSource,
                )
                return BoardFetchOutcome(empty, ambiguousCode = candidateCode, errorMessage = error)
            }
            val parsed = TransitDepartureFormatter.parseDbfJson(
                station = stationOrCode,
                json = raw,
                limit = limit,
                dataSourceUsed = dataSource,
            )
            return BoardFetchOutcome(parsed)
        }
    }

    private fun encodePathSegment(raw: String): String =
        URLEncoder.encode(raw, StandardCharsets.UTF_8.name()).replace("+", "%20")

    companion object {
        const val DATA_SOURCE_AUTO = "auto"
        private val defaultClient = FaserfHttpPool.client(callTimeoutMs = 10_000, followRedirects = true)
    }
}
