// SPDX-License-Identifier: MIT
package de.faserf.mediacore.cache

import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.StandardCopyOption

enum class SyncStatus { IDLE, SYNCING, SYNCED, OFFLINE_CACHED, ERROR }

data class OfflineVaultSnapshot(
    val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
    val revision: Long = 0L,
    val lastSyncAtMs: Long = 0L,
    val payloadJson: String = "{}",
) {
    fun toJson(): String = JSONObject()
        .put("schema_version", schemaVersion)
        .put("revision", revision)
        .put("last_sync_at_ms", lastSyncAtMs)
        .put("payload", runCatching { JSONObject(payloadJson) }.getOrDefault(JSONObject()))
        .toString()

    companion object {
        const val CURRENT_SCHEMA_VERSION = 1

        fun fromJson(raw: String): OfflineVaultSnapshot? = runCatching {
            val obj = JSONObject(raw)
            OfflineVaultSnapshot(
                schemaVersion = obj.optInt("schema_version", CURRENT_SCHEMA_VERSION),
                revision = obj.optLong("revision", 0L),
                lastSyncAtMs = obj.optLong("last_sync_at_ms", 0L),
                payloadJson = obj.optJSONObject("payload")?.toString() ?: "{}",
            )
        }.getOrNull()
    }
}

/**
 * Atomic file-backed offline vault storing the server-SSoT snapshot locally for instant cold start
 * and full offline read availability.
 */
class OfflineSyncVault(private val vaultFile: File) {
    @Synchronized
    fun read(): OfflineVaultSnapshot {
        if (!vaultFile.isFile) return OfflineVaultSnapshot()
        val raw = runCatching { vaultFile.readText(StandardCharsets.UTF_8) }.getOrNull() ?: return OfflineVaultSnapshot()
        return OfflineVaultSnapshot.fromJson(raw) ?: OfflineVaultSnapshot()
    }

    @Synchronized
    fun writeAtomic(snapshot: OfflineVaultSnapshot) {
        val parent = vaultFile.parentFile ?: File(".")
        if (!parent.exists()) parent.mkdirs()
        val tmp = File(parent, "${vaultFile.name}.tmp")
        FileOutputStream(tmp).use { fos ->
            fos.write(snapshot.toJson().toByteArray(StandardCharsets.UTF_8))
            fos.flush()
            runCatching { fos.fd.sync() }
        }
        try {
            Files.move(tmp.toPath(), vaultFile.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } catch (_: Exception) {
            Files.move(tmp.toPath(), vaultFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }
}

data class SyncCycleResult(
    val status: SyncStatus,
    val revision: Long,
    val updated: Boolean,
    val flushedMutations: Int,
)

/**
 * Single-flight offline-first sync coordinator inspired by revision-gated vault sync:
 * coalesces overlapping calls, flushes pending outbox mutations before pulling,
 * skips full snapshot download when server revision matches local revision,
 * and falls back gracefully to the cached vault snapshot when offline.
 */
class OfflineSyncCoordinator(
    private val vault: OfflineSyncVault,
    private val outbox: LibraryMutationOutbox,
    private val fetchServerRevision: suspend () -> Long,
    private val pushOutboxBatch: suspend (List<OutboxMutation>) -> List<String>,
    private val fetchSnapshot: suspend () -> OfflineVaultSnapshot,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
) {
    private val mutex = Mutex()
    private var inFlight: Deferred<SyncCycleResult>? = null

    suspend fun fullSync(force: Boolean = false): SyncCycleResult = coroutineScope {
        val existing = mutex.withLock {
            inFlight?.takeIf { it.isActive } ?: async { runCycle(force) }.also { inFlight = it }
        }
        try {
            existing.await()
        } finally {
            mutex.withLock {
                if (inFlight === existing) inFlight = null
            }
        }
    }

    private suspend fun runCycle(force: Boolean): SyncCycleResult {
        val local = vault.read()
        var flushed = 0
        return try {
            val pending = outbox.pendingBatch(100)
            if (pending.isNotEmpty()) {
                val acked = pushOutboxBatch(pending)
                outbox.acknowledge(acked)
                flushed = acked.size
            }
            val serverRev = fetchServerRevision()
            if (!force && flushed == 0 && serverRev <= local.revision && local.lastSyncAtMs > 0L) {
                return SyncCycleResult(SyncStatus.SYNCED, local.revision, updated = false, flushedMutations = 0)
            }
            val fresh = fetchSnapshot().copy(lastSyncAtMs = clockMs())
            vault.writeAtomic(fresh)
            SyncCycleResult(SyncStatus.SYNCED, fresh.revision, updated = true, flushedMutations = flushed)
        } catch (_: Exception) {
            SyncCycleResult(SyncStatus.OFFLINE_CACHED, local.revision, updated = false, flushedMutations = flushed)
        }
    }
}
