// SPDX-License-Identifier: MIT
package de.faserf.remotecontrol

import de.faserf.network.optBoolOrNull
import de.faserf.network.optDoubleOrNull
import de.faserf.network.optFirstNonBlank
import de.faserf.network.optIntOrNull
import de.faserf.network.optLongOrNull
import de.faserf.network.optStringOrNull
import de.faserf.network.toStringList
import org.json.JSONObject

/** Permission tier for Companion v2 remote operations. */
enum class RemoteTier(val wireName: String) {
    TIER_0_READ("tier_0_read"),
    TIER_1_INTERACTIVE("tier_1_interactive"),
    TIER_2_PRIVILEGED("tier_2_privileged");

    companion object {
        fun fromWire(value: String?): RemoteTier? {
            val norm = value?.trim()?.lowercase() ?: return null
            return entries.firstOrNull {
                it.wireName == norm || it.name.equals(norm, ignoreCase = true)
            } ?: when (norm) {
                "0", "tier0", "read" -> TIER_0_READ
                "1", "tier1", "interactive" -> TIER_1_INTERACTIVE
                "2", "tier2", "privileged" -> TIER_2_PRIVILEGED
                else -> null
            }
        }
    }
}

/** Approval gate policy governing a remote device or tier. */
enum class ApprovalMode(val wireName: String) {
    DISABLED("disabled"),
    LOCAL_PROMPT("local_prompt"),
    PAIRED_TOKEN("paired_token"),
    TELEGRAM_APPROVAL("telegram_approval");

    companion object {
        fun fromWire(value: String?): ApprovalMode? {
            val norm = value?.trim()?.lowercase() ?: return null
            return entries.firstOrNull {
                it.wireName == norm || it.name.equals(norm, ignoreCase = true)
            }
        }
    }
}

/** Connection endpoint metadata for a Companion v2 + MCP remote host. */
data class RemoteDeviceEndpoint(
    val host: String,
    val port: Int = DEFAULT_PORT,
    val mcpPort: Int = DEFAULT_MCP_PORT,
    val useTls: Boolean = false,
    val bearerToken: String = "",
    val deviceId: String = "",
    val deviceName: String = "",
) {
    private val formattedHost: String
        get() {
            val trimmed = host.trim()
            return if (trimmed.contains(':') && !trimmed.startsWith("[")) "[$trimmed]" else trimmed
        }

    fun baseHttpUrl(): String = "${if (useTls) "https" else "http"}://$formattedHost:$port"

    fun wsRemoteUrl(token: String = bearerToken, includeTokenQuery: Boolean = false): String {
        val base = "${if (useTls) "wss" else "ws"}://$formattedHost:$port/ws/remote"
        return if (includeTokenQuery && token.isNotBlank()) {
            "$base?token=${java.net.URLEncoder.encode(token, Charsets.UTF_8.name())}"
        } else {
            base
        }
    }

    fun mcpUrl(): String = "${if (useTls) "https" else "http"}://$formattedHost:$mcpPort/mcp"

    fun withToken(token: String): RemoteDeviceEndpoint = copy(bearerToken = token)

    companion object {
        const val DEFAULT_PORT = 8765
        const val DEFAULT_MCP_PORT = 8000
    }
}

/** Result of `GET /api/v1/info`. */
data class RemoteDeviceInfo(
    val ok: Boolean,
    val deviceId: String,
    val deviceName: String,
    val deviceClass: String,
    val launcherVersion: String,
    val protocolVersion: Int,
    val nativeHaConnected: Boolean,
    val port: Int,
    val capabilities: List<String>,
    val raw: JSONObject = JSONObject(),
) {
    companion object {
        fun fromJson(obj: JSONObject): RemoteDeviceInfo = RemoteDeviceInfo(
            ok = obj.optBoolean("ok", true),
            deviceId = obj.optStringOrNull("device_id").orEmpty(),
            deviceName = obj.optFirstNonBlank("device_name", "name"),
            deviceClass = obj.optStringOrNull("device_class").orEmpty(),
            launcherVersion = obj.optStringOrNull("launcher_version").orEmpty(),
            protocolVersion = obj.optInt("protocol_version", 1),
            nativeHaConnected = obj.optBoolean("native_ha_connected", false),
            port = obj.optInt("port", RemoteDeviceEndpoint.DEFAULT_PORT),
            capabilities = obj.optJSONArray("capabilities").toStringList(),
            raw = obj,
        )
    }
}

