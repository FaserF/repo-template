// SPDX-License-Identifier: MIT
package de.faserf.tvremote.debloat

import de.faserf.ecosystem.logging.FaserfLogger
import de.faserf.tvremote.devices.TvKeyValueStore
import de.faserf.tvremote.transport.TvTransport
import org.json.JSONArray
import org.json.JSONObject

enum class HistoryActionType {
    DISABLE,
    ENABLE,
    UNINSTALL_USER_APP,
    RESTORE,
    TWEAK_DNS,
    TWEAK_ANIMATION,
}

data class HistoryEntry(
    val id: String,
    val tvId: String,
    val action: HistoryActionType,
    val packageName: String,
    val label: String,
    val timestampMs: Long,
    val undone: Boolean = false,
    val previousValue: String = "",
)

/**
 * Safety Rule 2: Snapshots pre-existing disabled packages BEFORE the first change on any TV.
 * Maintains a per-TV HistoryBook supporting:
 * - Individual Undo
 * - Restore Everything (re-enables only apps WE disabled)
 * - Return to Shipped State (matches exact pre-existing disabled snapshot)
 */
class TvHistoryAndRestore(private val store: TvKeyValueStore) {
    fun getShippedSnapshot(tvId: String): Set<String>? {
        val raw = store.getString("$SNAPSHOT_PREFIX$tvId", "")
        if (raw.isBlank()) return null
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { arr.getString(it) }.toSet()
        }.onFailure { err ->
            FaserfLogger.w(TAG, "Failed reading shipped snapshot for $tvId: ${err.message}")
        }.getOrNull()
    }

    suspend fun ensureShippedSnapshot(tvId: String, transport: TvTransport): Result<Set<String>> {
        getShippedSnapshot(tvId)?.let { return Result.success(it) }
        return transport.shell("pm list packages -d").map { res ->
            val pkgs = DebloatEngine.parsePackageLines(res.stdout)
            saveShippedSnapshot(tvId, pkgs)
            pkgs
        }
    }

    fun saveShippedSnapshot(tvId: String, preExistingDisabled: Set<String>) {
        if (getShippedSnapshot(tvId) != null) return // Never overwrite initial shipped state!
        val arr = JSONArray()
        preExistingDisabled.sorted().forEach(arr::put)
        store.putString("$SNAPSHOT_PREFIX$tvId", arr.toString())
    }

    fun getHistory(tvId: String): List<HistoryEntry> {
        val raw = store.getString("$HISTORY_PREFIX$tvId", "")
        if (raw.isBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                HistoryEntry(
                    id = o.optString("id"),
                    tvId = o.optString("tv_id", tvId),
                    action = runCatching { HistoryActionType.valueOf(o.optString("action")) }
                        .getOrDefault(HistoryActionType.DISABLE),
                    packageName = o.optString("package"),
                    label = o.optString("label"),
                    timestampMs = o.optLong("ts"),
                    undone = o.optBoolean("undone", false),
                    previousValue = o.optString("prev_value"),
                )
            }
        }.onFailure { err ->
            FaserfLogger.w(TAG, "Failed reading history for $tvId: ${err.message}")
        }.getOrDefault(emptyList())
    }

    fun recordAction(
        tvId: String,
        action: HistoryActionType,
        packageName: String,
        label: String = packageName,
        timestampMs: Long = System.currentTimeMillis(),
        previousValue: String = "",
    ): HistoryEntry {
        val entry = HistoryEntry(
            id = "${tvId}_${timestampMs}_$packageName",
            tvId = tvId,
            action = action,
            packageName = packageName,
            label = label,
            timestampMs = timestampMs,
            previousValue = previousValue,
        )
        val updated = getHistory(tvId) + entry
        saveHistory(tvId, updated)
        return entry
    }

    suspend fun undoEntry(tvId: String, transport: TvTransport, entryId: String): Result<Unit> {
        val entries = getHistory(tvId).toMutableList()
        val idx = entries.indexOfFirst { it.id == entryId }
        if (idx < 0) return Result.failure(IllegalArgumentException("History entry not found: $entryId"))
        val target = entries[idx]
        val cmd = when (target.action) {
            HistoryActionType.DISABLE -> "pm enable --user 0 ${target.packageName}"
            HistoryActionType.ENABLE, HistoryActionType.RESTORE -> "pm disable-user --user 0 ${target.packageName}"
            HistoryActionType.UNINSTALL_USER_APP -> "pm install-existing --user 0 ${target.packageName}"
            HistoryActionType.TWEAK_DNS -> buildDnsUndoCommand(target.previousValue)
            HistoryActionType.TWEAK_ANIMATION -> buildAnimationUndoCommand(target.previousValue)
        }
        return transport.shell(cmd).map {
            entries[idx] = target.copy(undone = true)
            saveHistory(tvId, entries)
        }
    }

    /** Re-enables every package WE disabled (never touches pre-existing shipped-disabled apps). */
    suspend fun restoreEverything(tvId: String, transport: TvTransport): Result<Int> {
        val shipped = getShippedSnapshot(tvId).orEmpty()
        val toRestore = getHistory(tvId)
            .filter { it.action == HistoryActionType.DISABLE && !it.undone }
            .map { it.packageName }
            .filterNot { shipped.contains(it) }
            .distinct()
        var restored = 0
        toRestore.forEach { pkg ->
            if (transport.shell("pm enable --user 0 $pkg").isSuccess) {
                recordAction(tvId, HistoryActionType.RESTORE, pkg, pkg)
                restored++
            }
        }
        return Result.success(restored)
    }

    /** Returns the TV strictly to its exact pre-change shipped disabled-package state. */
    suspend fun returnToShippedState(tvId: String, transport: TvTransport): Result<Int> {
        val shipped = getShippedSnapshot(tvId)
            ?: return Result.failure(IllegalStateException("No shipped snapshot recorded for $tvId"))
        val currentDisabled = transport.shell("pm list packages -d")
            .map { DebloatEngine.parsePackageLines(it.stdout) }
            .getOrElse { return Result.failure(it) }

        var changes = 0
        val enableNow = currentDisabled - shipped
        val disableNow = shipped - currentDisabled
        enableNow.forEach { pkg ->
            if (transport.shell("pm enable --user 0 $pkg").isSuccess) {
                recordAction(tvId, HistoryActionType.RESTORE, pkg, pkg)
                changes++
            }
        }
        disableNow.forEach { pkg ->
            if (transport.shell("pm disable-user --user 0 $pkg").isSuccess) {
                recordAction(tvId, HistoryActionType.DISABLE, pkg, pkg)
                changes++
            }
        }
        return Result.success(changes)
    }

    private fun saveHistory(tvId: String, entries: List<HistoryEntry>) {
        val arr = JSONArray()
        entries.takeLast(500).forEach { e ->
            arr.put(
                JSONObject()
                    .put("id", e.id)
                    .put("tv_id", e.tvId)
                    .put("action", e.action.name)
                    .put("package", e.packageName)
                    .put("label", e.label)
                    .put("ts", e.timestampMs)
                    .put("undone", e.undone)
                    .put("prev_value", e.previousValue),
            )
        }
        store.putString("$HISTORY_PREFIX$tvId", arr.toString())
    }

    companion object {
        private const val TAG = "TvHistoryAndRestore"
        private const val SNAPSHOT_PREFIX = "debloat_shipped_snapshot_v1_"
        private const val HISTORY_PREFIX = "debloat_history_v1_"

        fun buildDnsUndoCommand(previousValue: String): String {
            val parts = previousValue.split("|", limit = 2)
            val mode = parts.getOrNull(0).orEmpty().trim()
            val host = parts.getOrNull(1).orEmpty().trim()
            val modeCmd = if (mode.isBlank() || mode == "null") "settings delete global private_dns_mode"
            else "settings put global private_dns_mode '$mode'"
            val hostCmd = if (host.isBlank() || host == "null") "settings delete global private_dns_specifier"
            else "settings put global private_dns_specifier '$host'"
            return "$hostCmd && $modeCmd"
        }

        fun buildAnimationUndoCommand(previousValue: String): String {
            val parts = previousValue.split("|")
            val keys = listOf("window_animation_scale", "transition_animation_scale", "animator_duration_scale")
            return keys.mapIndexed { idx, key ->
                val v = parts.getOrNull(idx).orEmpty().trim()
                if (v.isBlank() || v == "null") "settings delete global $key" else "settings put global $key '$v'"
            }.joinToString(" && ")
        }
    }
}
