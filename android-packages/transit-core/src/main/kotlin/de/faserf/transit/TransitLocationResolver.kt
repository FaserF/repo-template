// SPDX-License-Identifier: MIT
package de.faserf.transit

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import kotlin.math.asin
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Location-aware transit helpers: station config parsing, distance/walk estimates,
 * fixed DBF `POST /_geolocation` (`candidates` + km->m + dedup) parsing, leave-now advice,
 * and bidirectional grouping.
 */
object TransitLocationResolver {
    private const val MIN_WALK_MINUTES = 1
    private const val MAX_WALK_MINUTES = 45
    private const val DEFAULT_METERS_PER_MINUTE = 80.0
    private const val EARTH_RADIUS_METERS = 6_371_000.0
    private const val LEAVE_NOW_THRESHOLD_MINUTES = 2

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

    fun estimateWalkMinutes(
        distanceMeters: Int,
        metersPerMinute: Double = DEFAULT_METERS_PER_MINUTE,
    ): Int {
        if (distanceMeters <= 0) return MIN_WALK_MINUTES
        val speed = if (metersPerMinute.isFinite() && metersPerMinute > 0.0) metersPerMinute else DEFAULT_METERS_PER_MINUTE
        return ceil(distanceMeters / speed).toInt().coerceIn(MIN_WALK_MINUTES, MAX_WALK_MINUTES)
    }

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
     * Parses DBF `POST /_geolocation` (`candidates` in **kilometers**) as well as generic
     * `stations`/`results`/`items` arrays. Deduplicates by EVA/name preferring non-HAFAS / DS100 entries.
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
            val evaId = obj.optFirstString("eva", "id")
            val ds100 = obj.optFirstString("ds100", "code")
            val lat = obj.optFirstDouble("lat", "latitude")
            val lon = obj.optFirstDouble("lon", "longitude")
            val hafasRaw = obj.opt("hafas")
            val isHafas = when (hafasRaw) {
                is Number -> hafasRaw.toInt() != 0
                is String -> hafasRaw.isNotBlank() && hafasRaw != "0" && !hafasRaw.equals("false", true)
                is Boolean -> hafasRaw
                else -> false
            }
            val rawDistance = obj.optFirstDouble("distance", "distance_m")
            val distanceMeters = when {
                rawDistance != null && rawDistance > 0.0 -> {
                    val looksLikeKm = isDbfCandidates || (obj.has("distance") && !obj.has("distance_m") && rawDistance < 50.0 && rawDistance % 1.0 != 0.0)
                    if (looksLikeKm) (rawDistance * 1000.0).roundToInt() else rawDistance.roundToInt()
                }
                userLat != null && userLon != null && lat != null && lon != null ->
                    haversineMeters(userLat, userLon, lat, lon)
                else -> 0
            }
            val walkMinutes = if (distanceMeters > 0) estimateWalkMinutes(distanceMeters) else safeDefault
            val candidate = NearbyTransitStation(
                name = name,
                evaId = evaId,
                ds100 = ds100,
                latitude = lat ?: 0.0,
                longitude = lon ?: 0.0,
                distanceMeters = distanceMeters,
                walkMinutes = walkMinutes,
                isHafas = isHafas,
            )
            val dedupKey = evaId.ifBlank { name.lowercase(Locale.ROOT) }
            val existing = byKey[dedupKey]
            if (existing == null || shouldReplace(existing, candidate)) {
                byKey[dedupKey] = candidate
            }
        }
        return byKey.values.sortedWith(compareBy<NearbyTransitStation> { it.distanceMeters }.thenBy { it.name })
    }

    private fun shouldReplace(existing: NearbyTransitStation, candidate: NearbyTransitStation): Boolean {
        if (existing.isHafas && !candidate.isHafas) return true
        if (existing.ds100.isBlank() && candidate.ds100.isNotBlank()) return true
        if (existing.latitude == 0.0 && candidate.latitude != 0.0) return true
        return false
    }

    fun computeWalkAdvice(
        departure: TransitDeparture,
        walkMinutes: Int,
        german: Boolean = false,
    ): TransitWalkAdvice {
        val safeWalk = walkMinutes.coerceIn(MIN_WALK_MINUTES, MAX_WALK_MINUTES)
        if (departure.isCancelled) {
            return TransitWalkAdvice(TransitReachability.UNREACHABLE, null, safeWalk, if (german) "Ausfall" else "Cancelled")
        }
        val minutesUntil = departure.minutesUntilDeparture
            ?: return TransitWalkAdvice(TransitReachability.UNKNOWN, null, safeWalk, "")
        val leaveIn = minutesUntil - safeWalk
        return when {
            leaveIn < 0 -> TransitWalkAdvice(
                TransitReachability.UNREACHABLE,
                leaveIn,
                safeWalk,
                if (german) "Zu spät" else "Too late",
            )
            leaveIn <= LEAVE_NOW_THRESHOLD_MINUTES -> TransitWalkAdvice(
                TransitReachability.LEAVE_NOW,
                leaveIn,
                safeWalk,
                if (german) "Jetzt los!" else "Leave now!",
            )
            else -> TransitWalkAdvice(
                TransitReachability.LEAVE_IN_X,
                leaveIn,
                safeWalk,
                if (german) "Los in $leaveIn min" else "Leave in $leaveIn min",
            )
        }
    }

    fun groupByDirection(
        departures: List<TransitDeparture>,
        maxGroups: Int = 2,
    ): List<TransitDirectionGroup> {
        if (departures.isEmpty() || maxGroups <= 0) return emptyList()
        val buckets = LinkedHashMap<String, MutableList<TransitDeparture>>()
        for (dep in departures) {
            val key = dep.destination.trim().ifBlank { dep.train.trim() }.ifBlank { "?" }
            buckets.getOrPut(key.lowercase(Locale.ROOT)) { mutableListOf() }.add(dep)
        }
        return buckets.values.take(maxGroups).map { list ->
            val first = list.first()
            val label = first.destination.trim().ifBlank { first.train.trim() }.ifBlank { "?" }
            val platform = list.firstNotNullOfOrNull { it.platform.trim().takeIf(String::isNotEmpty) }.orEmpty()
            TransitDirectionGroup(directionLabel = label, platformHint = platform, departures = list)
        }
    }

    private fun JSONObject.optFirstString(vararg keys: String): String {
        for (key in keys) {
            val value = opt(key)
            if (value != null && value !== JSONObject.NULL) {
                val text = value.toString().trim()
                if (text.isNotEmpty() && text != "null") return text
            }
        }
        return ""
    }

    private fun JSONObject.optFirstDouble(vararg keys: String): Double? {
        for (key in keys) {
            val value = opt(key)
            when (value) {
                is Number -> value.toDouble().takeIf(Double::isFinite)?.let { return it }
                is String -> value.trim().toDoubleOrNull()?.takeIf(Double::isFinite)?.let { return it }
            }
        }
        return null
    }
}
