// SPDX-License-Identifier: MIT
package de.faserf.tvremote.devices

import de.faserf.tvremote.transport.AdbAuthorizedKey
import de.faserf.tvremote.transport.AdbWirelessPairing
import de.faserf.tvremote.transport.TvTransport

/**
 * "Who Has Access" manager for inspecting and curating ADB keys authorized on a TV.
 * Never revokes the current device's own key.
 */
class TvAccessManager(private val store: TvKeyValueStore) {
    fun parseAuthorizedKeys(
        rawLines: List<String>,
        ownFingerprint: String,
        activeRemoteLabels: Set<String> = emptySet(),
    ): List<AdbAuthorizedKey> {
        val pinnedMine = getPinnedFingerprints()
        return rawLines
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") }
            .map { line ->
                val label = line.substringAfter(" ", "unknown").trim().ifBlank { "unknown" }
                val fp = AdbWirelessPairing.computeAdbKeyFingerprint(line)
                val isMine = fp.equals(ownFingerprint, ignoreCase = true) || pinnedMine.contains(fp)
                val isActive = activeRemoteLabels.any { active ->
                    label.contains(active, ignoreCase = true) || active.contains(fp.take(8), ignoreCase = true)
                } || fp.equals(ownFingerprint, ignoreCase = true)
                AdbAuthorizedKey(
                    rawLine = line,
                    label = label,
                    fingerprintSha256 = fp,
                    isActive = isActive,
                    isMine = isMine,
                )
            }
            .distinctBy { it.fingerprintSha256 }
    }

    fun getPinnedFingerprints(): Set<String> =
        store.getString(MINE_STORE_KEY, "")
            .split(",")
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toSet()

    fun markAsMine(fingerprintSha256: String, mine: Boolean = true) {
        val current = getPinnedFingerprints().toMutableSet()
        if (mine) current.add(fingerprintSha256) else current.remove(fingerprintSha256)
        store.putString(MINE_STORE_KEY, current.joinToString(","))
    }

    suspend fun fetchKeys(transport: TvTransport, ownFingerprint: String): Result<List<AdbAuthorizedKey>> {
        val activeOut = transport.shell("ss -tn 2>/dev/null || netstat -tn 2>/dev/null")
            .getOrNull()?.stdout.orEmpty()
        val activeHint = if (activeOut.contains(":5555")) setOf(ownFingerprint.take(8)) else emptySet()
        return transport.readAdbKeys().map { lines ->
            parseAuthorizedKeys(lines, ownFingerprint, activeHint)
        }
    }

    suspend fun revokeOthers(
        transport: TvTransport,
        currentKeys: List<AdbAuthorizedKey>,
        ownFingerprint: String,
    ): Result<Int> {
        val keep = currentKeys.filter {
            it.isMine || it.fingerprintSha256.equals(ownFingerprint, ignoreCase = true)
        }
        val revokedCount = currentKeys.size - keep.size
        if (keep.isEmpty()) {
            return Result.failure(IllegalStateException("Refusing to revoke all keys (own key missing from adb_keys)."))
        }
        return transport.writeAdbKeys(keep.map { it.rawLine }).map { revokedCount }
    }

    suspend fun revokeKey(
        transport: TvTransport,
        currentKeys: List<AdbAuthorizedKey>,
        targetFingerprint: String,
        ownFingerprint: String,
    ): Result<Unit> {
        if (targetFingerprint.equals(ownFingerprint, ignoreCase = true)) {
            return Result.failure(IllegalArgumentException("Cannot revoke this device's own ADB key."))
        }
        val remaining = currentKeys.filterNot { it.fingerprintSha256.equals(targetFingerprint, ignoreCase = true) }
        return transport.writeAdbKeys(remaining.map { it.rawLine })
    }

    /** Sends a benign shell probe so the TV brings up the remote "Allow USB debugging?" dialog. */
    suspend fun triggerAllowDebuggingPrompt(transport: TvTransport): Result<Unit> =
        transport.connect()

    companion object {
        const val MINE_STORE_KEY = "tv_access_mine_fps_v1"
    }
}
