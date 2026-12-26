// SPDX-License-Identifier: MIT
package de.faserf.desktop.windows

import java.nio.file.Path
import java.util.Base64
import java.util.concurrent.TimeUnit

/** Taskbar progress states matching Windows `ITaskbarList3` `TBPFLAG`. */
enum class TaskbarProgressState(val win32Flag: Int) {
    NO_PROGRESS(0x0),
    INDETERMINATE(0x1),
    NORMAL(0x2),
    ERROR(0x4),
    PAUSED(0x8),
}

/** Taskbar hover thumbnail toolbar button descriptor (`THUMBBUTTON`). */
data class TaskbarThumbButton(
    val id: Int,
    val tooltip: String,
    val iconPath: Path? = null,
    val enabled: Boolean = true,
)

/** Windows Jump List task entry (`ICustomDestinationList` UserTasks). */
data class JumpListTask(
    val title: String,
    val arguments: String,
    val description: String = title,
    val iconPath: String? = null,
)

/** Transport interface allowing native WinRT/COM sidecars to execute `ITaskbarList3` directly. */
interface TaskbarNativeTransport {
    fun setProgressState(hwnd: Long, state: TaskbarProgressState): Boolean
    fun setProgressValue(hwnd: Long, completed: Long, total: Long): Boolean
    fun setOverlayIcon(hwnd: Long, iconPath: String?, description: String): Boolean
    fun setThumbnailButtons(hwnd: Long, buttons: List<TaskbarThumbButton>): Boolean
    fun registerJumpList(appUserModelId: String, executablePath: String, tasks: List<JumpListTask>): Boolean
}

/**
 * Windows 11 Taskbar & Jump List bridge (`ITaskbarList3` + `ICustomDestinationList`).
 *
 * Delegates low-latency progress bars, unread overlay badges, and thumbnail media toolbars
 * to a registered [TaskbarNativeTransport] when present, and falls back to a safe PowerShell
 * helper for Jump List registration. Cleanly no-ops off Windows for headless Linux CI tests.
 */
object WindowsTaskbarBridge {
    @Volatile private var transport: TaskbarNativeTransport? = null
    @Volatile var lastProgressStateForTest: TaskbarProgressState? = null
    @Volatile var lastProgressValueForTest: Pair<Long, Long>? = null
    @Volatile var lastOverlayForTest: Pair<String?, String>? = null
    @Volatile var lastThumbButtonsForTest: List<TaskbarThumbButton> = emptyList()
    @Volatile var lastJumpListForTest: List<JumpListTask> = emptyList()

    fun setTransport(nativeTransport: TaskbarNativeTransport?) {
        transport = nativeTransport
    }

    fun setProgressState(hwnd: Long, state: TaskbarProgressState): Boolean {
        lastProgressStateForTest = state
        if (hwnd == 0L || !WindowsFfm.isWindowsOs()) return false
        return transport?.setProgressState(hwnd, state) ?: false
    }

    fun setProgressValue(hwnd: Long, completed: Long, total: Long): Boolean {
        val safeTotal = total.coerceAtLeast(1L)
        val safeCompleted = completed.coerceIn(0L, safeTotal)
        lastProgressValueForTest = safeCompleted to safeTotal
        if (hwnd == 0L || !WindowsFfm.isWindowsOs()) return false
        return transport?.setProgressValue(hwnd, safeCompleted, safeTotal) ?: false
    }

    fun setOverlayIcon(hwnd: Long, icoPath: Path?, description: String = ""): Boolean {
        lastOverlayForTest = icoPath?.toString() to description.take(128)
        if (hwnd == 0L || !WindowsFfm.isWindowsOs()) return false
        return transport?.setOverlayIcon(hwnd, icoPath?.toString(), description.take(128)) ?: false
    }

    fun setThumbnailButtons(hwnd: Long, buttons: List<TaskbarThumbButton>): Boolean {
        val bounded = buttons.take(7)
        lastThumbButtonsForTest = bounded
        if (hwnd == 0L || !WindowsFfm.isWindowsOs()) return false
        return transport?.setThumbnailButtons(hwnd, bounded) ?: false
    }

    /** Generates a JSON Jump List specification suitable for sidecar or PowerShell registration. */
    fun buildJumpListJson(appUserModelId: String, executablePath: String, tasks: List<JumpListTask>): String {
        val escapedAumid = appUserModelId.replace("\"", "\\\"")
        val escapedExe = executablePath.replace("\\", "\\\\").replace("\"", "\\\"")
        val items = tasks.take(10).joinToString(",") { task ->
            val t = task.title.replace("\"", "\\\"").take(64)
            val a = task.arguments.replace("\"", "\\\"").take(256)
            val d = task.description.replace("\"", "\\\"").take(128)
            val i = task.iconPath?.replace("\\", "\\\\")?.replace("\"", "\\\"") ?: escapedExe
            """{"title":"$t","arguments":"$a","description":"$d","icon":"$i"}"""
        }
        return """{"appUserModelId":"$escapedAumid","executable":"$escapedExe","tasks":[$items]}"""
    }

    /** Registers Windows 11 taskbar right-click Jump List tasks for [appUserModelId]. */
    fun registerJumpList(
        appUserModelId: String,
        executablePath: String,
        tasks: List<JumpListTask>,
    ): Boolean {
        val bounded = tasks.take(10)
        lastJumpListForTest = bounded
        if (!WindowsFfm.isWindowsOs() || bounded.isEmpty()) return false
        transport?.let { return it.registerJumpList(appUserModelId, executablePath, bounded) }
        val jsonB64 = Base64.getEncoder().encodeToString(
            buildJumpListJson(appUserModelId, executablePath, bounded).toByteArray(Charsets.UTF_8),
        )
        val ps = buildString {
            appendLine("\$ErrorActionPreference = 'Stop'")
            appendLine("\$spec = [System.Text.Encoding]::UTF8.GetString([System.Convert]::FromBase64String('$jsonB64')) | ConvertFrom-Json")
            appendLine("\$startDir = Join-Path \$env:APPDATA 'Microsoft\\Windows\\Start Menu\\Programs\\FaserF'")
            appendLine("New-Item -ItemType Directory -Force -Path \$startDir | Out-Null")
            appendLine("\$ws = New-Object -ComObject WScript.Shell")
            appendLine("foreach (\$t in \$spec.tasks) {")
            appendLine("  \$safeName = (\$t.title -replace '[\\\\/:*?\"<>|]', '_').Trim()")
            appendLine("  \$lnk = \$ws.CreateShortcut((Join-Path \$startDir \"\$safeName.lnk\"))")
            appendLine("  \$lnk.TargetPath = \$spec.executable")
            appendLine("  \$lnk.Arguments = \$t.arguments")
            appendLine("  \$lnk.Description = \$t.description")
            appendLine("  if (\$t.icon) { \$lnk.IconLocation = \$t.icon }")
            appendLine("  \$lnk.Save()")
            appendLine("}")
        }
        val encoded = Base64.getEncoder().encodeToString(ps.toByteArray(Charsets.UTF_16LE))
        return runCatching {
            val proc = ProcessBuilder("powershell.exe", "-NoProfile", "-NonInteractive", "-WindowStyle", "Hidden", "-EncodedCommand", encoded)
                .redirectErrorStream(true).start()
            if (!proc.waitFor(6, TimeUnit.SECONDS)) {
                proc.destroyForcibly()
                false
            } else {
                proc.exitValue() == 0
            }
        }.getOrDefault(false)
    }
}
