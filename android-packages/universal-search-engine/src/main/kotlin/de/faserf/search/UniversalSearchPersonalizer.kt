// SPDX-License-Identifier: MIT
package de.faserf.search

import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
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

enum class SearchDayType {
    WEEKDAY, WEEKEND;

    companion object {
        fun fromWeekendFlag(isWeekend: Boolean): SearchDayType = if (isWeekend) WEEKEND else WEEKDAY
        fun current(): SearchDayType {
            val dow = Calendar.getInstance().get(Calendar.DAY_OF_WEEK)
            return fromWeekendFlag(dow == Calendar.SATURDAY || dow == Calendar.SUNDAY)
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
    val exactQueryCounts: Map<String, Int> = emptyMap(),
    val skipCounts: Map<String, Int> = emptyMap(),
    val dayTypeBuckets: Map<String, Int> = emptyMap(),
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
    fun pushSkipSignalAsync(
        skippedItemId: String,
        rawQuery: String,
        hourOfDay: Int,
        contextMode: UserContextMode = UserContextMode.HOME,
    ) {}
    suspend fun pullProfileJson(): String?
}

/**
 * Adaptive personalization engine tracking:
 * - Exact query-to-item shortcut learning (e.g. "yt" -> promotes YouTube directly to Top Hit)
 * - Exact query-prefix -> chosen item habit memory
 * - Negative skip/demotion feedback (repeatedly skipping Top Hit demotes it for that query)
 * - Time-of-day + weekday/weekend affinity + passive UserContextMode
 * - Global frequency with exponential recency decay & Cusm LEARNING_THRESHOLD blend
 * - Zero-latency on-device item + query vector semantic similarity
 * - CRDT bidirectional merge with central Hermes Hub PG18 pgvector profile
 */
class UniversalSearchPersonalizer(
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val onPersist: ((String) -> Unit)? = null,
    var syncAdapter: SearchPersonalizationSync? = null,
    private val isWeekendProvider: () -> Boolean = {
        val dow = Calendar.getInstance().get(Calendar.DAY_OF_WEEK)
        dow == Calendar.SATURDAY || dow == Calendar.SUNDAY
    },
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
        val fullQuery = normalizeExactQuery(rawQuery)
        val bucket = SearchTimeBucket.fromHour(hourOfDay).name
        val dayType = SearchDayType.fromWeekendFlag(isWeekendProvider()).name
        val ctxKey = contextMode.id
        val serialized = synchronized(lock) {
            val prev = records[item.id] ?: SearchUsageRecord(item.id, item.scope.id, 0, now)
            val nextPrefixes = prev.queryPrefixCounts.toMutableMap()
            if (prefix.length >= 2) {
                nextPrefixes[prefix] = (nextPrefixes[prefix] ?: 0) + 1
            }
            val nextExact = prev.exactQueryCounts.toMutableMap()
            val nextSkips = prev.skipCounts.toMutableMap()
            if (fullQuery.length >= 2) {
                nextExact[fullQuery] = (nextExact[fullQuery] ?: 0) + 1
                nextSkips.remove(fullQuery)
            }
            val nextBuckets = prev.timeBuckets.toMutableMap()
            nextBuckets[bucket] = (nextBuckets[bucket] ?: 0) + 1
            val nextDayTypes = prev.dayTypeBuckets.toMutableMap()
            nextDayTypes[dayType] = (nextDayTypes[dayType] ?: 0) + 1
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
                exactQueryCounts = nextExact,
                skipCounts = nextSkips,
                dayTypeBuckets = nextDayTypes,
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

    /** Negative feedback: demote [skippedItemId] for [rawQuery] when user chose [chosenItemId] instead. */
    fun recordImpressionSkip(
        skippedItemId: String,
        chosenItemId: String,
        rawQuery: String,
        hourOfDay: Int = 12,
        contextMode: UserContextMode = UserContextMode.HOME,
    ) {
        if (skippedItemId.isBlank() || skippedItemId == chosenItemId) return
        val fullQuery = normalizeExactQuery(rawQuery)
        if (fullQuery.length < 2) return
        val now = clockMs()
        val serialized = synchronized(lock) {
            val prev = records[skippedItemId] ?: SearchUsageRecord(skippedItemId, "", 0, now)
            val nextSkips = prev.skipCounts.toMutableMap()
            nextSkips[fullQuery] = ((nextSkips[fullQuery] ?: 0) + 1).coerceAtMost(10)
            records[skippedItemId] = prev.copy(skipCounts = nextSkips, lastUsedMs = maxOf(prev.lastUsedMs, now))
            trimRecordsLocked()
            exportJsonLocked()
        }
        onPersist?.invoke(serialized)
        syncAdapter?.pushSkipSignalAsync(skippedItemId, rawQuery, hourOfDay, contextMode)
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

    /** Returns an adaptive boost in `-30.0..60.0` for [item] given [query], [hourOfDay] & [contextMode]. */
    fun boostFor(
        item: UniversalSearchItem,
        query: String,
        hourOfDay: Int = 12,
        contextMode: UserContextMode = UserContextMode.HOME,
    ): Double {
        val now = clockMs()
        val prefix = normalizePrefix(query)
        val fullQuery = normalizeExactQuery(query)
        val bucket = SearchTimeBucket.fromHour(hourOfDay)
        val dayType = SearchDayType.fromWeekendFlag(isWeekendProvider()).name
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
        if (rec == null) return boost.coerceIn(MIN_BOOST, MAX_BOOST)

        val ageDays = ((now - rec.lastUsedMs).coerceAtLeast(0L)) / 86_400_000.0
        val decay = exp(-ageDays / DECAY_HALF_LIFE_DAYS)
        val ramp = if (CusmSearchScorer.isSmartModeActive(totalCount)) 1.0 else (0.55 + 0.45 * (totalCount.toDouble() / CusmSearchScorer.LEARNING_THRESHOLD))
        boost += (rec.count * 2.5).coerceAtMost(14.0) * decay * ramp

        if (fullQuery.length >= 2) {
            val exactCount = rec.exactQueryCounts[fullQuery] ?: 0
            if (exactCount >= SHORTCUT_MIN_COUNT) {
                boost += SHORTCUT_EXACT_BOOST * decay
            }
            val skipCount = rec.skipCounts[fullQuery] ?: 0
            if (skipCount > 0) {
                boost -= (skipCount * SKIP_DEMOTION_PER_SKIP).coerceAtMost(MAX_SKIP_DEMOTION) * decay
            }
        }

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
        val dayCount = rec.dayTypeBuckets[dayType] ?: 0
        val otherDayKey = if (dayType == SearchDayType.WEEKEND.name) SearchDayType.WEEKDAY.name else SearchDayType.WEEKEND.name
        val otherDayCount = rec.dayTypeBuckets[otherDayKey] ?: 0
        if (dayCount > otherDayCount && dayCount > 0) {
            boost += ((dayCount - otherDayCount) * 2.0).coerceAtMost(WEEKDAY_WEEKEND_BONUS) * decay
        }
        val ctxCount = rec.contextBuckets[contextMode.id] ?: 0
        boost += (ctxCount * 3.5).coerceAtMost(14.0) * decay
        return boost.coerceIn(MIN_BOOST, MAX_BOOST)
    }

    /** Zero-query prediction score for personalized app/shortcut start screen. */
    fun zeroQueryScore(
        itemId: String,
        scope: SearchScope,
        hourOfDay: Int = 12,
        isWeekend: Boolean = isWeekendProvider(),
        contextMode: UserContextMode = UserContextMode.HOME,
    ): Double {
        val now = clockMs()
        val bucket = SearchTimeBucket.fromHour(hourOfDay)
        val dayType = SearchDayType.fromWeekendFlag(isWeekend).name
        val rec = synchronized(lock) { records[itemId] }
        var score = timePrior(scope, bucket) + UserContextClassifier.scopePrior(scope, contextMode) * 0.5
        if (rec == null) return score
        val ageDays = ((now - rec.lastUsedMs).coerceAtLeast(0L)) / 86_400_000.0
        val decay = exp(-ageDays / DECAY_HALF_LIFE_DAYS)
        score += (rec.count * 4.0).coerceAtMost(40.0) * decay
        score += ((rec.timeBuckets[bucket.name] ?: 0) * 3.0).coerceAtMost(18.0) * decay
        score += ((rec.dayTypeBuckets[dayType] ?: 0) * 2.0).coerceAtMost(10.0) * decay
        score += ((rec.contextBuckets[contextMode.id] ?: 0) * 3.5).coerceAtMost(16.0) * decay
        return score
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
                        val mergedExact = LinkedHashMap(local.exactQueryCounts)
                        remote.exactQueryCounts.forEach { (k, v) -> mergedExact[k] = maxOf(mergedExact[k] ?: 0, v) }
                        val mergedSkips = LinkedHashMap(local.skipCounts)
                        remote.skipCounts.forEach { (k, v) -> mergedSkips[k] = maxOf(mergedSkips[k] ?: 0, v) }
                        val mergedDayTypes = LinkedHashMap(local.dayTypeBuckets)
                        remote.dayTypeBuckets.forEach { (k, v) -> mergedDayTypes[k] = maxOf(mergedDayTypes[k] ?: 0, v) }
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
                            exactQueryCounts = mergedExact,
                            skipCounts = mergedSkips,
                            dayTypeBuckets = mergedDayTypes,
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
                exactQueryCounts = jsonToIntMap(o.optJSONObject("eq")),
                skipCounts = jsonToIntMap(o.optJSONObject("sk")),
                dayTypeBuckets = jsonToIntMap(o.optJSONObject("dw")),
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

    private fun normalizeExactQuery(raw: String): String =
        raw.trim().lowercase(Locale.ROOT).replace(Regex("\\s+"), " ").take(48)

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
                .put("eq", JSONObject(r.exactQueryCounts))
                .put("sk", JSONObject(r.skipCounts))
                .put("dw", JSONObject(r.dayTypeBuckets))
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
        private const val MAX_RECORDS = 240
        private const val MAX_RECENT_QUERIES = 12
        private const val DECAY_HALF_LIFE_DAYS = 14.0
        private const val MIN_BOOST = -30.0
        private const val MAX_BOOST = 60.0
        private const val SHORTCUT_EXACT_BOOST = 38.0
        private const val SHORTCUT_MIN_COUNT = 2
        private const val SKIP_DEMOTION_PER_SKIP = 7.5
        private const val MAX_SKIP_DEMOTION = 30.0
        private const val WEEKDAY_WEEKEND_BONUS = 6.0
    }
}
