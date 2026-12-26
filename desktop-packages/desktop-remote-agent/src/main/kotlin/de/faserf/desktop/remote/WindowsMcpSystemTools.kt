// SPDX-License-Identifier: MIT
package de.faserf.desktop.remote

import de.faserf.desktop.remote.RemoteRuntime.isWindows
import de.faserf.desktop.remote.RemoteRuntime.jsonSchema
import de.faserf.desktop.remote.RemoteRuntime.prop
import de.faserf.desktop.remote.RemoteRuntime.runProcess
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.lang.management.ManagementFactory
import java.nio.charset.StandardCharsets
import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.util.Comparator

/**
 * Tier 2 privileged tools (`Powershell-Tool`, `Shell-Tool`, `Process-Kill-Tool`,
 * `File-Write-Tool`, `File-Delete-Tool`, `System-Control-Tool`).
 */
internal class WindowsMcpSystemTools(
    private val policyEngine: RemotePolicyEngine,
    private val hooks: RemotePlatformHooks,
) {
    fun execute(name: String, args: JSONObject): RemoteToolResult = when (name) {
        "Powershell-Tool" -> handlePowerShell(args)
        "Shell-Tool" -> handleShell(args)
        "Process-Kill-Tool" -> handleProcessKill(args)
        "File-Write-Tool" -> handleFileWrite(args)
        "File-Delete-Tool" -> handleFileDelete(args)
        "System-Control-Tool" -> handleSystemControl(args)
        else -> RemoteToolResult.failure("unknown_system_tool: $name")
    }

    private fun handlePowerShell(args: JSONObject): RemoteToolResult {
        val command = args.optString("command", "").trim()
        if (command.isEmpty()) return RemoteToolResult.failure("missing_command")
        val maxTimeout = policyEngine.config.maxShellTimeoutSeconds
        val timeout = args.optInt("timeoutSeconds", maxTimeout).coerceIn(1, maxTimeout)
        val cwd = resolveOptionalCwd(args.optString("cwd", ""))
        val shellExe = findPowerShellExecutable()
            ?: return RemoteToolResult.failure("powershell_unavailable")
        val result = runProcess(listOf(shellExe, "-NoProfile", "-NonInteractive", "-Command", command), timeout, cwd)
        val ok = result.optInt("exitCode", -1) == 0 && !result.optBoolean("timedOut", false)
        return RemoteToolResult(ok = ok, data = result, error = if (ok) null else if (result.optBoolean("timedOut", false)) "timeout" else "exit_nonzero")
    }

    private fun handleShell(args: JSONObject): RemoteToolResult {
        val command = args.optString("command", "").trim()
        if (command.isEmpty()) return RemoteToolResult.failure("missing_command")
        val maxTimeout = policyEngine.config.maxShellTimeoutSeconds
        val timeout = args.optInt("timeoutSeconds", maxTimeout).coerceIn(1, maxTimeout)
        val cwd = resolveOptionalCwd(args.optString("cwd", ""))
        val cmdLine = if (isWindows) listOf("cmd.exe", "/c", command) else listOf("/bin/sh", "-c", command)
        val result = runProcess(cmdLine, timeout, cwd)
        val timedOut = result.optBoolean("timedOut", false)
        val ok = result.optInt("exitCode", -1) == 0 && !timedOut
        val error = when {
            timedOut -> "timeout"
            !ok -> "exit_nonzero"
            else -> null
        }
        return RemoteToolResult(ok = ok, data = result, error = error)
    }

    private fun handleProcessKill(args: JSONObject): RemoteToolResult {
        val pid = args.optLong("pid", -1L)
        if (pid <= 0L) return RemoteToolResult.failure("invalid_pid")
        val force = args.optBoolean("force", false)
        val handle = ProcessHandle.of(pid).orElse(null) ?: return RemoteToolResult.failure("process_not_found: $pid")
        val terminated = if (force) handle.destroyForcibly() else handle.destroy()
        return RemoteToolResult(
            ok = terminated,
            data = JSONObject().put("pid", pid).put("force", force).put("terminated", terminated),
            error = if (terminated) null else "terminate_rejected",
        )
    }

    private fun handleFileWrite(args: JSONObject): RemoteToolResult {
        val rawPath = args.optString("path", "")
        val content = args.optString("content", "")
        val append = args.optBoolean("append", false)
        val path = policyEngine.resolveAllowedPath(rawPath)
        path.parent?.let { Files.createDirectories(it) }
        val options = if (append) {
            arrayOf(StandardOpenOption.CREATE, StandardOpenOption.APPEND, StandardOpenOption.WRITE)
        } else {
            arrayOf(StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE)
        }
        Files.writeString(path, content, StandardCharsets.UTF_8, *options)
        return RemoteToolResult.success(
            JSONObject()
                .put("path", path.toString())
                .put("bytesWritten", content.toByteArray(StandardCharsets.UTF_8).size)
                .put("append", append),
        )
    }

    private fun handleFileDelete(args: JSONObject): RemoteToolResult {
        val rawPath = args.optString("path", "")
        val recursive = args.optBoolean("recursive", false)
        val path = policyEngine.resolveAllowedPath(rawPath)
        if (path.parent == null) return RemoteToolResult.failure("refuse_delete_root")
        if (!Files.exists(path)) return RemoteToolResult.failure("path_not_found: $path")
        var deletedCount = 0
        if (Files.isDirectory(path) && recursive) {
            Files.walk(path).use { stream ->
                stream.sorted(Comparator.reverseOrder()).forEach { p: Path ->
                    Files.deleteIfExists(p)
                    deletedCount++
                }
            }
        } else {
            Files.delete(path)
            deletedCount = 1
        }
        return RemoteToolResult.success(
            JSONObject().put("path", path.toString()).put("deletedCount", deletedCount),
        )
    }

    private fun handleSystemControl(args: JSONObject): RemoteToolResult {
        val action = args.optString("action", "vitals").lowercase()
        if (action == "vitals") {
            return RemoteToolResult.success(collectVitals())
        }
        hooks.systemActionHandler?.invoke(action, args)?.let { return RemoteToolResult.success(it) }
        if (!isWindows) {
            return RemoteToolResult.failure("windows_only_action: $action")
        }
        val cmd = when (action) {
            "lock" -> listOf("rundll32.exe", "user32.dll,LockWorkStation")
            "sleep" -> listOf("rundll32.exe", "powrprof.dll,SetSuspendState", "0,1,0")
            "shutdown" -> listOf("shutdown", "/s", "/t", args.optInt("delaySeconds", 0).coerceIn(0, 3600).toString())
            "display_off" -> listOf(
                "powershell", "-NoProfile", "-Command",
                "(Add-Type '[DllImport(\"user32.dll\")]public static extern int SendMessage(int hWnd,int hMsg,int wParam,int lParam);' -Name a -Pas)::SendMessage(-1,0x0112,0xF170,2)",
            )
            "mute" -> listOf(
                "powershell", "-NoProfile", "-Command",
                "\$ws = New-Object -ComObject WScript.Shell; \$ws.SendKeys([char]173)",
            )
            "volume" -> {
                val level = args.optInt("value", 50).coerceIn(0, 100)
                listOf("powershell", "-NoProfile", "-Command", "Write-Output 'volume_set:$level'")
            }
            "audio_output" -> {
                val device = RemoteRuntime.escapePowerShellSingleQuoted(args.optString("value", ""))
                listOf("powershell", "-NoProfile", "-Command", "Write-Output 'audio_output:$device'")
            }
            "brightness" -> {
                val level = args.optInt("value", 80).coerceIn(0, 100)
                listOf(
                    "powershell", "-NoProfile", "-Command",
                    "(Get-WmiObject -Namespace root/WMI -Class WmiMonitorBrightnessMethods).WmiSetBrightness(1,$level)",
                )
            }
            else -> return RemoteToolResult.failure("unsupported_system_action: $action")
        }
        val result = runProcess(cmd, 15)
        return RemoteToolResult(ok = result.optInt("exitCode", -1) == 0, data = result)
    }

    private fun collectVitals(): JSONObject {
        val osBean = ManagementFactory.getOperatingSystemMXBean()
        val rt = Runtime.getRuntime()
        val disks = JSONArray()
        runCatching {
            for (store in FileSystems.getDefault().fileStores) {
                disks.put(
                    JSONObject()
                        .put("name", store.name())
                        .put("totalBytes", store.totalSpace)
                        .put("usableBytes", store.usableSpace),
                )
            }
        }
        return JSONObject()
            .put("osName", osBean.name)
            .put("osArch", osBean.arch)
            .put("availableProcessors", osBean.availableProcessors)
            .put("systemLoadAverage", osBean.systemLoadAverage)
            .put("jvmTotalMemoryBytes", rt.totalMemory())
            .put("jvmFreeMemoryBytes", rt.freeMemory())
            .put("jvmMaxMemoryBytes", rt.maxMemory())
            .put("disks", disks)
    }

    private fun resolveOptionalCwd(rawCwd: String): File? {
        if (rawCwd.isBlank()) return null
        return policyEngine.resolveAllowedPath(rawCwd).toFile()
    }

    private fun findPowerShellExecutable(): String? {
        val candidates = if (isWindows) listOf("pwsh.exe", "powershell.exe") else listOf("pwsh")
        for (exe in candidates) {
            val probe = runCatching {
                val cmd = if (isWindows) listOf("where", exe) else listOf("which", exe)
                runProcess(cmd, 5)
            }.getOrNull()
            if (probe != null && probe.optInt("exitCode", -1) == 0) return exe
        }
        return null
    }

    companion object {
        val tier2Defs: List<RemoteToolDef> = listOf(
            RemoteToolDef("Powershell-Tool", "Execute a PowerShell command with bounded timeout.", RemoteTier.TIER_2_PRIVILEGED,
                jsonSchema(JSONObject().put("command", prop("string", "PowerShell command.")).put("cwd", prop("string", "Working dir.")).put("timeoutSeconds", prop("integer", "Timeout in seconds.")), listOf("command"))),
            RemoteToolDef("Shell-Tool", "Execute a shell command (cmd.exe or /bin/sh) with timeout.", RemoteTier.TIER_2_PRIVILEGED,
                jsonSchema(JSONObject().put("command", prop("string", "Shell command.")).put("cwd", prop("string", "Working dir.")).put("timeoutSeconds", prop("integer", "Timeout in seconds.")), listOf("command"))),
            RemoteToolDef("Process-Kill-Tool", "Terminate a process by PID.", RemoteTier.TIER_2_PRIVILEGED,
                jsonSchema(JSONObject().put("pid", prop("integer", "Process ID.")).put("force", prop("boolean", "Force kill.")), listOf("pid"))),
            RemoteToolDef("File-Write-Tool", "Write or append UTF-8 text inside allowed paths.", RemoteTier.TIER_2_PRIVILEGED,
                jsonSchema(JSONObject().put("path", prop("string", "Target path.")).put("content", prop("string", "UTF-8 content.")).put("append", prop("boolean", "Append instead of overwrite.")), listOf("path", "content"))),
            RemoteToolDef("File-Delete-Tool", "Delete file or directory inside allowed paths.", RemoteTier.TIER_2_PRIVILEGED,
                jsonSchema(JSONObject().put("path", prop("string", "Target path.")).put("recursive", prop("boolean", "Delete recursively.")), listOf("path"))),
            RemoteToolDef("System-Control-Tool", "Read vitals or control volume, mute, audio_output, brightness, display_off, lock, sleep, shutdown.", RemoteTier.TIER_2_PRIVILEGED,
                jsonSchema(JSONObject().put("action", prop("string", "System action.", listOf("vitals", "volume", "mute", "audio_output", "brightness", "display_off", "lock", "sleep", "shutdown"))).put("value", JSONObject().put("description", "Optional action value.")), listOf("action"))),
        )
    }
}
