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
        val activeOut = transport.shell("cat /proc/net/tcp6 /proc/net/tcp 2>/dev/null").getOrNull()?.stdout.orEmpty()
        val activeClients = parseProcTcpClients(activeOut, setOf(5555, transport.port))
        val activeHint = activeClients.map { it.substringBefore(":") }.toSet() + setOf(ownFingerprint.take(8))
        val dumpsys = transport.shell("dumpsys adb 2>/dev/null").getOrNull()?.stdout.orEmpty()
        if (dumpsys.contains("debugging_manager")) {
            val fromDumpsys = parseDumpsysAdbKeys(dumpsys, ownFingerprint, activeHint)
            if (fromDumpsys.isNotEmpty()) return Result.success(fromDumpsys)
        }
        return transport.readAdbKeys().map { lines ->
            parseAuthorizedKeys(lines, ownFingerprint, activeHint)
        }
    }

    /** Revokes all authorized keys via Android IAdbManager binder call (SDK 30..36 -> tx code 3). */
    suspend fun revokeAllViaBinder(transport: TvTransport): Result<Boolean> {
        val sdk = transport.shell("getprop ro.build.version.sdk").getOrNull()?.stdout?.trim()?.toIntOrNull()
        val txCode = sdk?.takeIf { it in 30..36 }?.let { 3 }
            ?: return Result.success(false)
        return transport.shell("service call adb $txCode 2>&1").map { res ->
            res.exitCode == 0 && res.stdout.contains("Parcel(00000000")
        }
    }

    /** Inspects current screen via `uiautomator dump` for an "Allow debugging?" dialog. */
    suspend fun detectAllowDebuggingPrompt(transport: TvTransport): Result<Boolean> =
        transport.shell("uiautomator dump /dev/tty 2>/dev/null").map { res ->
            hasAllowDebuggingPrompt(res.stdout)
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
        private val DUMPSYS_KEY_RE = Regex("(QAAAA[A-Za-z0-9+/]+={0,2})(?:[ \\t]+([^\\r\\n\"]*))?")
        private val NEXT_FIELD_RE = Regex("^\\s*(?:[a-z_]+=|[{}])", RegexOption.MULTILINE)

        fun parseDumpsysAdbKeys(
            dumpsys: String,
            ownFingerprint: String,
            activeHint: Set<String> = emptySet(),
        ): List<AdbAuthorizedKey> {
            val section = dumpsys.indexOf("user_keys=").takeIf { it >= 0 }?.let { start ->
                val from = start + "user_keys=".length
                val end = NEXT_FIELD_RE.find(dumpsys, from)?.range?.first ?: dumpsys.length
                dumpsys.substring(from, end)
            }.orEmpty()
            val lines = section.lines().map { it.trim() }.filter { it.isNotEmpty() }
            val extraTags = Regex("<adbKey\\b[^>]*key=\"([^\"]+)\"[^>]*>").findAll(dumpsys)
                .map { it.groupValues[1].trim() }.toList()
            return (lines + extraTags).mapNotNull { raw ->
                val match = DUMPSYS_KEY_RE.matchEntire(raw) ?: return@mapNotNull null
                val keyB64 = match.groupValues[1]
                val label = match.groupValues[2].trim().ifBlank { "unknown" }
                val fp = AdbWirelessPairing.computeAdbKeyFingerprint(keyB64)
                val isMine = fp.equals(ownFingerprint, ignoreCase = true)
                val isActive = isMine || activeHint.any { label.contains(it, ignoreCase = true) }
                AdbAuthorizedKey(rawLine = raw, label = label, fingerprintSha256 = fp, isActive = isActive, isMine = isMine)
            }.distinctBy { it.fingerprintSha256 }
        }

        fun parseProcTcpClients(procText: String, targetPorts: Set<Int>): List<String> =
            procText.lineSequence().mapNotNull { line ->
                val cols = line.trim().split(Regex("\\s+"))
                if (cols.size < 4 || !cols[0].endsWith(":") || cols[3] != "01") return@mapNotNull null
                val localPort = cols[1].substringAfter(":").toIntOrNull(16) ?: return@mapNotNull null
                if (localPort !in targetPorts) return@mapNotNull null
                val remotePort = cols[2].substringAfter(":").toIntOrNull(16) ?: 0
                val remoteHex = cols[2].substringBefore(":")
                val ip = decodeProcHexIp(remoteHex) ?: return@mapNotNull null
                "$ip:$remotePort"
            }.distinct().toList()

        private fun decodeProcHexIp(hex: String): String? {
            if (hex.length != 8 && hex.length != 32) return null
            val bytes = runCatching {
                hex.chunked(8).flatMap { w -> w.chunked(2).map { it.toInt(16).toByte() }.reversed() }.toByteArray()
            }.getOrNull() ?: return null
            val ipv4 = if (bytes.size == 16 && bytes.take(10).all { it == 0.toByte() } &&
                bytes[10] == 0xFF.toByte() && bytes[11] == 0xFF.toByte()
            ) bytes.copyOfRange(12, 16) else bytes
            return runCatching { java.net.InetAddress.getByAddress(ipv4).hostAddress }.getOrNull()
        }

        fun hasAllowDebuggingPrompt(uiXml: String): Boolean {
            val lower = uiXml.lowercase()
            return lower.contains("allow usb debugging") ||
                lower.contains("allow debugging") ||
                (lower.contains("always allow") && lower.contains("rsa key fingerprint"))
        }
    }
}
