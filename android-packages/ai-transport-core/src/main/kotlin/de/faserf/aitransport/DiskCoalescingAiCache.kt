// SPDX-License-Identifier: MIT
package de.faserf.aitransport

import java.io.File
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.LinkedHashMap
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutionException
import java.util.logging.Level
import java.util.logging.Logger
import kotlinx.coroutines.CompletableDeferred
import org.json.JSONException
import org.json.JSONObject

/**
 * Thread-safe bounded LRU memory cache with optional atomic UTF-8 JSON file persistence,
 * per-entry TTL, and in-flight call coalescing.
 *
 * Defaults match `shared/ai-spec/omniroute-spec.json`.
 */
class DiskCoalescingAiCache(
    private val cacheFile: File? = null,
    private val defaultTtlSeconds: Long = DEFAULT_TTL_SECONDS,
    private val maxEntries: Int = DEFAULT_MAX_ENTRIES,
    private val clockMs: () -> Long = System::currentTimeMillis,
) {
    private data class CacheEntry(
        val value: String,
        val storedAtMs: Long,
        val ttlMs: Long,
    ) {
        fun isExpired(nowMs: Long): Boolean = nowMs - storedAtMs >= ttlMs
    }

    private val lock = Any()
    private val entries = object : LinkedHashMap<String, CacheEntry>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CacheEntry>?): Boolean =
            size > maxEntries.coerceAtLeast(1)
    }
    private val inFlightSuspend = ConcurrentHashMap<String, CompletableDeferred<String>>()
    private val inFlightBlocking = ConcurrentHashMap<String, CompletableFuture<String>>()

    init {
        loadFromDiskIfPresent()
    }

    fun get(key: String): String? {
        val now = clockMs()
        var evicted = false
        val value = synchronized(lock) {
            val entry = entries[key] ?: return null
            if (entry.isExpired(now)) {
                entries.remove(key)
                evicted = true
                null
            } else {
                entry.value
            }
        }
        if (evicted) persistSnapshot()
        return value
    }

    fun put(key: String, value: String, ttlSeconds: Long = defaultTtlSeconds) {
        val entry = CacheEntry(
            value = value,
            storedAtMs = clockMs(),
            ttlMs = ttlSeconds.coerceAtLeast(0L) * 1000L,
        )
        synchronized(lock) {
            entries[key] = entry
        }
        persistSnapshot()
    }

    fun invalidate(key: String) {
        val removed = synchronized(lock) { entries.remove(key) != null }
        if (removed) persistSnapshot()
    }

    fun clear() {
        synchronized(lock) { entries.clear() }
        persistSnapshot()
    }

    fun size(): Int = synchronized(lock) { entries.size }

    /**
     * Returns a fresh cached value or coalesces concurrent coroutine callers onto a single
     * execution of [loader] for the same [key].
     */
    suspend fun getOrCompute(
        key: String,
        ttlSeconds: Long = defaultTtlSeconds,
        loader: suspend () -> String,
    ): String {
        get(key)?.let { return it }

        val candidate = CompletableDeferred<String>()
        val existing = inFlightSuspend.putIfAbsent(key, candidate)
        if (existing != null) {
            return existing.await()
        }

        // Double-check after acquiring the in-flight slot to avoid duplicate work right after completion.
        get(key)?.let { cached ->
            candidate.complete(cached)
            inFlightSuspend.remove(key, candidate)
            return cached
        }

        return try {
            val loaded = loader()
            put(key, loaded, ttlSeconds = ttlSeconds)
            candidate.complete(loaded)
            loaded
        } catch (t: Throwable) {
            candidate.completeExceptionally(t)
            throw t
        } finally {
            inFlightSuspend.remove(key, candidate)
        }
    }

    /**
     * Blocking variant of [getOrCompute] that coalesces concurrent threads onto a single [loader] call.
     */
    fun getOrComputeBlocking(
        key: String,
        ttlSeconds: Long = defaultTtlSeconds,
        loader: () -> String,
    ): String {
        get(key)?.let { return it }

        val candidate = CompletableFuture<String>()
        val existing = inFlightBlocking.putIfAbsent(key, candidate)
        if (existing != null) {
            return try {
                existing.get()
            } catch (e: ExecutionException) {
                throw e.cause ?: e
            }
        }

        get(key)?.let { cached ->
            candidate.complete(cached)
            inFlightBlocking.remove(key, candidate)
            return cached
        }

        return try {
            val loaded = loader()
            put(key, loaded, ttlSeconds = ttlSeconds)
            candidate.complete(loaded)
            loaded
        } catch (t: Throwable) {
            candidate.completeExceptionally(t)
            throw t
        } finally {
            inFlightBlocking.remove(key, candidate)
        }
    }

    private fun loadFromDiskIfPresent() {
        val file = cacheFile ?: return
        if (!file.exists()) return
        val now = clockMs()
        try {
            val raw = file.readText(StandardCharsets.UTF_8)
            if (raw.isBlank()) return
            val root = JSONObject(raw)
            val data = root.optJSONObject("entries") ?: return
            synchronized(lock) {
                val keys = data.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val obj = data.optJSONObject(key) ?: continue
                    val value = obj.optString("value", "")
                    val storedAtMs = obj.optLong("storedAtMs", 0L)
                    val ttlMs = obj.optLong("ttlMs", 0L)
                    val entry = CacheEntry(value = value, storedAtMs = storedAtMs, ttlMs = ttlMs)
                    if (!entry.isExpired(now)) {
                        entries[key] = entry
                    }
                }
            }
        } catch (e: JSONException) {
            LOGGER.log(Level.WARNING, "Ignoring corrupt AI cache file ${file.path}: ${e.message}", e)
        } catch (e: IOException) {
            LOGGER.log(Level.WARNING, "Failed reading AI cache file ${file.path}: ${e.message}", e)
        }
    }

    private fun persistSnapshot() {
        val file = cacheFile ?: return
        val now = clockMs()
        val payload = JSONObject()
        val entriesJson = JSONObject()
        synchronized(lock) {
            val iter = entries.entries.iterator()
            while (iter.hasNext()) {
                val (key, entry) = iter.next()
                if (entry.isExpired(now)) {
                    iter.remove()
                    continue
                }
                entriesJson.put(
                    key,
                    JSONObject()
                        .put("value", entry.value)
                        .put("storedAtMs", entry.storedAtMs)
                        .put("ttlMs", entry.ttlMs),
                )
            }
        }
        payload.put("schemaVersion", 1)
        payload.put("entries", entriesJson)

        val parent = file.parentFile ?: File(".")
        if (!parent.exists()) {
            parent.mkdirs()
        }
        val tmpFile = File(parent, "${file.name}.${UUID.randomUUID()}.tmp")
        try {
            tmpFile.writeText(payload.toString(), StandardCharsets.UTF_8)
            try {
                Files.move(
                    tmpFile.toPath(),
                    file.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE,
                )
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(
                    tmpFile.toPath(),
                    file.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                )
            }
        } catch (e: IOException) {
            if (tmpFile.exists()) {
                tmpFile.delete()
            }
            LOGGER.log(Level.WARNING, "Failed persisting AI cache file ${file.path}: ${e.message}", e)
        }
    }

    companion object {
        private val LOGGER: Logger = Logger.getLogger(DiskCoalescingAiCache::class.java.name)

        const val DEFAULT_TTL_SECONDS: Long = 86_400L
        const val MOOD_PROMPT_TTL_SECONDS: Long = 86_400L
        const val EMBEDDINGS_TTL_SECONDS: Long = 604_800L
        const val DEFAULT_MAX_ENTRIES: Int = 512

        /** Computes a deterministic SHA-256 cache key from arbitrary UTF-8 string parts. */
        fun buildKey(vararg parts: String): String {
            val digest = MessageDigest.getInstance("SHA-256")
            for (part in parts) {
                val bytes = part.toByteArray(StandardCharsets.UTF_8)
                digest.update(bytes)
                digest.update(0.toByte())
            }
            return digest.digest().joinToString("") { byte -> "%02x".format(byte) }
        }
    }
}
