// SPDX-License-Identifier: MIT
package de.faserf.recommendation

import java.io.File
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import java.util.logging.Level
import java.util.logging.Logger
import org.json.JSONException
import org.json.JSONObject

/**
 * Freshness status of a cached recommendation snapshot.
 */
enum class SwrCacheState {
    FRESH,
    STALE,
    EXPIRED,
}

/**
 * Cached recommendation payload with Stale-While-Revalidate (SWR) metadata and delta signature.
 */
data class SwrCachedSnapshot(
    val key: String,
    val payloadJson: String,
    val signature: String,
    val storedAtMs: Long,
    val freshTtlMs: Long,
    val staleTtlMs: Long,
    val state: SwrCacheState,
)

/**
 * Atomic UTF-8 JSON Stale-While-Revalidate (SWR) disk cache for recommendation feeds.
 * Tracks both freshness TTL and stale-serve TTL, plus a delta signature so changed
 * user activity triggers background revalidation while still serving stale data instantly.
 */
class SwrRecommendationDiskCache(
    private val cacheFile: File,
    private val defaultFreshTtlMs: Long = DEFAULT_FRESH_TTL_MS,
    private val defaultStaleTtlMs: Long = DEFAULT_STALE_TTL_MS,
    private val clockMs: () -> Long = System::currentTimeMillis,
) {
    private val lock = Any()

    fun get(key: String, expectedSignature: String? = null): SwrCachedSnapshot? = synchronized(lock) {
        val entries = readRootUnsafe().optJSONObject("entries") ?: return null
        val obj = entries.optJSONObject(key) ?: return null
        val storedAtMs = obj.optLong("storedAtMs", 0L)
        val freshTtlMs = obj.optLong("freshTtlMs", defaultFreshTtlMs)
        val staleTtlMs = obj.optLong("staleTtlMs", defaultStaleTtlMs)
        val signature = obj.optString("signature", "")
        val payloadJson = obj.optString("payloadJson", "")
        val ageMs = (clockMs() - storedAtMs).coerceAtLeast(0L)

        val state = when {
            ageMs >= staleTtlMs -> SwrCacheState.EXPIRED
            expectedSignature != null && expectedSignature != signature -> SwrCacheState.STALE
            ageMs >= freshTtlMs -> SwrCacheState.STALE
            else -> SwrCacheState.FRESH
        }
        SwrCachedSnapshot(
            key = key,
            payloadJson = payloadJson,
            signature = signature,
            storedAtMs = storedAtMs,
            freshTtlMs = freshTtlMs,
            staleTtlMs = staleTtlMs,
            state = state,
        )
    }

    fun put(
        key: String,
        payloadJson: String,
        signature: String = "",
        freshTtlMs: Long = defaultFreshTtlMs,
        staleTtlMs: Long = defaultStaleTtlMs,
    ) = synchronized(lock) {
        val root = readRootUnsafe()
        val entries = root.optJSONObject("entries") ?: JSONObject().also { root.put("entries", it) }
        entries.put(
            key,
            JSONObject()
                .put("payloadJson", payloadJson)
                .put("signature", signature)
                .put("storedAtMs", clockMs())
                .put("freshTtlMs", freshTtlMs.coerceAtLeast(0L))
                .put("staleTtlMs", staleTtlMs.coerceAtLeast(freshTtlMs.coerceAtLeast(0L))),
        )
        root.put("schemaVersion", 2)
        writeRootAtomicallyUnsafe(root)
    }

    fun invalidate(key: String) {
        synchronized(lock) {
            val root = readRootUnsafe()
            val entries = root.optJSONObject("entries") ?: return
            if (entries.remove(key) != null) {
                writeRootAtomicallyUnsafe(root)
            }
        }
    }

    fun clear() = synchronized(lock) {
        writeRootAtomicallyUnsafe(JSONObject().put("schemaVersion", 2).put("entries", JSONObject()))
    }

    private fun readRootUnsafe(): JSONObject {
        if (!cacheFile.exists()) {
            return JSONObject().put("schemaVersion", 2).put("entries", JSONObject())
        }
        return try {
            val raw = cacheFile.readText(StandardCharsets.UTF_8)
            if (raw.isBlank()) {
                JSONObject().put("schemaVersion", 2).put("entries", JSONObject())
            } else {
                JSONObject(raw)
            }
        } catch (e: JSONException) {
            LOGGER.log(Level.WARNING, "Ignoring corrupt recommendation cache ${cacheFile.path}: ${e.message}", e)
            JSONObject().put("schemaVersion", 2).put("entries", JSONObject())
        } catch (e: IOException) {
            LOGGER.log(Level.WARNING, "Failed reading recommendation cache ${cacheFile.path}: ${e.message}", e)
            JSONObject().put("schemaVersion", 2).put("entries", JSONObject())
        }
    }

    private fun writeRootAtomicallyUnsafe(root: JSONObject) {
        val parent = cacheFile.parentFile ?: File(".")
        if (!parent.exists()) {
            parent.mkdirs()
        }
        val tmpFile = File(parent, "${cacheFile.name}.${UUID.randomUUID()}.tmp")
        try {
            tmpFile.writeText(root.toString(), StandardCharsets.UTF_8)
            try {
                Files.move(
                    tmpFile.toPath(),
                    cacheFile.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE,
                )
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(
                    tmpFile.toPath(),
                    cacheFile.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                )
            }
        } catch (e: IOException) {
            if (tmpFile.exists()) {
                tmpFile.delete()
            }
            LOGGER.log(Level.WARNING, "Failed persisting recommendation cache ${cacheFile.path}: ${e.message}", e)
        }
    }

    companion object {
        private val LOGGER: Logger = Logger.getLogger(SwrRecommendationDiskCache::class.java.name)
        const val DEFAULT_FRESH_TTL_MS: Long = 3_600_000L // 1 hour
        const val DEFAULT_STALE_TTL_MS: Long = 86_400_000L // 24 hours
    }
}
