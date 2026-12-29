// SPDX-License-Identifier: MIT
package de.faserf.transit

import de.faserf.network.FaserfHttpPool
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.time.Duration
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Pure-JVM HTTP client for self-hosted Bahn-Vorhersage instances (or a user-entered URL).
 * Strictly requires an explicit base URL (no silent fallback to `bahnvorhersage.de`).
 */
class BahnvorhersageClient(
    private val baseUrlProvider: () -> String,
    private val client: OkHttpClient = defaultClient,
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val stationCacheTtlMs: Long = STATION_LIST_TTL_MS,
    private val journeyCacheTtlMs: Long = JOURNEY_CACHE_TTL_MS,
) {
    private val stationLock = Mutex()
    private var cachedBaseForStations: String = ""
    private var cachedStations: List<String> = emptyList()
    private var stationsFetchedAtMs: Long = 0L

    private data class CachedJourneys(val key: String, val journeys: List<TransitJourney>, val atMs: Long)
    private val journeyLock = Mutex()
    private var cachedJourneys: CachedJourneys? = null

    fun normalizedBaseUrl(): String = baseUrlProvider().trim().trimEnd('/')

    fun isConfigured(): Boolean = normalizedBaseUrl().isNotBlank()

    suspend fun fetchStationList(forceRefresh: Boolean = false): Result<List<String>> = stationLock.withLock {
        val base = normalizedBaseUrl()
        if (base.isEmpty()) {
            return@withLock Result.failure(TransitNotConfiguredException(TransitProviderId.BAHNVORHERSAGE))
        }
        val now = nowMs()
        if (!forceRefresh &&
            cachedBaseForStations == base &&
            cachedStations.isNotEmpty() &&
            now - stationsFetchedAtMs < stationCacheTtlMs
        ) {
            return@withLock Result.success(cachedStations)
        }
        withContext(Dispatchers.IO) {
            runCatching {
                val req = Request.Builder()
                    .url("$base/api/station_list.json")
                    .header("Accept", "application/json")
                    .get()
                    .build()
                client.newCall(req).execute().use { resp ->
                    check(resp.isSuccessful) { "Bahn-Vorhersage station_list HTTP ${resp.code}" }
                    val arr = JSONObject(resp.body?.string().orEmpty()).optJSONArray("stations") ?: JSONArray()
                    val names = ArrayList<String>(arr.length())
                    for (i in 0 until arr.length()) {
                        val name = arr.optString(i).trim()
                        if (name.isNotEmpty()) names.add(name)
                    }
                    cachedBaseForStations = base
                    cachedStations = names
                    stationsFetchedAtMs = now
                    names
                }
            }
        }
    }

    suspend fun searchStations(query: String, limit: Int = 12): Result<List<String>> {
        val q = query.trim()
        if (q.length < 2) return Result.success(emptyList())
        return fetchStationList().map { stations ->
            val lower = q.lowercase(Locale.ROOT)
            val prefix = stations.filter { it.lowercase(Locale.ROOT).startsWith(lower) }
            val contains = stations.filter {
                val l = it.lowercase(Locale.ROOT)
                !l.startsWith(lower) && l.contains(lower)
            }
            (prefix + contains).take(limit.coerceIn(1, 50))
        }
    }

    suspend fun fetchJourneys(query: TransitConnectionQuery): Result<List<TransitJourney>> = journeyLock.withLock {
        val base = normalizedBaseUrl()
        if (base.isEmpty()) {
            return@withLock Result.failure(TransitNotConfiguredException(TransitProviderId.BAHNVORHERSAGE))
        }
        val start = query.start.trim()
        val dest = query.destination.trim()
        if (start.isEmpty() || dest.isEmpty()) {
            return@withLock Result.failure(IllegalArgumentException("Start and destination are required"))
        }
        val dateStr = query.dateTimeBerlin.trim().ifEmpty {
            ZonedDateTime.now(berlinZone).format(berlinDateFormatter)
        }
        val cacheKey = "$base|$start|$dest|$dateStr|${query.searchForArrival}|${query.onlyRegional}|${query.bike}|${query.minTransferMinutes}"
        val now = nowMs()
        cachedJourneys?.takeIf { it.key == cacheKey && now - it.atMs < journeyCacheTtlMs }?.let {
            return@withLock Result.success(it.journeys)
        }
        withContext(Dispatchers.IO) {
            runCatching {
                val payload = JSONObject().apply {
                    put("start", start)
                    put("destination", dest)
                    put("date", dateStr)
                    put("search_for_arrival", query.searchForArrival)
                    put("only_regional", query.onlyRegional)
                    put("bike", query.bike)
                    if (query.minTransferMinutes != null && query.minTransferMinutes > 0) {
                        put("transfer_time", query.minTransferMinutes)
                    }
                }
                val req = Request.Builder()
                    .url("$base/api/journeys")
                    .header("Accept", "application/json")
                    .post(payload.toString().toRequestBody(jsonMediaType))
                    .build()
                client.newCall(req).execute().use { resp ->
                    val raw = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        val apiError = runCatching { JSONObject(raw).optString("error") }.getOrNull()
                            ?.takeIf(String::isNotBlank)
                        error(apiError ?: "Bahn-Vorhersage journeys HTTP ${resp.code}")
                    }
                    parseJourneysJson(raw).also { parsed ->
                        cachedJourneys = CachedJourneys(cacheKey, parsed, now)
                    }
                }
            }
        }
    }

    suspend fun fetchArrivalBoard(station: String, limit: Int = 12): Result<TransitStationBoard> = withContext(Dispatchers.IO) {
        val base = normalizedBaseUrl()
        if (base.isEmpty()) {
            return@withContext Result.failure(TransitNotConfiguredException(TransitProviderId.BAHNVORHERSAGE))
        }
        val clean = station.trim()
        if (clean.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Station name is empty"))
        }
        runCatching {
            val payload = JSONObject().put("stop_name", clean)
            val req = Request.Builder()
                .url("$base/api/arrival-board")
                .header("Accept", "application/json")
                .post(payload.toString().toRequestBody(jsonMediaType))
                .build()
            client.newCall(req).execute().use { resp ->
                check(resp.isSuccessful) { "Bahn-Vorhersage arrival-board HTTP ${resp.code}" }
                parseArrivalBoardJson(clean, resp.body?.string().orEmpty(), limit)
            }
        }
    }

    companion object {
        const val STATION_LIST_TTL_MS = 7L * 24 * 60 * 60 * 1000L
        const val JOURNEY_CACHE_TTL_MS = 60_000L
        private val berlinZone: ZoneId = ZoneId.of("Europe/Berlin")
        private val berlinDateFormatter: DateTimeFormatter = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm", Locale.ROOT)
        private val jsonMediaType = "application/json; charset=utf-8".toMediaType()
        private val defaultClient = FaserfHttpPool.client(callTimeoutMs = 15_000, followRedirects = true)

        internal fun parseJourneysJson(json: String): List<TransitJourney> {
            val trimmed = json.trim()
            if (trimmed.isEmpty()) return emptyList()
            val arr = if (trimmed.startsWith("[")) {
                JSONArray(trimmed)
            } else {
                JSONObject(trimmed).optJSONArray("journeys") ?: JSONArray()
            }
            val result = ArrayList<TransitJourney>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val legsArr = obj.optJSONArray("legs") ?: continue
                val legs = ArrayList<TransitJourneyLeg>(legsArr.length())
                for (j in 0 until legsArr.length()) {
                    legsArr.optJSONObject(j)?.let { legs.add(parseLeg(it)) }
                }
                if (legs.isNotEmpty()) {
                    result.add(
                        TransitJourney(
                            legs = legs,
                            refreshToken = obj.optString("refreshToken").orEmpty(),
                            sources = setOf(TransitProviderId.BAHNVORHERSAGE),
                        ),
                    )
                }
            }
            return result
        }

        private fun parseLeg(obj: JSONObject): TransitJourneyLeg {
            val origin = obj.optJSONObject("origin")
            val dest = obj.optJSONObject("destination")
            val isTransfer = obj.optString("type").equals("transfer", ignoreCase = true) ||
                obj.optBoolean("walking", false)
            if (isTransfer) {
                val durMinutes = obj.optString("duration").takeIf(String::isNotBlank)
                    ?.let { runCatching { Duration.parse(it).toMinutes().toInt() }.getOrNull() }
                    ?: 0
                val rawScore = obj.optDouble("transferScore")
                return TransitJourneyLeg(
                    originName = origin?.optString("name").orEmpty(),
                    originEvaId = origin?.optString("id").orEmpty(),
                    destinationName = dest?.optString("name").orEmpty(),
                    destinationEvaId = dest?.optString("id").orEmpty(),
                    isTransfer = true,
                    transferDurationMinutes = durMinutes.coerceAtLeast(0),
                    transferScore = rawScore.takeIf { it.isFinite() },
                    identicalPhysicalPlatform = obj.optBoolean("identicalPhysicalPlatform", false),
                )
            }
            val line = obj.optJSONObject("line")
            val remarksArr = obj.optJSONArray("remarks")
            val remarks = buildList {
                if (remarksArr != null) {
                    for (i in 0 until remarksArr.length()) {
                        val r = remarksArr.optJSONObject(i)
                        val text = r?.optString("text")?.trim().orEmpty()
                        if (text.isNotEmpty()) add(text)
                    }
                }
            }
            return TransitJourneyLeg(
                originName = origin?.optString("name").orEmpty(),
                originEvaId = origin?.optString("id").orEmpty(),
                destinationName = dest?.optString("name").orEmpty(),
                destinationEvaId = dest?.optString("id").orEmpty(),
                departureIso = obj.optStringOrEmpty("departure"),
                plannedDepartureIso = obj.optStringOrEmpty("plannedDeparture"),
                departurePlatform = obj.optStringOrEmpty("departurePlatform"),
                plannedDeparturePlatform = obj.optStringOrEmpty("plannedDeparturePlatform"),
                arrivalIso = obj.optStringOrEmpty("arrival"),
                plannedArrivalIso = obj.optStringOrEmpty("plannedArrival"),
                arrivalPlatform = obj.optStringOrEmpty("arrivalPlatform"),
                plannedArrivalPlatform = obj.optStringOrEmpty("plannedArrivalPlatform"),
                lineName = line?.optStringOrEmpty("name").orEmpty(),
                productName = line?.optStringOrEmpty("productName").orEmpty(),
                direction = obj.optStringOrEmpty("direction"),
                operatorName = line?.optJSONObject("operator")?.optStringOrEmpty("name").orEmpty(),
                tripId = obj.optStringOrEmpty("tripId"),
                isCancelled = obj.optBoolean("cancelled", false),
                isRegional = line?.optBoolean("isRegio", false) ?: false,
                remarks = remarks,
                stopovers = parseStopovers(obj.optJSONArray("stopovers")),
                departureDelayPrediction = parseDelayPrediction(obj.optJSONObject("departureDelayPrediction")),
                arrivalDelayPrediction = parseDelayPrediction(obj.optJSONObject("arrivalDelayPrediction")),
            )
        }

        private fun parseStopovers(arr: JSONArray?): List<TransitStopover> {
            if (arr == null) return emptyList()
            val out = ArrayList<TransitStopover>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val stop = obj.optJSONObject("stop")
                val name = stop?.optStringOrEmpty("name").orEmpty()
                if (name.isEmpty()) continue
                out.add(
                    TransitStopover(
                        name = name,
                        evaId = stop?.optStringOrEmpty("id").orEmpty(),
                        arrival = obj.optStringOrEmpty("arrival"),
                        plannedArrival = obj.optStringOrEmpty("plannedArrival"),
                        arrivalPlatform = obj.optStringOrEmpty("arrivalPlatform"),
                        departure = obj.optStringOrEmpty("departure"),
                        plannedDeparture = obj.optStringOrEmpty("plannedDeparture"),
                        departurePlatform = obj.optStringOrEmpty("departurePlatform"),
                        isCancelled = obj.optBoolean("cancelled", false),
                    ),
                )
            }
            return out
        }

        private fun parseDelayPrediction(obj: JSONObject?): TransitDelayPrediction? {
            if (obj == null) return null
            val arr = obj.optJSONArray("predictions") ?: return null
            val probs = ArrayList<Double>(arr.length())
            for (i in 0 until arr.length()) {
                val v = arr.optDouble(i)
                probs.add(if (v.isFinite()) v else 0.0)
            }
            return TransitDelayPrediction(offsetMinutes = obj.optInt("offset", 0), probabilities = probs)
        }

        private fun parseArrivalBoardJson(station: String, json: String, limit: Int): TransitStationBoard {
            val trimmed = json.trim()
            val arr = if (trimmed.startsWith("[")) JSONArray(trimmed)
            else JSONObject(trimmed).optJSONArray("arrivals") ?: JSONArray()
            val departures = ArrayList<TransitDeparture>(minOf(arr.length(), limit))
            for (i in 0 until minOf(arr.length(), limit)) {
                val obj = arr.optJSONObject(i) ?: continue
                val line = obj.optJSONObject("line")?.optStringOrEmpty("name") ?: obj.optStringOrEmpty("line")
                val origin = obj.optJSONObject("stop")?.optStringOrEmpty("name")
                    ?: obj.optStringOrEmpty("provenance", "direction")
                val whenIso = obj.optStringOrEmpty("when", "plannedWhen")
                val hhmm = if (whenIso.length >= 16) whenIso.substring(11, 16) else whenIso
                val delayMin = (obj.optInt("delay", 0) / 60).coerceAtLeast(0)
                departures.add(
                    TransitDeparture(
                        train = line,
                        destination = origin,
                        platform = obj.optStringOrEmpty("platform"),
                        scheduledPlatform = obj.optStringOrEmpty("plannedPlatform"),
                        scheduledArrival = hhmm,
                        delayArrivalMinutes = delayMin,
                        isCancelled = obj.optBoolean("cancelled", false),
                        source = TransitProviderId.BAHNVORHERSAGE,
                    ),
                )
            }
            return TransitStationBoard(station = station, departures = departures, source = TransitProviderId.BAHNVORHERSAGE)
        }

        private fun JSONObject.optStringOrEmpty(vararg keys: String): String {
            for (k in keys) {
                val raw = opt(k)
                if (raw != null && raw !== JSONObject.NULL) {
                    val s = raw.toString().trim()
                    if (s.isNotEmpty() && s != "null") return s
                }
            }
            return ""
        }
    }
}
