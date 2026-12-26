// SPDX-License-Identifier: MIT
package de.faserf.desktop.remote

import de.faserf.desktop.remote.RemoteRuntime.escapePowerShellSingleQuoted
import de.faserf.desktop.remote.RemoteRuntime.escapeXml
import de.faserf.desktop.remote.RemoteRuntime.isWindows
import de.faserf.desktop.remote.RemoteRuntime.jsonSchema
import de.faserf.desktop.remote.RemoteRuntime.prop
import de.faserf.desktop.remote.RemoteRuntime.runProcess
import org.json.JSONArray
import org.json.JSONObject
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import kotlin.streams.asSequence

/**
 * Canonical `windows-mcp` + SSH-replacement tool catalog and policy-gated executor.
 * Shares a single [RemotePolicyEngine] across MCP 2025-03-26 and Companion v2 REST/WS.
 */
class RemoteToolExecutor(
    val policyEngine: RemotePolicyEngine,
    private val hooks: RemotePlatformHooks = RemotePlatformHooks(),
) {
    private val systemTools = WindowsMcpSystemTools(policyEngine, hooks)
    val tools: List<RemoteToolDef> = WindowsMcpTools.tier0And1Defs + WindowsMcpSystemTools.tier2Defs
    private val toolsByName: Map<String, RemoteToolDef> = tools.associateBy { it.name }

    fun execute(
        toolName: String,
        args: JSONObject = JSONObject(),
        caller: String = "mcp",
        telegramApproved: Boolean = false,
        localApprovalHook: ((String, RemoteTier, String) -> Boolean)? = hooks.localApprovalHook,
    ): RemoteToolResult {
        val tool = toolsByName[toolName] ?: return RemoteToolResult.failure("unknown_tool: $toolName")
        val decision = policyEngine.evaluate(
            caller = caller,
            tier = tool.tier,
            action = tool.name,
            telegramApproved = telegramApproved,
            localApprovalHook = localApprovalHook,
        )
        if (!decision.allowed) {
            return RemoteToolResult.failure(
                error = "policy_denied: ${decision.reason}",
                data = JSONObject().put("tier", tool.tier.name).put("reason", decision.reason),
            )
        }
        return runCatching {
            dispatchTool(tool.name, args)
        }.getOrElse { ex ->
            RemoteToolResult.failure(ex.message ?: ex::class.java.simpleName)
        }
    }

    private fun dispatchTool(name: String, args: JSONObject): RemoteToolResult = when (name) {
        "State-Tool" -> handleState(args)
        "Screenshot-Tool" -> handleScreenshot(args)
        "Process-List-Tool" -> handleProcessList(args)
        "File-List-Tool" -> handleFileList(args)
        "File-Read-Tool" -> handleFileRead(args)
        "Wait-Tool" -> handleWait(args)
        "Click-Tool" -> handleInput("click", args)
        "Move-Tool" -> handleInput("move", args)
        "Drag-Tool" -> handleInput("drag", args)
        "Scroll-Tool" -> handleInput("scroll", args)
        "Type-Tool" -> handleInput("type", args)
        "Shortcut-Tool" -> handleInput("shortcut", args)
        "Key-Tool" -> handleInput("key", args)
        "App-Tool" -> handleApp(args)
        "Window-Tool" -> handleWindow(args)
        "Clipboard-Tool" -> handleClipboard(args)
        "Notify-Tool" -> handleNotify(args)
        else -> systemTools.execute(name, args)
    }

    private fun handleState(args: JSONObject): RemoteToolResult {
        val includeScreenshot = args.optBoolean("use_vision", false) || args.optBoolean("includeScreenshot", false)
        hooks.uiStateProvider?.invoke(includeScreenshot)?.let { return RemoteToolResult.success(it) }
        val result = JSONObject()
            .put("os", System.getProperty("os.name").orEmpty())
            .put("activeWindow", if (isWindows) queryWindowsActiveWindow() else JSONObject().put("title", "unavailable"))
            .put("uiTreeAvailable", isWindows)
        if (includeScreenshot) {
            val shot = hooks.screenshotProvider?.invoke("png")?.let { RemoteToolResult.success(it) }
                ?: RemoteAwtHelper.captureScreenshot("png")
            if (shot.ok) result.put("screenshot", shot.data)
        }
        return RemoteToolResult.success(result)
    }

    private fun handleScreenshot(args: JSONObject): RemoteToolResult {
        val format = args.optString("format", "png")
        hooks.screenshotProvider?.invoke(format)?.let { return RemoteToolResult.success(it) }
        return RemoteAwtHelper.captureScreenshot(format)
    }

    private fun handleProcessList(args: JSONObject): RemoteToolResult {
        val filter = args.optString("filter", "").trim().lowercase()
        val limit = args.optInt("limit", 100).coerceIn(1, 500)
        val processes = JSONArray()
        ProcessHandle.allProcesses().asSequence().forEach { handle ->
            if (processes.length() >= limit) return@forEach
            val info = handle.info()
            val cmd = info.command().orElse("")
            if (filter.isNotEmpty() && !cmd.lowercase().contains(filter) && !handle.pid().toString().contains(filter)) {
                return@forEach
            }
            processes.put(
                JSONObject()
                    .put("pid", handle.pid())
                    .put("command", cmd)
                    .put("user", info.user().orElse("")),
            )
        }
        return RemoteToolResult.success(JSONObject().put("processes", processes).put("count", processes.length()))
    }

    private fun handleFileList(args: JSONObject): RemoteToolResult {
        val rawPath = args.optString("path", ".")
        val path = policyEngine.resolveAllowedPath(rawPath)
        if (!Files.exists(path)) return RemoteToolResult.failure("path_not_found: $path")
        if (!Files.isDirectory(path)) return RemoteToolResult.failure("not_a_directory: $path")
        val entries = JSONArray()
        Files.list(path).use { stream ->
            stream.limit(500).forEach { entry ->
                entries.put(
                    JSONObject()
                        .put("name", entry.fileName?.toString().orEmpty())
                        .put("path", entry.toString())
                        .put("isDirectory", Files.isDirectory(entry))
                        .put("size", if (Files.isRegularFile(entry)) runCatching { Files.size(entry) }.getOrDefault(0L) else 0L),
                )
            }
        }
        return RemoteToolResult.success(JSONObject().put("path", path.toString()).put("entries", entries))
    }

    private fun handleFileRead(args: JSONObject): RemoteToolResult {
        val rawPath = args.optString("path", "")
        val path = policyEngine.resolveAllowedPath(rawPath)
        if (!Files.exists(path) || !Files.isRegularFile(path)) {
            return RemoteToolResult.failure("file_not_found: $path")
        }
        val maxBytes = args.optInt("max_bytes", 256 * 1024).coerceIn(1, 2 * 1024 * 1024)
        val bytes = Files.readAllBytes(path)
        val offset = args.optInt("offset", 0).coerceIn(0, bytes.size)
        val end = minOf(bytes.size, offset + maxBytes)
        val slice = bytes.copyOfRange(offset, end)
        return RemoteToolResult.success(
            JSONObject()
                .put("path", path.toString())
                .put("size", bytes.size)
                .put("offset", offset)
                .put("truncated", end < bytes.size)
                .put("content", String(slice, StandardCharsets.UTF_8)),
        )
    }

    private fun handleWait(args: JSONObject): RemoteToolResult {
        val ms = if (args.has("duration_ms")) {
            args.optLong("duration_ms", 100L)
        } else {
            (args.optDouble("seconds", 0.1) * 1000.0).toLong()
        }.coerceIn(0L, 30_000L)
        Thread.sleep(ms)
        return RemoteToolResult.success(JSONObject().put("waitedMs", ms))
    }

    private fun handleInput(kind: String, args: JSONObject): RemoteToolResult {
        val payload = JSONObject(args.toString()).put("kind", kind)
        hooks.inputHandler?.invoke(payload)?.let { return RemoteToolResult.success(it) }
        return RemoteAwtHelper.performInput(kind, payload)
    }

    private fun handleApp(args: JSONObject): RemoteToolResult {
        val action = args.optString("action", "list").lowercase()
        hooks.appHandler?.invoke(action, args)?.let { return RemoteToolResult.success(it) }
        if (!isWindows) {
            return if (action == "list") handleProcessList(args) else RemoteToolResult.failure("windows_only_action: $action")
        }
        val name = args.optString("name", "")
        return when (action) {
            "list" -> handleProcessList(args)
            "launch" -> {
                if (name.isBlank()) return RemoteToolResult.failure("missing_app_name")
                val safe = escapePowerShellSingleQuoted(name)
                RemoteToolResult.success(runProcess(listOf("powershell", "-NoProfile", "-Command", "Start-Process '$safe'"), 15))
            }
            "switch" -> {
                if (name.isBlank()) return RemoteToolResult.failure("missing_app_name")
                val safe = escapePowerShellSingleQuoted(name)
                val script = "\$ws = New-Object -ComObject WScript.Shell; \$ws.AppActivate('$safe')"
                RemoteToolResult.success(runProcess(listOf("powershell", "-NoProfile", "-Command", script), 10))
            }
            else -> RemoteToolResult.failure("unsupported_app_action: $action")
        }
    }

    private fun handleWindow(args: JSONObject): RemoteToolResult {
        val action = args.optString("action", "list").lowercase()
        hooks.windowHandler?.invoke(action, args)?.let { return RemoteToolResult.success(it) }
        if (!isWindows) {
            return if (action == "list") {
                RemoteToolResult.success(JSONObject().put("windows", JSONArray()).put("note", "non_windows_fallback"))
            } else {
                RemoteToolResult.failure("windows_only_action: $action")
            }
        }
        val ps = when (action) {
            "list" -> "Get-Process | Where-Object { \$_.MainWindowTitle } | Select-Object Id,ProcessName,MainWindowTitle | ConvertTo-Json -Compress"
            "focus", "minimize", "maximize", "restore", "move", "close" -> {
                val id = args.optString("id", args.optString("title", ""))
                if (id.isBlank()) return RemoteToolResult.failure("missing_window_id")
                "Write-Output 'delegated:$action:${escapePowerShellSingleQuoted(id)}'"
            }
            else -> return RemoteToolResult.failure("unsupported_window_action: $action")
        }
        return RemoteToolResult.success(runProcess(listOf("powershell", "-NoProfile", "-Command", ps), 10))
    }

    private fun handleClipboard(args: JSONObject): RemoteToolResult {
        return when (args.optString("action", "get").lowercase()) {
            "get" -> hooks.clipboardGetter?.invoke()?.let {
                RemoteToolResult.success(JSONObject().put("action", "get").put("text", it))
            } ?: RemoteAwtHelper.getClipboard()
            "set" -> {
                val text = args.optString("text", "")
                val hook = hooks.clipboardSetter
                if (hook != null) {
                    if (hook(text)) RemoteToolResult.success(JSONObject().put("action", "set").put("length", text.length))
                    else RemoteToolResult.failure("clipboard_set_failed")
                } else {
                    RemoteAwtHelper.setClipboard(text)
                }
            }
            else -> RemoteToolResult.failure("unsupported_clipboard_action")
        }
    }

    private fun handleNotify(args: JSONObject): RemoteToolResult {
        val title = args.optString("title", "").trim()
        val body = args.optString("body", "").trim()
        val appLabel = args.optString("appLabel", "FaserF Desktop").trim()
        if (title.isEmpty()) return RemoteToolResult.failure("missing_title")
        hooks.toastNotifier?.let { notifier ->
            val ok = notifier(title, body, appLabel)
            return if (ok) RemoteToolResult.success(JSONObject().put("delivered", true).put("title", title))
            else RemoteToolResult.failure("toast_delivery_failed")
        }
        if (!isWindows) {
            return RemoteToolResult.success(JSONObject().put("delivered", false).put("fallback", "non_windows").put("title", title))
        }
        val xml = """<toast><visual><binding template="ToastGeneric"><text>${escapeXml(title)}</text><text>${escapeXml(body)}</text></binding></visual></toast>"""
        val ps = "[Windows.UI.Notifications.ToastNotificationManager, Windows.UI.Notifications, ContentType = WindowsRuntime] | Out-Null; " +
            "\$doc = New-Object Windows.Data.Xml.Dom.XmlDocument; \$doc.LoadXml('${escapePowerShellSingleQuoted(xml)}'); " +
            "[Windows.UI.Notifications.ToastNotificationManager]::CreateToastNotifier('${escapePowerShellSingleQuoted(appLabel)}').Show([Windows.UI.Notifications.ToastNotification]::new(\$doc))"
        val result = runProcess(listOf("powershell", "-NoProfile", "-Command", ps), 10)
        return RemoteToolResult(ok = result.optInt("exitCode", -1) == 0, data = result)
    }

    private fun queryWindowsActiveWindow(): JSONObject {
        val script = "Get-Process | Where-Object { \$_.MainWindowHandle -ne 0 } | Select-Object -First 1 Id,ProcessName,MainWindowTitle | ConvertTo-Json -Compress"
        return runProcess(listOf("powershell", "-NoProfile", "-Command", script), 8)
    }
}

