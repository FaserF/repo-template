// SPDX-License-Identifier: MIT
package de.faserf.search

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import kotlin.math.exp

enum class SearchTimeBucket {
    MORNING, DAY, EVENING, NIGHT;

    companion object {
        fun fromHour(hourOfDay: Int): SearchTimeBucket = when (hourOfDay) {
            in 5..10 -> MORNING
            in 11..16 -> DAY
            in 17..22 -> EVENING
            else -> NIGHT
        }
    }
}

data class SearchUsageRecord(
    val itemId: String,
    val scopeId: String,
    val count: Int = 1,
    val lastUsedMs: Long = 0L,
    val queryPrefixCounts: Map<String, Int> = emptyMap(),
    val timeBuckets: Map<String, Int> = emptyMap(),
    val queryVector: FloatArray? = null,
)

/**
 * Adaptive personalization engine tracking:
 * - Exact query-prefix -> chosen item habit memory
 * - Time-of-day affinity (e.g., Smart Home & Media in evening, Finance & Docs in morning)
 * - Global frequency with exponential recency decay
 * - Recent searches history (deduplicated, bounded)
 */
class UniversalSearchPersonalizer(
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val onPersist: ((String) -> Unit)? = null,
) {
    private val lock = Any()
    private val records = LinkedHashMap<String, SearchUsageRecord>()
    private val recentQueries = ArrayDeque<String>()

    fun recordSelection(
        item: UniversalSearchItem,
        rawQuery: String,
        hourOfDay: Int = 12,
    ) {
        val now = clockMs()
        val prefix = normalizePrefix(rawQuery)
        val bucket = SearchTimeBucket.fromHour(hourOfDay).name
        val serialized = synchronized(lock) {
            val prev = records[item.id] ?: SearchUsageRecord(item.id, item.scope.id, 0, now)
            val nextPrefixes = prev.queryPrefixCounts.toMutableMap()
            if (prefix.length >= 2) {
                nextPrefixes[prefix] = (nextPrefixes[prefix] ?: 0) + 1
            }
            val nextBuckets = prev.timeBuckets.toMutableMap()
            nextBuckets[bucket] = (nextBuckets[bucket] ?: 0) + 1
            val qVec = if (prefix.length >= 2) SearchVectorRanker.embed(rawQuery) else null
            records[item.id] = prev.copy(
                scopeId = item.scope.id,
                count = prev.count + 1,
                lastUsedMs = now,
                queryPrefixCounts = nextPrefixes,
                timeBuckets = nextBuckets,
                queryVector = if (qVec != null) SearchVectorRanker.updateCentroid(prev.queryVector, qVec) else prev.queryVector,
            )
            trimRecordsLocked()
            val cleanedQuery = rawQuery.trim()
            if (cleanedQuery.length >= 2) {
                recentQueries.removeAll { it.equals(cleanedQuery, ignoreCase = true) }
                recentQueries.addFirst(cleanedQuery)
                while (recentQueries.size > MAX_RECENT_QUERIES) recentQueries.removeLast()
            }
            exportJsonLocked()
        }
        onPersist?.invoke(serialized)
    }

    fun recentQueries(): List<String> = synchronized(lock) { recentQueries.toList() }

    fun clearRecentQueries() {
        val serialized = synchronized(lock) {
            recentQueries.clear()
            exportJsonLocked()
        }
        onPersist?.invoke(serialized)
    }

    /** Returns an adaptive boost in `0.0..50.0` for [item] given [query] and current [hourOfDay]. */
    fun boostFor(item: UniversalSearchItem, query: String, hourOfDay: Int = 12): Double {
        val now = clockMs()
        val prefix = normalizePrefix(query)
        val bucket = SearchTimeBucket.fromHour(hourOfDay)
        val rec = synchronized(lock) { records[item.id] }
        var boost = timePrior(item.scope, bucket)
        if (rec == null) return boost

        val ageDays = ((now - rec.lastUsedMs).coerceAtLeast(0L)) / 86_400_000.0
        val decay = exp(-ageDays / 14.0)
        boost += (rec.count * 2.5).coerceAtMost(14.0) * decay

        if (prefix.length >= 2) {
            val direct = rec.queryPrefixCounts[prefix] ?: 0
            val partial = if (direct == 0) {
                rec.queryPrefixCounts.entries
                    .firstOrNull { it.key.startsWith(prefix) || prefix.startsWith(it.key) }
                    ?.value ?: 0
            } else 0
            boost += ((direct * 9.0) + (partial * 5.0)).coerceAtMost(24.0) * decay
            if (rec.queryVector != null) {
                val sim = SearchVectorRanker.cosineSimilarity(rec.queryVector, SearchVectorRanker.embed(query))
                if (sim > 0.25) {
                    boost += (sim * 16.0) * decay
                }
            }
        }
        val bucketCount = rec.timeBuckets[bucket.name] ?: 0
        boost += (bucketCount * 1.8).coerceAtMost(6.0)
        return boost.coerceIn(0.0, 50.0)
    }

    fun sectionAffinity(scope: SearchScope, hourOfDay: Int = 12): Double {
        val bucket = SearchTimeBucket.fromHour(hourOfDay)
        val learned = synchronized(lock) {
            records.values
                .filter { it.scopeId == scope.id }
                .sumOf { (it.timeBuckets[bucket.name] ?: 0) * 1.2 }
                .coerceAtMost(18.0)
        }
        return timePrior(scope, bucket) + learned
    }

    fun exportJson(): String = synchronized(lock) { exportJsonLocked() }

    fun importJson(raw: String) {
        if (raw.isBlank()) return
        runCatching {
            val root = JSONObject(raw)
            synchronized(lock) {
                records.clear()
                recentQueries.clear()
                val arr = root.optJSONArray("records") ?: JSONArray()
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val id = o.optString("id").takeIf { it.isNotBlank() } ?: continue
                    records[id] = SearchUsageRecord(
                        itemId = id,
                        scopeId = o.optString("s"),
                        count = o.optInt("c", 1),
                        lastUsedMs = o.optLong("t", 0L),
                        queryPrefixCounts = jsonToIntMap(o.optJSONObject("q")),
                        timeBuckets = jsonToIntMap(o.optJSONObject("b")),
                        queryVector = jsonToFloatArray(o.optJSONArray("v")),
                    )
                }
                val recents = root.optJSONArray("recents") ?: JSONArray()
                for (i in 0 until minOf(recents.length(), MAX_RECENT_QUERIES)) {
                    val q = recents.optString(i).trim()
                    if (q.isNotEmpty()) recentQueries.addLast(q)
                }
            }
        }
    }

    private fun timePrior(scope: SearchScope, bucket: SearchTimeBucket): Double = when (bucket) {
        SearchTimeBucket.MORNING -> when (scope) {
            SearchScope.FINANCE, SearchScope.PAPERLESS, SearchScope.SYSTEM -> 4.0
            SearchScope.APPS -> 3.0
            else -> 0.0
        }
        SearchTimeBucket.DAY -> when (scope) {
            SearchScope.APPS, SearchScope.SETTINGS, SearchScope.PAPERLESS, SearchScope.FINANCE -> 3.0
            else -> 0.0
        }
        SearchTimeBucket.EVENING, SearchTimeBucket.NIGHT -> when (scope) {
            SearchScope.SMART_HOME, SearchScope.MEDIA, SearchScope.MUSIC -> 5.0
            else -> 0.0
        }
    }

    private fun normalizePrefix(raw: String): String =
        raw.trim().lowercase(Locale.ROOT).take(12)

    private fun trimRecordsLocked() {
        if (records.size <= MAX_RECORDS) return
        val dropCount = records.size - MAX_RECORDS
        records.values
            .sortedBy { it.lastUsedMs }
            .take(dropCount)
            .forEach { records.remove(it.itemId) }
    }

    private fun exportJsonLocked(): String {
        val arr = JSONArray()
        records.values.forEach { r ->
            val obj = JSONObject()
                .put("id", r.itemId)
                .put("s", r.scopeId)
                .put("c", r.count)
                .put("t", r.lastUsedMs)
                .put("q", JSONObject(r.queryPrefixCounts))
                .put("b", JSONObject(r.timeBuckets))
            if (r.queryVector != null) {
                obj.put("v", JSONArray(SearchVectorRanker.toCompactList(r.queryVector)))
            }
            arr.put(obj)
        }
        val rec = JSONArray()
        recentQueries.forEach { rec.put(it) }
        return JSONObject().put("records", arr).put("recents", rec).toString()
    }

    private fun jsonToFloatArray(arr: JSONArray?): FloatArray? {
        if (arr == null || arr.length() != SearchVectorRanker.VECTOR_DIMS) return null
        return FloatArray(SearchVectorRanker.VECTOR_DIMS) { i -> arr.optDouble(i, 0.0).toFloat() }
    }

    private fun jsonToIntMap(obj: JSONObject?): Map<String, Int> {
        if (obj == null) return emptyMap()
        val out = LinkedHashMap<String, Int>()
        val keys = obj.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            out[k] = obj.optInt(k, 0)
        }
        return out
    }

    companion object {
        private const val MAX_RECORDS = 180
        private const val MAX_RECENT_QUERIES = 10
    }
}
