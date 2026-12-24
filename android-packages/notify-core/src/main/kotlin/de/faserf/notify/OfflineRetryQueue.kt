// SPDX-License-Identifier: MIT
package de.faserf.notify

import java.io.File
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

data class QueuedRetryEntry(
    val id: String,
    val endpointPath: String,
    val method: String = "POST",
    val payloadJson: String,
    val headers: Map<String, String> = emptyMap(),
    val createdAtMs: Long,
    val retries: Int = 0,
    val nextAttemptAtMs: Long = createdAtMs,
    val dedupeKey: String = "",
) {
    fun toJson(): JSONObject = JSONObject().put("id", id).put("endpoint_path", endpointPath)
        .put("method", method).put("payload_json", payloadJson).put("headers", JSONObject(headers))
        .put("created_at_ms", createdAtMs).put("retries", retries)
        .put("next_attempt_at_ms", nextAttemptAtMs).put("dedupe_key", dedupeKey)

    companion object {
        fun fromJson(obj: JSONObject): QueuedRetryEntry {
            val hdrObj = obj.optJSONObject("headers")
            val hdrs = if (hdrObj == null) emptyMap() else hdrObj.keys().asSequence().associateWith { hdrObj.optString(it) }
            val created = obj.optLong("created_at_ms", 0L)
            return QueuedRetryEntry(
                id = obj.optString("id").ifBlank { UUID.randomUUID().toString() },
                endpointPath = obj.optString("endpoint_path"),
                method = obj.optString("method", "POST"),
                payloadJson = obj.optString("payload_json", "{}"),
                headers = hdrs,
                createdAtMs = created,
                retries = obj.optInt("retries", 0).coerceAtLeast(0),
                nextAttemptAtMs = obj.optLong("next_attempt_at_ms", created),
                dedupeKey = obj.optString("dedupe_key"),
            )
        }
    }
}

enum class DeliveryOutcome { DELIVERED, RETRYABLE_FAILURE, PERMANENT_FAILURE }
data class RetryFlushReport(val attempted: Int, val delivered: Int, val deferred: Int, val droppedPermanent: Int)

/**
 * Bounded persistent file-backed exponential-backoff retry queue shared across
 * Android TV Screensaver, Android Launcher, and Windows/JVM Desktop clients.
 */
class OfflineRetryQueue(
    private val storageFile: File,
    private val maxEntries: Int = 64,
    private val maxRetentionMs: Long = 24 * 60 * 60 * 1000L,
    private val baseBackoffMs: Long = 2_000L,
    private val maxBackoffMs: Long = 5 * 60 * 1000L,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val lock = Any()
    private val entries = mutableListOf<QueuedRetryEntry>()

    init { synchronized(lock) { entries.addAll(loadFromDisk()) } }

    fun computeBackoffMs(retries: Int): Long =
        (baseBackoffMs * (1L shl retries.coerceIn(0, 16))).coerceAtMost(maxBackoffMs)

    fun size(): Int = synchronized(lock) { entries.size }
    fun peekAll(): List<QueuedRetryEntry> = synchronized(lock) { entries.toList() }

    fun enqueue(
        endpointPath: String,
        payloadJson: String,
        method: String = "POST",
        headers: Map<String, String> = emptyMap(),
        dedupeKey: String = "",
        nowMs: Long = clock(),
    ): QueuedRetryEntry = synchronized(lock) {
        pruneExpiredLocked(nowMs)
        if (dedupeKey.isNotBlank()) entries.removeAll { it.dedupeKey == dedupeKey }
        while (entries.size >= maxEntries.coerceAtLeast(1)) entries.removeAt(0)
        val item = QueuedRetryEntry(
            id = UUID.randomUUID().toString(),
            endpointPath = endpointPath,
            method = method.uppercase(),
            payloadJson = payloadJson,
            headers = headers,
            createdAtMs = nowMs,
            dedupeKey = dedupeKey,
        )
        entries.add(item)
        persistLocked()
        item
    }

    fun remove(id: String): Boolean = synchronized(lock) {
        entries.removeAll { it.id == id }.also { if (it) persistLocked() }
    }

    fun clear(): Unit = synchronized(lock) { entries.clear(); persistLocked() }

    suspend fun flushDue(
        nowMs: Long = clock(),
        stopOnFirstRetryableFailure: Boolean = true,
        sender: suspend (QueuedRetryEntry) -> DeliveryOutcome,
    ): RetryFlushReport {
        val due = synchronized(lock) {
            pruneExpiredLocked(nowMs)
            persistLocked()
            entries.filter { it.nextAttemptAtMs <= nowMs }
        }
        var attempted = 0; var delivered = 0; var deferred = 0; var dropped = 0
        for (item in due) {
            attempted++
            when (runCatching { sender(item) }.getOrDefault(DeliveryOutcome.RETRYABLE_FAILURE)) {
                DeliveryOutcome.DELIVERED -> { remove(item.id); delivered++ }
                DeliveryOutcome.PERMANENT_FAILURE -> { remove(item.id); dropped++ }
                DeliveryOutcome.RETRYABLE_FAILURE -> {
                    val nextAt = nowMs + computeBackoffMs(item.retries)
                    synchronized(lock) {
                        val idx = entries.indexOfFirst { it.id == item.id }
                        if (idx >= 0) {
                            entries[idx] = entries[idx].copy(retries = item.retries + 1, nextAttemptAtMs = nextAt)
                            persistLocked()
                        }
                    }
                    deferred++
                    if (stopOnFirstRetryableFailure) break
                }
            }
        }
        return RetryFlushReport(attempted, delivered, deferred, dropped)
    }

    private fun pruneExpiredLocked(nowMs: Long) { entries.removeAll { nowMs - it.createdAtMs > maxRetentionMs } }

    private fun loadFromDisk(): List<QueuedRetryEntry> {
        if (!storageFile.exists()) return emptyList()
        return runCatching {
            val arr = JSONArray(storageFile.readText(StandardCharsets.UTF_8))
            (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.let(QueuedRetryEntry::fromJson) }
                .takeLast(maxEntries.coerceAtLeast(1))
        }.getOrDefault(emptyList())
    }

    private fun persistLocked() = atomicWriteUtf8(storageFile, JSONArray(entries.map { it.toJson() }).toString())
}