/** System health & OS vitals snapshot from `GET /api/v1/vitals`. */
data class RemoteVitals(
    val ok: Boolean,
    val ramPercent: Double,
    val cpuPercent: Double? = null,
    val diskPercent: Double? = null,
    val batteryPercent: Int? = null,
    val acOnline: Boolean = true,
    val batterySaver: Boolean = false,
    val totalRamMb: Long = 0L,
    val usedRamMb: Long = 0L,
    val activeWindowTitle: String = "",
    val focusAssistBusy: Boolean = false,
    val screenOn: Boolean = true,
    val localAdbReady: Boolean = false,
    val accessibilityReady: Boolean = false,
    val uptimeSeconds: Long? = null,
    val raw: JSONObject = JSONObject(),
) {
    companion object {
        fun fromJson(obj: JSONObject): RemoteVitals {
            val os = obj.optJSONObject("os_vitals") ?: obj
            return RemoteVitals(
                ok = obj.optBoolean("ok", true),
                ramPercent = os.optDoubleOrNull("ram_percent")
                    ?: obj.optDoubleOrNull("ram_percent") ?: 0.0,
                cpuPercent = obj.optDoubleOrNull("cpu_percent") ?: os.optDoubleOrNull("cpu_percent"),
                diskPercent = obj.optDoubleOrNull("disk_percent") ?: os.optDoubleOrNull("disk_percent"),
                batteryPercent = os.optIntOrNull("battery_percent") ?: obj.optIntOrNull("battery_percent"),
                acOnline = os.optBoolOrNull("ac_online") ?: obj.optBoolean("ac_online", true),
                batterySaver = os.optBoolOrNull("battery_saver") ?: obj.optBoolean("battery_saver", false),
                totalRamMb = os.optLongOrNull("total_ram_mb") ?: obj.optLong("total_ram_mb", 0L),
                usedRamMb = os.optLongOrNull("used_ram_mb") ?: obj.optLong("used_ram_mb", 0L),
                activeWindowTitle = os.optStringOrNull("active_window_title")
                    ?: obj.optStringOrNull("active_window_title").orEmpty(),
                focusAssistBusy = os.optBoolOrNull("focus_assist_busy")
                    ?: obj.optBoolean("focus_assist_busy", false),
                screenOn = obj.optBoolean("screen_on", true),
                localAdbReady = obj.optBoolean("local_adb_ready", false),
                accessibilityReady = obj.optBoolean("accessibility_ready", false),
                uptimeSeconds = obj.optLongOrNull("uptime_seconds") ?: os.optLongOrNull("uptime_seconds"),
                raw = obj,
            )
        }
    }
}

/** Open desktop window entry from `GET /api/v1/windows`. */
data class RemoteWindowInfo(
    val handle: String,
    val title: String,
    val processName: String = "",
    val pid: Int? = null,
    val x: Int = 0,
    val y: Int = 0,
    val width: Int = 0,
    val height: Int = 0,
    val isActive: Boolean = false,
    val isMinimized: Boolean = false,
    val isMaximized: Boolean = false,
    val raw: JSONObject = JSONObject(),
) {
    companion object {
        fun fromJson(obj: JSONObject): RemoteWindowInfo = RemoteWindowInfo(
            handle = obj.optFirstNonBlank("handle", "hwnd", "id"),
            title = obj.optStringOrNull("title").orEmpty(),
            processName = obj.optFirstNonBlank("process_name", "process"),
            pid = obj.optIntOrNull("pid"),
            x = obj.optInt("x", 0),
            y = obj.optInt("y", 0),
            width = obj.optInt("width", 0),
            height = obj.optInt("height", 0),
            isActive = obj.optBoolean("is_active", false),
            isMinimized = obj.optBoolean("is_minimized", false),
            isMaximized = obj.optBoolean("is_maximized", false),
            raw = obj,
        )
    }
}

/** Running process entry from `GET /api/v1/processes`. */
data class RemoteProcessInfo(
    val pid: Int,
    val name: String,
    val cpuPercent: Double = 0.0,
    val memoryMb: Double = 0.0,
    val status: String = "",
    val commandLine: String = "",
    val raw: JSONObject = JSONObject(),
) {
    companion object {
        fun fromJson(obj: JSONObject): RemoteProcessInfo = RemoteProcessInfo(
            pid = obj.optInt("pid", 0),
            name = obj.optStringOrNull("name").orEmpty(),
            cpuPercent = obj.optDoubleOrNull("cpu_percent") ?: 0.0,
            memoryMb = obj.optDoubleOrNull("memory_mb") ?: 0.0,
            status = obj.optStringOrNull("status").orEmpty(),
            commandLine = obj.optFirstNonBlank("command_line", "cmdline"),
            raw = obj,
        )
    }
}

/** Remote filesystem entry from `GET /api/v1/files`. */
data class RemoteFileEntry(
    val name: String,
    val path: String,
    val isDirectory: Boolean,
    val sizeBytes: Long = 0L,
    val modifiedEpochMs: Long? = null,
    val raw: JSONObject = JSONObject(),
) {
    companion object {
        fun fromJson(obj: JSONObject): RemoteFileEntry = RemoteFileEntry(
            name = obj.optStringOrNull("name").orEmpty(),
            path = obj.optStringOrNull("path").orEmpty(),
            isDirectory = obj.optBoolOrNull("is_directory") ?: obj.optBoolean("is_dir", false),
            sizeBytes = obj.optLongOrNull("size_bytes") ?: obj.optLong("size", 0L),
            modifiedEpochMs = obj.optLongOrNull("modified_epoch_ms") ?: obj.optLongOrNull("mtime_ms"),
            raw = obj,
        )
    }
}