internal object WindowsMcpTools {
    val tier0And1Defs: List<RemoteToolDef> = listOf(
        RemoteToolDef("State-Tool", "Capture active window, UIA tree summary, and optional screenshot.", RemoteTier.TIER_0_READ,
            jsonSchema(JSONObject().put("use_vision", prop("boolean", "Include base64 screenshot.")))),
        RemoteToolDef("Screenshot-Tool", "Capture primary screen as base64 png/jpeg.", RemoteTier.TIER_0_READ,
            jsonSchema(JSONObject().put("format", prop("string", "Image format.", listOf("png", "jpeg"))))),
        RemoteToolDef("Process-List-Tool", "List running processes with optional filter.", RemoteTier.TIER_0_READ,
            jsonSchema(JSONObject().put("filter", prop("string", "Substring filter.")).put("limit", prop("integer", "Max rows.")))),
        RemoteToolDef("File-List-Tool", "List directory entries inside allowed paths.", RemoteTier.TIER_0_READ,
            jsonSchema(JSONObject().put("path", prop("string", "Directory path.")), listOf("path"))),
        RemoteToolDef("File-Read-Tool", "Read UTF-8 file contents inside allowed paths.", RemoteTier.TIER_0_READ,
            jsonSchema(JSONObject().put("path", prop("string", "File path.")).put("offset", prop("integer", "Byte offset.")).put("max_bytes", prop("integer", "Max bytes.")), listOf("path"))),
        RemoteToolDef("Wait-Tool", "Sleep for a bounded duration (max 30s).", RemoteTier.TIER_0_READ,
            jsonSchema(JSONObject().put("duration_ms", prop("integer", "Delay in ms.")).put("seconds", prop("number", "Delay in seconds.")))),
        RemoteToolDef("Click-Tool", "Click mouse at screen coordinates.", RemoteTier.TIER_1_INTERACTIVE,
            jsonSchema(JSONObject().put("x", prop("integer", "X coord.")).put("y", prop("integer", "Y coord.")).put("button", prop("string", "Mouse button.", listOf("left", "right", "middle"))).put("clicks", prop("integer", "Click count.")), listOf("x", "y"))),
        RemoteToolDef("Move-Tool", "Move mouse cursor to coordinates.", RemoteTier.TIER_1_INTERACTIVE,
            jsonSchema(JSONObject().put("x", prop("integer", "X coord.")).put("y", prop("integer", "Y coord.")), listOf("x", "y"))),
        RemoteToolDef("Drag-Tool", "Drag mouse from (x,y) to (toX,toY).", RemoteTier.TIER_1_INTERACTIVE,
            jsonSchema(JSONObject().put("x", prop("integer", "Start X.")).put("y", prop("integer", "Start Y.")).put("toX", prop("integer", "End X.")).put("toY", prop("integer", "End Y.")), listOf("x", "y", "toX", "toY"))),
        RemoteToolDef("Scroll-Tool", "Scroll vertically by deltaY notches.", RemoteTier.TIER_1_INTERACTIVE,
            jsonSchema(JSONObject().put("deltaY", prop("integer", "Wheel delta.")), listOf("deltaY"))),
        RemoteToolDef("Type-Tool", "Type text string via keyboard events.", RemoteTier.TIER_1_INTERACTIVE,
            jsonSchema(JSONObject().put("text", prop("string", "Text to type.")), listOf("text"))),
        RemoteToolDef("Shortcut-Tool", "Send simultaneous key chord.", RemoteTier.TIER_1_INTERACTIVE,
            jsonSchema(JSONObject().put("keys", JSONObject().put("type", "array").put("items", JSONObject().put("type", "string"))), listOf("keys"))),
        RemoteToolDef("Key-Tool", "Press and release a single named key.", RemoteTier.TIER_1_INTERACTIVE,
            jsonSchema(JSONObject().put("key", prop("string", "Key name.")), listOf("key"))),
        RemoteToolDef("App-Tool", "List, launch, or switch desktop applications.", RemoteTier.TIER_1_INTERACTIVE,
            jsonSchema(JSONObject().put("action", prop("string", "Action.", listOf("list", "launch", "switch"))).put("name", prop("string", "App name/path.")), listOf("action"))),
        RemoteToolDef("Window-Tool", "List, focus, minimize, maximize, restore, move, or close windows.", RemoteTier.TIER_1_INTERACTIVE,
            jsonSchema(JSONObject().put("action", prop("string", "Action.", listOf("list", "focus", "minimize", "maximize", "restore", "move", "close"))).put("id", prop("string", "Window ID or title.")), listOf("action"))),
        RemoteToolDef("Clipboard-Tool", "Read or update system clipboard text.", RemoteTier.TIER_1_INTERACTIVE,
            jsonSchema(JSONObject().put("action", prop("string", "Action.", listOf("get", "set"))).put("text", prop("string", "Clipboard text.")), listOf("action"))),
        RemoteToolDef("Notify-Tool", "Show native Windows Toast notification.", RemoteTier.TIER_1_INTERACTIVE,
            jsonSchema(JSONObject().put("title", prop("string", "Notification title.")).put("body", prop("string", "Notification body.")).put("appLabel", prop("string", "Attribution label.")), listOf("title"))),
    )
}