enum class ResolvedSource { PRIMARY_HUB, HA_DIRECT, CACHED_SNAPSHOT }
data class FallbackResolution<T>(val value: T, val source: ResolvedSource, val cachedAtMs: Long, val stale: Boolean)

/**
 * Multi-endpoint fallback resolver (`primary Hub -> HA direct -> cached snapshot`).
 */
class MultiEndpointFallbackResolver<T>(
    private val snapshotFile: File,
    private val serializer: (T) -> String,
    private val deserializer: (String) -> T,
    private val maxSnapshotAgeMs: Long = 7 * 24 * 60 * 60 * 1000L,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    suspend fun resolve(
        fetchPrimaryHub: (suspend () -> T?)? = null,
        fetchHaDirect: (suspend () -> T?)? = null,
    ): FallbackResolution<T>? {
        val now = clock()
        fetchPrimaryHub?.let { fn ->
            runCatching { fn() }.getOrNull()?.let { v ->
                writeSnapshot(v, ResolvedSource.PRIMARY_HUB, now)
                return FallbackResolution(v, ResolvedSource.PRIMARY_HUB, now, stale = false)
            }
        }
        fetchHaDirect?.let { fn ->
            runCatching { fn() }.getOrNull()?.let { v ->
                writeSnapshot(v, ResolvedSource.HA_DIRECT, now)
                return FallbackResolution(v, ResolvedSource.HA_DIRECT, now, stale = false)
            }
        }
        return readCachedSnapshot(now)
    }

    fun readCachedSnapshot(nowMs: Long = clock()): FallbackResolution<T>? {
        if (!snapshotFile.exists()) return null
        return runCatching {
            val wrapper = JSONObject(snapshotFile.readText(StandardCharsets.UTF_8))
            val cachedAt = wrapper.optLong("cached_at_ms", 0L)
            if (nowMs - cachedAt > maxSnapshotAgeMs) return null
            FallbackResolution(deserializer(wrapper.getString("payload")), ResolvedSource.CACHED_SNAPSHOT, cachedAt, stale = true)
        }.getOrNull()
    }

    private fun writeSnapshot(value: T, source: ResolvedSource, nowMs: Long) {
        val wrapper = JSONObject().put("cached_at_ms", nowMs).put("source", source.name).put("payload", serializer(value))
        atomicWriteUtf8(snapshotFile, wrapper.toString())
    }

    companion object {
        fun forScreensaverPayload(
            snapshotFile: File,
            maxSnapshotAgeMs: Long = 7 * 24 * 60 * 60 * 1000L,
            clock: () -> Long = System::currentTimeMillis,
        ): MultiEndpointFallbackResolver<ScreensaverLivePayload> = MultiEndpointFallbackResolver(
            snapshotFile = snapshotFile,
            serializer = ScreensaverLivePayload::toJsonString,
            deserializer = ScreensaverLivePayload::fromJson,
            maxSnapshotAgeMs = maxSnapshotAgeMs,
            clock = clock,
        )
    }
}

private fun atomicWriteUtf8(target: File, content: String) {
    runCatching {
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile ?: File("."), "${target.name}.tmp")
        tmp.writeText(content, StandardCharsets.UTF_8)
        Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
    }
}