/** Result of `POST /api/v1/shell/exec`. */
data class RemoteShellResult(
    val ok: Boolean,
    val command: String,
    val shell: String,
    val exitCode: Int,
    val stdout: String,
    val stderr: String,
    val durationMs: Long = 0L,
    val raw: JSONObject = JSONObject(),
) {
    companion object {
        fun fromJson(
            obj: JSONObject,
            fallbackCommand: String = "",
            fallbackShell: String = "",
        ): RemoteShellResult = RemoteShellResult(
            ok = obj.optBoolean("ok", obj.optInt("exit_code", -1) == 0),
            command = obj.optStringOrNull("command") ?: fallbackCommand,
            shell = obj.optStringOrNull("shell") ?: fallbackShell,
            exitCode = obj.optInt("exit_code", -1),
            stdout = obj.optString("stdout", ""),
            stderr = obj.optString("stderr", ""),
            durationMs = obj.optLong("duration_ms", 0L),
            raw = obj,
        )
    }
}

/** Audit log entry from `GET /api/v1/audit`. */
data class RemoteAuditEntry(
    val id: String,
    val timestamp: String,
    val action: String,
    val tier: RemoteTier? = null,
    val decision: String,
    val actor: String = "",
    val target: String = "",
    val detail: String = "",
    val raw: JSONObject = JSONObject(),
) {
    companion object {
        fun fromJson(obj: JSONObject): RemoteAuditEntry = RemoteAuditEntry(
            id = obj.optStringOrNull("id").orEmpty(),
            timestamp = obj.optStringOrNull("timestamp").orEmpty(),
            action = obj.optStringOrNull("action").orEmpty(),
            tier = RemoteTier.fromWire(obj.optStringOrNull("tier")),
            decision = obj.optFirstNonBlank("decision", "status"),
            actor = obj.optStringOrNull("actor").orEmpty(),
            target = obj.optStringOrNull("target").orEmpty(),
            detail = obj.optFirstNonBlank("detail", "message"),
            raw = obj,
        )
    }
}

/** Security policy snapshot from `GET/POST /api/v1/policy`. */
data class RemotePolicySnapshot(
    val killSwitchActive: Boolean,
    val defaultApprovalMode: ApprovalMode,
    val tierModes: Map<RemoteTier, ApprovalMode>,
    val telegramApprovalRequired: Boolean,
    val allowShell: Boolean,
    val allowFiles: Boolean,
    val allowInput: Boolean,
    val allowScreenCapture: Boolean,
    val raw: JSONObject = JSONObject(),
) {
    companion object {
        fun fromJson(obj: JSONObject): RemotePolicySnapshot {
            val policyObj = obj.optJSONObject("policy") ?: obj
            val tiersObj = policyObj.optJSONObject("tier_modes")
            val tierModes = buildMap {
                tiersObj?.keys()?.forEach { key ->
                    val tier = RemoteTier.fromWire(key)
                    val mode = ApprovalMode.fromWire(tiersObj.optStringOrNull(key))
                    if (tier != null && mode != null) put(tier, mode)
                }
            }
            return RemotePolicySnapshot(
                killSwitchActive = policyObj.optBoolean("kill_switch_active", false),
                defaultApprovalMode = ApprovalMode.fromWire(policyObj.optStringOrNull("default_approval_mode"))
                    ?: ApprovalMode.TELEGRAM_APPROVAL,
                tierModes = tierModes,
                telegramApprovalRequired = policyObj.optBoolean("telegram_approval_required", true),
                allowShell = policyObj.optBoolean("allow_shell", false),
                allowFiles = policyObj.optBoolean("allow_files", false),
                allowInput = policyObj.optBoolean("allow_input", false),
                allowScreenCapture = policyObj.optBoolean("allow_screen_capture", false),
                raw = policyObj,
            )
        }
    }
}

/** Generic action response wrapper for mutating endpoints. */
data class RemoteActionResult(
    val ok: Boolean,
    val action: String = "",
    val message: String = "",
    val status: String = "",
    val data: JSONObject = JSONObject(),
) {
    companion object {
        fun fromJson(obj: JSONObject, fallbackAction: String = ""): RemoteActionResult = RemoteActionResult(
            ok = obj.optBoolean("ok", true),
            action = obj.optStringOrNull("action") ?: fallbackAction,
            message = obj.optFirstNonBlank("message", "error"),
            status = obj.optStringOrNull("status").orEmpty(),
            data = obj,
        )
    }
}
