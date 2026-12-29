// SPDX-License-Identifier: MIT
package de.faserf.integration.transit

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import kotlin.math.asin
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** Parsed station configuration entry with optional walking time. */
data class TransitStationEntry(
    val name: String,
    val walkMinutes: Int,
)

/** Nearby transit station discovered via coordinates or station search API. */
data class NearbyTransitStation(
    val name: String,
    val evaId: String = "",
    val latitude: Double = 0.0,
    val longitude: Double = 0.0,
    val distanceMeters: Int = 0,
    val walkMinutes: Int = 5,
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

/**
 * Location-aware transit helpers: station config parsing, distance/walk estimates,
 * nearby station JSON parsing, leave-now advice, and bidirectional grouping.
 */
object TransitLocationResolver {
    private const val MIN_WALK_MINUTES = 1
    private const val MAX_WALK_MINUTES = 45
    private const val DEFAULT_METERS_PER_MINUTE = 80.0
    private const val EARTH_RADIUS_METERS = 6_371_000.0
    private const val LEAVE_NOW_THRESHOLD_MINUTES = 2

    /**
     * Parses comma-separated station strings with optional `:walkMin` suffix
     * (e.g. `"Central:6, Harbor:12, Market"`), clamping walk minutes to `1..45`.
     */
    fun parseStationConfigs(raw: String, defaultWalkMinutes: Int = 5): List<TransitStationEntry> {
        if (raw.isBlank()) return emptyList()
        val safeDefault = defaultWalkMinutes.coerceIn(MIN_WALK_MINUTES, MAX_WALK_MINUTES)
        return raw.split(",").mapNotNull { token ->
            val trimmed = token.trim()
            if (trimmed.isEmpty()) return@mapNotNull null
            val colonIdx = trimmed.lastIndexOf(':')
            if (colonIdx >= 0) {
                val suffix = trimmed.substring(colonIdx + 1).trim().toIntOrNull()
                if (suffix != null) {
                    val name = trimmed.substring(0, colonIdx).trim()
                    if (name.isEmpty()) return@mapNotNull null
                    return@mapNotNull TransitStationEntry(
                        name = name,
                        walkMinutes = suffix.coerceIn(MIN_WALK_MINUTES, MAX_WALK_MINUTES),
                    )
                }
            }
            TransitStationEntry(name = trimmed, walkMinutes = safeDefault)
        }
    }

    /** Estimates walking duration in minutes rounded up and clamped to `1..45`. */
    fun estimateWalkMinutes(
        distanceMeters: Int,
        metersPerMinute: Double = DEFAULT_METERS_PER_MINUTE,
    ): Int {
        if (distanceMeters <= 0) return MIN_WALK_MINUTES
        val speed = if (metersPerMinute.isFinite() && metersPerMinute > 0.0) {
            metersPerMinute
        } else {
            DEFAULT_METERS_PER_MINUTE
        }
        return ceil(distanceMeters / speed).toInt().coerceIn(MIN_WALK_MINUTES, MAX_WALK_MINUTES)
    }

    /** Computes great-circle distance in meters using the Haversine formula. */
    fun haversineMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Int {
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val rLat1 = Math.toRadians(lat1)
        val rLat2 = Math.toRadians(lat2)
        val sinHalfLat = sin(dLat / 2.0)
        val sinHalfLon = sin(dLon / 2.0)
        val a = sinHalfLat * sinHalfLat + cos(rLat1) * cos(rLat2) * sinHalfLon * sinHalfLon
        val c = 2.0 * asin(sqrt(a.coerceIn(0.0, 1.0)))
        return (EARTH_RADIUS_METERS * c).roundToInt()
    }

    /**
     * Parses DBF `POST /_geolocation` (`candidates` in km), `/_auto`, `/stations`, or generic nearby station JSON payloads.
     * Supports root arrays or objects containing `candidates`, `stations`, `results`, or `items`.
     */
    fun parseNearbyStationsJson(
        json: String,
        userLat: Double? = null,
        userLon: Double? = null,
        defaultWalkMinutes: Int = 5,
    ): List<NearbyTransitStation> {
        if (json.isBlank()) return emptyList()
        val safeDefault = defaultWalkMinutes.coerceIn(MIN_WALK_MINUTES, MAX_WALK_MINUTES)
        val isDbfCandidates: Boolean
        val array = try {
            val trimmed = json.trim()
            if (trimmed.startsWith("[")) {
                isDbfCandidates = false
                JSONArray(trimmed)
            } else {
                val root = JSONObject(trimmed)
                val candidates = root.optJSONArray("candidates")
                isDbfCandidates = candidates != null
                candidates
                    ?: root.optJSONArray("stations")
                    ?: root.optJSONArray("results")
                    ?: root.optJSONArray("items")
                    ?: JSONArray()
            }
        } catch (_: Exception) {
            return emptyList()
        }

        val byKey = LinkedHashMap<String, NearbyTransitStation>()
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val name = obj.optFirstString("name", "title")
            if (name.isBlank()) continue
            val evaId = obj.optFirstString("ds100", "eva", "id")
            val lat = obj.optFirstDouble("lat", "latitude")
            val lon = obj.optFirstDouble("lon", "longitude")
            val rawDistance = obj.optFirstDouble("distance", "distance_m")
            val distanceMeters = when {
                rawDistance != null && rawDistance > 0.0 -> {
                    val looksLikeKm = isDbfCandidates || (obj.has("distance") && !obj.has("distance_m") && rawDistance < 50.0 && rawDistance % 1.0 != 0.0)
                    if (looksLikeKm) (rawDistance * 1000.0).roundToInt() else rawDistance.roundToInt()
                }
                userLat != null && userLon != null && lat != null && lon != null ->
                    haversineMeters(userLat, userLon, lat, lon)
                rawDistance != null -> rawDistance.roundToInt().coerceAtLeast(0)
                else -> 0
            }
            val walkMinutes = if (distanceMeters > 0) estimateWalkMinutes(distanceMeters) else safeDefault
            val candidate = NearbyTransitStation(
                name = name,
                evaId = evaId,
                latitude = lat ?: 0.0,
                longitude = lon ?: 0.0,
                distanceMeters = distanceMeters,
                walkMinutes = walkMinutes,
            )
            val dedupKey = obj.optFirstString("eva").ifBlank { name.lowercase(Locale.ROOT) }
            val existing = byKey[dedupKey]
            val hafasRaw = obj.opt("hafas")
            val isHafas = (hafasRaw is Number && hafasRaw.toInt() != 0) ||
                (hafasRaw is String && hafasRaw.isNotBlank() && hafasRaw != "0")
            if (existing == null || (!isHafas && existing.evaId.all(Char::isDigit) && evaId.any(Char::isLetter))) {
                byKey[dedupKey] = candidate
            }
        }
        return byKey.values.sortedBy { it.distanceMeters }
    }

    /** Computes leave-now reachability advice for a [departure] given [walkMinutes]. */
    fun computeWalkAdvice(
        departure: TransitDeparture,
        walkMinutes: Int,
        german: Boolean = false,
    ): TransitWalkAdvice {
        val safeWalk = walkMinutes.coerceIn(MIN_WALK_MINUTES, MAX_WALK_MINUTES)
        if (departure.isCancelled) {
            return TransitWalkAdvice(
                reachability = TransitReachability.UNREACHABLE,
                leaveInMinutes = null,
                walkMinutes = safeWalk,
                label = if (german) "Ausfall" else "Cancelled",
            )
        }
        val minutesUntil = departure.minutesUntilDeparture
            ?: return TransitWalkAdvice(
                reachability = TransitReachability.UNKNOWN,
                leaveInMinutes = null,
                walkMinutes = safeWalk,
                label = "",
            )
        val leaveIn = minutesUntil - safeWalk
        return when {
            leaveIn < 0 -> TransitWalkAdvice(
                reachability = TransitReachability.UNREACHABLE,
                leaveInMinutes = leaveIn,
                walkMinutes = safeWalk,
                label = if (german) "Nicht erreichbar" else "Unreachable",
            )
            leaveIn <= LEAVE_NOW_THRESHOLD_MINUTES -> TransitWalkAdvice(
                reachability = TransitReachability.LEAVE_NOW,
                leaveInMinutes = leaveIn,
                walkMinutes = safeWalk,
                label = if (german) "Jetzt los!" else "Leave now!",
            )
            else -> TransitWalkAdvice(
                reachability = TransitReachability.LEAVE_IN_X,
                leaveInMinutes = leaveIn,
                walkMinutes = safeWalk,
                label = if (german) "In $leaveIn Min. los" else "Leave in $leaveIn min",
            )
        }
    }

    /**
     * Groups departures by normalized direction/destination label, determines the most
     * common platform hint per group, and orders groups by earliest departure.
     */
    fun groupByDirection(
        departures: List<TransitDeparture>,
        german: Boolean = false,
    ): List<TransitDirectionGroup> {
        if (departures.isEmpty()) return emptyList()
        val buckets = LinkedHashMap<String, Pair<String, MutableList<TransitDeparture>>>()
        for (dep in departures) {
            val label = resolveDirectionLabel(dep, german)
            val key = label.lowercase(Locale.ROOT)
            val existing = buckets[key]
            if (existing != null) {
                existing.second.add(dep)
            } else {
                buckets[key] = label to mutableListOf(dep)
            }
        }
        val departureComparator = compareBy<TransitDeparture>(
            { it.minutesUntilDeparture ?: Int.MAX_VALUE },
            { it.scheduledDeparture.trim().ifEmpty { "\uffff" } },
        )
        return buckets.values.map { (label, items) ->
            val sortedItems = items.sortedWith(departureComparator)
            TransitDirectionGroup(
                directionLabel = label,
                platformHint = resolveMostCommonPlatform(sortedItems),
                departures = sortedItems,
            )
        }.sortedWith(
            compareBy<TransitDirectionGroup>(
                { group -> group.departures.mapNotNull { it.minutesUntilDeparture }.minOrNull() ?: Int.MAX_VALUE },
                { group -> group.departures.map { it.scheduledDeparture.trim() }.filter(String::isNotEmpty).minOrNull() ?: "\uffff" },
            ),
        )
    }

    private fun resolveDirectionLabel(dep: TransitDeparture, german: Boolean): String {
        val destination = dep.destination.trim()
        if (destination.isNotEmpty()) return destination
        val platform = dep.platform.trim()
        if (platform.isNotEmpty()) return if (german) "Gleis $platform" else "Platform $platform"
        return if (german) "Unbekannt" else "Unknown"
    }

    private fun resolveMostCommonPlatform(departures: List<TransitDeparture>): String {
        val counts = LinkedHashMap<String, Int>()
        for (dep in departures) {
            val plat = dep.platform.trim()
            if (plat.isNotEmpty()) {
                counts[plat] = (counts[plat] ?: 0) + 1
            }
        }
        return counts.maxByOrNull { it.value }?.key.orEmpty()
    }

    private fun JSONObject.optFirstString(vararg keys: String): String = keys.firstNotNullOfOrNull { key ->
        if (has(key) && !isNull(key)) optString(key, "").trim().takeIf(String::isNotEmpty) else null
    }.orEmpty()

    private fun JSONObject.optFirstDouble(vararg keys: String): Double? = keys.firstNotNullOfOrNull { key ->
        if (!has(key) || isNull(key)) {
            null
        } else {
            when (val value = opt(key)) {
                is Number -> value.toDouble().takeIf(Double::isFinite)
                is String -> value.trim().toDoubleOrNull()?.takeIf(Double::isFinite)
                else -> null
            }
        }
    }
}
