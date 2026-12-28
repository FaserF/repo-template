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
    val contextBuckets: Map<String, Int> = emptyMap(),
    val queryVector: FloatArray? = null,
)

/** Optional cross-device sync adapter (e.g., Hermes PG18 pgvector API). */
interface SearchPersonalizationSync {
    fun pushSignalAsync(
        item: UniversalSearchItem,
        rawQuery: String,
        hourOfDay: Int,
        contextMode: UserContextMode = UserContextMode.HOME,
    )
    suspend fun pullProfileJson(): String?
}

/**
 * Adaptive personalization engine tracking:
 * - Exact query-prefix -> chosen item habit memory
 * - Time-of-day affinity (Smart Home & Media in evening, Scrum/Finance/Docs in morning/day)
 * - Global frequency with exponential recency decay & Cusm LEARNING_THRESHOLD blend
 * - Zero-latency on-device item + query vector semantic similarity
 * - CRDT bidirectional merge with central Hermes Hub PG18 pgvector profile
 */
class UniversalSearchPersonalizer(
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val onPersist: ((String) -> Unit)? = null,
    var syncAdapter: SearchPersonalizationSync? = null,
) {
    private val lock = Any()
    private val records = LinkedHashMap<String, SearchUsageRecord>()
    private val recentQueries = ArrayDeque<String>()

    fun totalInteractions(): Int = synchronized(lock) { records.values.sumOf { it.count } }

    fun recordSelection(
        item: UniversalSearchItem,
        rawQuery: String,
        hourOfDay: Int = 12,
        contextMode: UserContextMode = UserContextMode.HOME,
    ) {
        val now = clockMs()
        val prefix = normalizePrefix(rawQuery)
        val bucket = SearchTimeBucket.fromHour(hourOfDay).name
        val ctxKey = contextMode.id
        val serialized = synchronized(lock) {
            val prev = records[item.id] ?: SearchUsageRecord(item.id, item.scope.id, 0, now)
            val nextPrefixes = prev.queryPrefixCounts.toMutableMap()
            if (prefix.length >= 2) {
                nextPrefixes[prefix] = (nextPrefixes[prefix] ?: 0) + 1
            }
            val nextBuckets = prev.timeBuckets.toMutableMap()
            nextBuckets[bucket] = (nextBuckets[bucket] ?: 0) + 1
            val nextContexts = prev.contextBuckets.toMutableMap()
            nextContexts[ctxKey] = (nextContexts[ctxKey] ?: 0) + 1
            val qVec = if (prefix.length >= 2) SearchVectorRanker.embed(rawQuery) else null
            records[item.id] = prev.copy(
                scopeId = item.scope.id,
                count = prev.count + 1,
                lastUsedMs = now,
                queryPrefixCounts = nextPrefixes,
                timeBuckets = nextBuckets,
                contextBuckets = nextContexts,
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
        syncAdapter?.pushSignalAsync(item, rawQuery, hourOfDay, contextMode)
    }

    suspend fun syncFromRemote(): Boolean {
        val adapter = syncAdapter ?: return false
        val json = adapter.pullProfileJson() ?: return false
        return mergeRemoteProfileJson(json)
    }

    fun recentQueries(): List<String> = synchronized(lock) { recentQueries.toList() }

    fun clearRecentQueries() {
        val serialized = synchronized(lock) {
            recentQueries.clear()
            exportJsonLocked()
        }
        onPersist?.invoke(serialized)
    }

    /** Returns an adaptive boost in `0.0..60.0` for [item] given [query], [hourOfDay] & [contextMode]. */
    fun boostFor(
        item: UniversalSearchItem,
        query: String,
        hourOfDay: Int = 12,
        contextMode: UserContextMode = UserContextMode.HOME,
    ): Double {
        val now = clockMs()
        val prefix = normalizePrefix(query)
        val bucket = SearchTimeBucket.fromHour(hourOfDay)
        val (rec, totalCount) = synchronized(lock) {
            records[item.id] to records.values.sumOf { it.count }
        }
        var boost = timePrior(item.scope, bucket) + UserContextClassifier.scopePrior(item.scope, contextMode) * 0.6
        if (prefix.length >= 3) {
            val itemSim = SearchVectorRanker.cosineSimilarity(
                SearchVectorRanker.embed(query),
                SearchVectorRanker.embed(SearchVectorRanker.itemSignature(item)),
            )
            if (itemSim > 0.25) boost += (itemSim * 12.0)
        }
        if (rec == null) return boost.coerceIn(0.0, 60.0)

        val ageDays = ((now - rec.lastUsedMs).coerceAtLeast(0L)) / 86_400_000.0
        val decay = exp(-ageDays / 14.0)
        val ramp = if (CusmSearchScorer.isSmartModeActive(totalCount)) 1.0 else (0.55 + 0.45 * (totalCount.toDouble() / CusmSearchScorer.LEARNING_THRESHOLD))
        boost += (rec.count * 2.5).coerceAtMost(14.0) * decay * ramp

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
                    boost += (sim * 16.0) * decay * ramp
                }
            }
        }
        val bucketCount = rec.timeBuckets[bucket.name] ?: 0
        boost += (bucketCount * 1.8).coerceAtMost(6.0) * ramp
        val ctxCount = rec.contextBuckets[contextMode.id] ?: 0
        boost += (ctxCount * 3.5).coerceAtMost(14.0) * decay
        return boost.coerceIn(0.0, 60.0)
    }

    fun sectionAffinity(
        scope: SearchScope,
        hourOfDay: Int = 12,
        contextMode: UserContextMode = UserContextMode.HOME,
    ): Double {
        val bucket = SearchTimeBucket.fromHour(hourOfDay)
        val learned = synchronized(lock) {
            records.values
                .filter { it.scopeId == scope.id }
                .sumOf { ((it.timeBuckets[bucket.name] ?: 0) * 1.2) + ((it.contextBuckets[contextMode.id] ?: 0) * 1.6) }
                .coerceAtMost(22.0)
        }
        return timePrior(scope, bucket) + UserContextClassifier.scopePrior(scope, contextMode) + learned
    }

    fun exportJson(): String = synchronized(lock) { exportJsonLocked() }

    fun importJson(raw: String) {
        if (raw.isBlank()) return
        runCatching {
            val root = JSONObject(raw)
            synchronized(lock) {
                records.clear()
                recentQueries.clear()
                parseRecordsArray(root.optJSONArray("records")).forEach { records[it.itemId] = it }
                val recents = root.optJSONArray("recents") ?: JSONArray()
                for (i in 0 until minOf(recents.length(), MAX_RECENT_QUERIES)) {
                    val q = recents.optString(i).trim()
                    if (q.isNotEmpty()) recentQueries.addLast(q)
                }
            }
        }
    }

    /** Safe CRDT merge from central Hermes PG18 profile (keeps max counts, merges maps & EMA vectors). */
    fun mergeRemoteProfileJson(raw: String): Boolean {
        if (raw.isBlank()) return false
        val serialized = runCatching {
            val root = JSONObject(raw)
            synchronized(lock) {
                for (remote in parseRecordsArray(root.optJSONArray("records"))) {
                    val local = records[remote.itemId]
                    if (local == null) {
                        records[remote.itemId] = remote
                    } else {
                        val mergedPrefixes = LinkedHashMap(local.queryPrefixCounts)
                        remote.queryPrefixCounts.forEach { (k, v) -> mergedPrefixes[k] = maxOf(mergedPrefixes[k] ?: 0, v) }
                        val mergedBuckets = LinkedHashMap(local.timeBuckets)
                        remote.timeBuckets.forEach { (k, v) -> mergedBuckets[k] = maxOf(mergedBuckets[k] ?: 0, v) }
                        val mergedContexts = LinkedHashMap(local.contextBuckets)
                        remote.contextBuckets.forEach { (k, v) -> mergedContexts[k] = maxOf(mergedContexts[k] ?: 0, v) }
                        val mergedVec = when {
                            remote.queryVector == null -> local.queryVector
                            local.queryVector == null -> remote.queryVector
                            else -> SearchVectorRanker.updateCentroid(local.queryVector, remote.queryVector, weight = 0.5f)
                        }
                        records[remote.itemId] = local.copy(
                            scopeId = local.scopeId.ifBlank { remote.scopeId },
                            count = maxOf(local.count, remote.count),
                            lastUsedMs = maxOf(local.lastUsedMs, remote.lastUsedMs),
                            queryPrefixCounts = mergedPrefixes,
                            timeBuckets = mergedBuckets,
                            contextBuckets = mergedContexts,
                            queryVector = mergedVec,
                        )
                    }
                }
                val remoteRecents = root.optJSONArray("recents") ?: JSONArray()
                for (i in 0 until remoteRecents.length()) {
                    val rq = remoteRecents.optString(i).trim()
                    if (rq.length >= 2 && recentQueries.none { it.equals(rq, ignoreCase = true) }) {
                        if (recentQueries.size < MAX_RECENT_QUERIES) recentQueries.addLast(rq)
                    }
                }
                trimRecordsLocked()
                exportJsonLocked()
            }
        }.getOrNull() ?: return false
        onPersist?.invoke(serialized)
        return true
    }

    private fun parseRecordsArray(arr: JSONArray?): List<SearchUsageRecord> {
        if (arr == null) return emptyList()
        val out = mutableListOf<SearchUsageRecord>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optString("id").takeIf { it.isNotBlank() } ?: continue
            out += SearchUsageRecord(
                itemId = id,
                scopeId = o.optString("s"),
                count = o.optInt("c", 1),
                lastUsedMs = o.optLong("t", 0L),
                queryPrefixCounts = jsonToIntMap(o.optJSONObject("q")),
                timeBuckets = jsonToIntMap(o.optJSONObject("b")),
                contextBuckets = jsonToIntMap(o.optJSONObject("ctx")),
                queryVector = jsonToFloatArray(o.optJSONArray("v")),
            )
        }
        return out
    }

    private fun timePrior(scope: SearchScope, bucket: SearchTimeBucket): Double = when (bucket) {
        SearchTimeBucket.MORNING -> when (scope) {
            SearchScope.SCRUM, SearchScope.HERMES, SearchScope.FINANCE, SearchScope.PAPERLESS, SearchScope.SYSTEM -> 4.0
            SearchScope.APPS -> 3.0
            else -> 0.0
        }
        SearchTimeBucket.DAY -> when (scope) {
            SearchScope.APPS, SearchScope.SCRUM, SearchScope.HERMES, SearchScope.SETTINGS, SearchScope.FINANCE -> 3.0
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
                .put("ctx", JSONObject(r.contextBuckets))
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
