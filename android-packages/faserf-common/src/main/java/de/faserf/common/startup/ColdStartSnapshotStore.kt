// SPDX-License-Identifier: MIT
package de.faserf.common.startup

import android.content.Context
import de.faserf.common.FaserfLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

/**
 * Result wrapper returned by [ColdStartSnapshotStore.read].
 */
data class SnapshotResult<T : Any>(
    val value: T,
    val savedAtMs: Long,
    val isStale: Boolean,
)

/**
 * Generic atomic disk snapshot store for instant Frame-1 cold-start and LMK recovery.
 *
 * Writes a UTF-8 JSON envelope (`{"v": schemaVersion, "ts": epochMs, "payload": ...}`)
 * via temp file + rename so process kills mid-write never corrupt the last good snapshot.
 */
class ColdStartSnapshotStore<T : Any>(
    private val dir: File,
    private val key: String,
    private val schemaVersion: Int = 1,
    private val maxAgeMs: Long = DEFAULT_MAX_AGE_MS,
    private val nowMs: () -> Long = { System.currentTimeMillis() },
    private val encode: (T) -> String,
    private val decode: (String) -> T?,
) {
    constructor(
        context: Context,
        key: String,
        schemaVersion: Int = 1,
        maxAgeMs: Long = DEFAULT_MAX_AGE_MS,
        encode: (T) -> String,
        decode: (String) -> T?,
    ) : this(
        dir = File(context.applicationContext.filesDir, DIR_NAME),
        key = key,
        schemaVersion = schemaVersion,
        maxAgeMs = maxAgeMs,
        encode = encode,
        decode = decode,
    )

    private val lock = Any()
    private val safeKey = sanitizeKey(key)
    private val targetFile = File(dir, "$safeKey.json")

    suspend fun read(allowStale: Boolean = true): SnapshotResult<T>? = withContext(Dispatchers.IO) {
        readBlocking(allowStale)
    }

    fun readBlocking(allowStale: Boolean = true): SnapshotResult<T>? = synchronized(lock) {
        if (!targetFile.isFile || targetFile.length() <= 0L) return null
        return runCatching {
            val raw = targetFile.readText(Charsets.UTF_8)
            val env = JSONObject(raw)
            if (env.optInt(FIELD_VERSION, -1) != schemaVersion) {
                FaserfLogger.d(TAG, "Snapshot '$safeKey' schema mismatch; ignoring")
                return@runCatching null
            }
            val savedAt = env.optLong(FIELD_TIMESTAMP, 0L)
            val age = nowMs() - savedAt
            val stale = savedAt <= 0L || age < 0L || age > maxAgeMs
            if (stale && !allowStale) return@runCatching null
            val payload = env.optString(FIELD_PAYLOAD, "")
            val decoded = decode(payload) ?: return@runCatching null
            SnapshotResult(value = decoded, savedAtMs = savedAt, isStale = stale)
        }.onFailure { err ->
            FaserfLogger.w(TAG, "Failed reading snapshot '$safeKey': ${err.message}", err)
        }.getOrNull()
    }

    suspend fun write(value: T) = withContext(Dispatchers.IO) {
        writeBlocking(value)
    }

    fun writeBlocking(value: T) = synchronized(lock) {
        runCatching {
            if (!dir.exists()) dir.mkdirs()
            val payload = encode(value)
            val env = JSONObject()
                .put(FIELD_VERSION, schemaVersion)
                .put(FIELD_TIMESTAMP, nowMs())
                .put(FIELD_PAYLOAD, payload)
            val tmp = File(dir, "$safeKey.tmp.${System.nanoTime()}")
            tmp.writeText(env.toString(), Charsets.UTF_8)
            if (!tmp.renameTo(targetFile)) {
                targetFile.writeText(env.toString(), Charsets.UTF_8)
                tmp.delete()
            }
        }.onFailure { err ->
            FaserfLogger.w(TAG, "Failed writing snapshot '$safeKey': ${err.message}", err)
        }
    }

    fun writeAsync(scope: CoroutineScope, value: T) {
        scope.launch(Dispatchers.IO) {
            writeBlocking(value)
        }
    }

    fun clear() = synchronized(lock) {
        runCatching {
            if (targetFile.exists()) targetFile.delete()
        }.onFailure { err ->
            FaserfLogger.w(TAG, "Failed clearing snapshot '$safeKey': ${err.message}", err)
        }
    }

    companion object {
        const val DIR_NAME = "cold_start_snapshots"
        const val DEFAULT_MAX_AGE_MS = 24L * 60L * 60L * 1000L
        private const val FIELD_VERSION = "v"
        private const val FIELD_TIMESTAMP = "ts"
        private const val FIELD_PAYLOAD = "payload"
        private const val TAG = "ColdStartSnapshot"

        internal fun sanitizeKey(raw: String): String =
            raw.lowercase().replace(Regex("[^a-z0-9._-]"), "_").ifBlank { "default" }.take(64)
    }
}
