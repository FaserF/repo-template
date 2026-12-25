// SPDX-License-Identifier: MIT
package de.faserf.network

import java.util.LinkedHashMap

/**
 * Snapshot stored in [FaserfSwrCache] with optional ETag revalidation metadata.
 */
data class CachedHttpEntry(
    val body: String,
    val etag: String? = null,
    val fetchedAtMs: Long,
    val ttlMs: Long,
) {
    fun isFresh(nowMs: Long): Boolean = nowMs - fetchedAtMs < ttlMs
}

/**
 * Lightweight bounded in-memory Stale-While-Revalidate (SWR) + ETag cache for JSON/API GET responses.
 * Thread-safe via internal lock; evicts least-recently-used entries beyond [maxEntries].
 */
class FaserfSwrCache(
    private val maxEntries: Int = 64,
    private val clockMs: () -> Long = System::currentTimeMillis,
) {
    private val lock = Any()
    private val entries = object : LinkedHashMap<String, CachedHttpEntry>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CachedHttpEntry>?): Boolean =
            size > maxEntries.coerceAtLeast(1)
    }

    /** Returns the cached entry (fresh or stale) for [key], or `null` if absent. */
    fun get(key: String): CachedHttpEntry? = synchronized(lock) { entries[key] }

    /** Stores [body] and optional [etag] under [key] with a freshness window of [ttlMs]. */
    fun put(key: String, body: String, etag: String? = null, ttlMs: Long = 30_000L) {
        val entry = CachedHttpEntry(
            body = body,
            etag = etag?.trim()?.takeIf(String::isNotEmpty),
            fetchedAtMs = clockMs(),
            ttlMs = ttlMs.coerceAtLeast(0L),
        )
        synchronized(lock) { entries[key] = entry }
    }

    /** Refreshes the timestamp of an existing entry after an HTTP 304 Not Modified response. */
    fun markNotModified(key: String, etag: String? = null, ttlMs: Long? = null): CachedHttpEntry? =
        synchronized(lock) {
            val prev = entries[key] ?: return null
            val updated = prev.copy(
                etag = etag?.trim()?.takeIf(String::isNotEmpty) ?: prev.etag,
                fetchedAtMs = clockMs(),
                ttlMs = ttlMs?.coerceAtLeast(0L) ?: prev.ttlMs,
            )
            entries[key] = updated
            updated
        }

    /** Removes a single entry from the cache. */
    fun invalidate(key: String) {
        synchronized(lock) { entries.remove(key) }
    }

    /** Clears all cached entries (e.g., on logout or memory pressure). */
    fun clear() {
        synchronized(lock) { entries.clear() }
    }

    /**
     * Returns a fresh cached body immediately when valid, otherwise invokes [fetcher] with the
     * cached ETag (if any). Returning `null` from [fetcher] signals HTTP 304 Not Modified and
     * renews the stale entry.
     */
    fun getOrFetch(
        key: String,
        ttlMs: Long = 30_000L,
        fetcher: (ifNoneMatch: String?) -> Pair<String, String?>?,
    ): String {
        val cached = get(key)
        val now = clockMs()
        if (cached != null && cached.isFresh(now)) return cached.body
        val result = fetcher(cached?.etag)
        return if (result == null && cached != null) {
            markNotModified(key, ttlMs = ttlMs)?.body ?: cached.body
        } else {
            val (body, etag) = result ?: error("Fetcher returned null with no cached entry for '$key'")
            put(key, body, etag = etag, ttlMs = ttlMs)
            body
        }
    }
}
