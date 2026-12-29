// SPDX-License-Identifier: MIT
package de.faserf.mediacore.cache

import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/**
 * Deterministic Media3 `SimpleCache` keying independent of expiring signed CDN URLs,
 * plus a lock-free [ThreadSafeCacheMirror] so UI/preloaders never block on `SimpleCache` locks.
 */
object TrackCacheKeyPolicy {
    private val safeCharsRe = Regex("[^A-Za-z0-9._-]")

    fun sanitize(raw: String): String =
        raw.trim().lowercase().replace(safeCharsRe, "_").trim('_').ifEmpty { "unknown" }

    /** Stable cache key format: `trk:<provider>:<id>:<bitrateKbps>`. */
    fun keyFor(provider: String, trackId: String, bitrateKbps: Int = 0): String =
        "trk:${sanitize(provider)}:${sanitize(trackId)}:${bitrateKbps.coerceAtLeast(0)}"

    /**
     * Stable fallback key when a `DataSpec` lacks an explicit `customCacheKey`.
     * Strips query parameters on typical expiring CDN URLs by hashing scheme+host+path.
     */
    fun fallbackKeyForUri(uri: String): String {
        val base = uri.substringBefore('?').substringBefore('#').trim()
        val digest = MessageDigest.getInstance("SHA-256").digest(base.toByteArray(Charsets.UTF_8))
        val hex = digest.take(12).joinToString("") { "%02x".format(it) }
        return "uri:$hex"
    }

    /** Lock-free mirror tracking cached byte counts per cache key. */
    class ThreadSafeCacheMirror {
        private val bytesByKey = ConcurrentHashMap<String, Long>()

        fun onSpanAdded(key: String, lengthBytes: Long) {
            if (key.isBlank() || lengthBytes <= 0L) return
            bytesByKey.merge(key, lengthBytes) { old, add -> (old + add).coerceAtLeast(0L) }
        }

        fun onSpanRemoved(key: String, lengthBytes: Long) {
            if (key.isBlank() || lengthBytes <= 0L) return
            bytesByKey.computeIfPresent(key) { _, old ->
                val next = old - lengthBytes
                if (next <= 0L) null else next
            }
        }

        fun seedKey(key: String, totalBytes: Long) {
            if (key.isBlank()) return
            if (totalBytes <= 0L) bytesByKey.remove(key) else bytesByKey[key] = totalBytes
        }

        fun cachedBytes(key: String): Long = bytesByKey[key] ?: 0L

        fun isCached(key: String, minBytes: Long = DEFAULT_MIN_CACHED_BYTES): Boolean =
            cachedBytes(key) >= minBytes

        fun clear() = bytesByKey.clear()

        companion object {
            const val DEFAULT_MIN_CACHED_BYTES = 64L * 1024L
        }
    }
}
