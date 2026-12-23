// SPDX-License-Identifier: MIT
package de.faserf.ecosystem.cache

import de.faserf.ecosystem.logging.FaserfLogger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/** Unified UI loading state enabling instant cached rendering with non-blocking refresh. */
sealed interface UiLoadState<out T> {
    data object ColdLoading : UiLoadState<Nothing>
    data class Ready<T>(
        val data: T,
        val isRefreshing: Boolean = false,
        val fromCache: Boolean = false,
        val updatedAtMs: Long = 0L,
    ) : UiLoadState<T>
    data class Error<T>(
        val message: String,
        val cached: T? = null,
    ) : UiLoadState<T>
}

data class SwrCacheEntry<T>(
    val value: T,
    val updatedAtMs: Long,
)

/**
 * Stale-while-revalidate (SWR) cache with:
 * - Instant non-blocking in-memory [peek]
 * - Asynchronous lazy disk hydration (never blocks Main thread)
 * - Debounced atomic disk persistence (`tmp` -> rename)
 * - Single-flight deduplication across concurrent callers
 */
class SwrCache<T>(
    private val backingFile: File? = null,
    private val encode: (T) -> String,
    private val decode: (String) -> T?,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val persistDebounceMs: Long = 400L,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {
    private val entries = ConcurrentHashMap<String, SwrCacheEntry<T>>()
    private val inFlight = ConcurrentHashMap<String, CompletableDeferred<T?>>()
    private val loadStarted = AtomicBoolean(false)
    private val hydrated = CompletableDeferred<Unit>()
    @Volatile private var persistJob: Job? = null

    fun triggerAsyncLoad() {
        if (backingFile == null) {
            if (!hydrated.isCompleted) hydrated.complete(Unit)
            return
        }
        if (loadStarted.compareAndSet(false, true)) {
            scope.launch {
                try {
                    loadFromDisk()
                } finally {
                    hydrated.complete(Unit)
                }
            }
        }
    }

    suspend fun awaitHydrated() {
        triggerAsyncLoad()
        hydrated.await()
    }

    fun peek(key: String): SwrCacheEntry<T>? {
        triggerAsyncLoad()
        return entries[key]
    }

    fun put(key: String, value: T, timestampMs: Long = clockMs()) {
        entries[key] = SwrCacheEntry(value, timestampMs)
        schedulePersist()
    }

    fun remove(key: String) {
        if (entries.remove(key) != null) schedulePersist()
    }

    fun clear() {
        entries.clear()
        persistJob?.cancel()
        backingFile?.let { file ->
            scope.launch {
                runCatching { if (file.exists()) file.delete() }
                    .onFailure { FaserfLogger.w("SwrCache", "Failed deleting cache file ${file.name}", it) }
            }
        }
    }

    suspend fun fetchSwr(
        key: String,
        ttlMs: Long,
        forceRefresh: Boolean = false,
        onEmit: (UiLoadState<T>) -> Unit = {},
        fetcher: suspend () -> T?,
    ): T? {
        awaitHydrated()
        val cached = entries[key]
        val now = clockMs()
        if (cached != null) {
            val isFresh = !forceRefresh && (now - cached.updatedAtMs) in 0L..ttlMs
            if (isFresh) {
                onEmit(UiLoadState.Ready(cached.value, isRefreshing = false, fromCache = true, updatedAtMs = cached.updatedAtMs))
                return cached.value
            }
            onEmit(UiLoadState.Ready(cached.value, isRefreshing = true, fromCache = true, updatedAtMs = cached.updatedAtMs))
        } else {
            onEmit(UiLoadState.ColdLoading)
        }

        val fetched = singleFlight(key, fetcher)
        return if (fetched != null) {
            val ts = clockMs()
            put(key, fetched, ts)
            onEmit(UiLoadState.Ready(fetched, isRefreshing = false, fromCache = false, updatedAtMs = ts))
            fetched
        } else if (cached != null) {
            onEmit(UiLoadState.Ready(cached.value, isRefreshing = false, fromCache = true, updatedAtMs = cached.updatedAtMs))
            cached.value
        } else {
            onEmit(UiLoadState.Error("Unavailable", cached = null))
            null
        }
    }

    suspend fun singleFlight(key: String, fetcher: suspend () -> T?): T? {
        val freshDeferred = CompletableDeferred<T?>()
        val existing = inFlight.putIfAbsent(key, freshDeferred)
        if (existing != null) {
            return existing.await()
        }
        return try {
            val result = fetcher()
            freshDeferred.complete(result)
            result
        } catch (cancelled: CancellationException) {
            freshDeferred.cancel(cancelled)
            throw cancelled
        } catch (err: Exception) {
            FaserfLogger.w("SwrCache", "Fetch failed for key=$key: ${err.message}", err)
            freshDeferred.complete(null)
            null
        } finally {
            inFlight.remove(key, freshDeferred)
        }
    }

    suspend fun flushNow() {
        persistJob?.cancel()
        withContext(Dispatchers.IO) { persistToDisk() }
    }

    private fun schedulePersist() {
        val file = backingFile ?: return
        persistJob?.cancel()
        persistJob = scope.launch {
            delay(persistDebounceMs)
            persistToDisk(file)
        }
    }

    private fun loadFromDisk() {
        val file = backingFile ?: return
        if (!file.exists()) return
        runCatching {
            val root = JSONObject(file.readText(Charsets.UTF_8))
            val keys = root.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val obj = root.optJSONObject(key) ?: continue
                val payload = obj.optString("v")
                val ts = obj.optLong("ts", 0L)
                val decoded = decode(payload) ?: continue
                // Never overwrite a fresher in-memory write that raced with disk load.
                entries.putIfAbsent(key, SwrCacheEntry(decoded, ts))
            }
        }.onFailure { FaserfLogger.w("SwrCache", "Failed loading ${file.name}", it) }
    }

    private fun persistToDisk(file: File? = backingFile) {
        if (file == null) return
        runCatching {
            val root = JSONObject()
            entries.forEach { (k, entry) ->
                root.put(k, JSONObject().put("ts", entry.updatedAtMs).put("v", encode(entry.value)))
            }
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, "${file.name}.tmp")
            tmp.writeText(root.toString(), Charsets.UTF_8)
            if (!tmp.renameTo(file)) {
                file.writeText(root.toString(), Charsets.UTF_8)
                tmp.delete()
            }
        }.onFailure { FaserfLogger.w("SwrCache", "Failed persisting ${file.name}", it) }
    }
}
