// SPDX-License-Identifier: MIT
package de.faserf.desktop.windows

import de.faserf.desktop.windows.WindowsFfm.bind
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.lang.foreign.Arena
import java.lang.foreign.FunctionDescriptor
import java.lang.foreign.ValueLayout.ADDRESS
import java.lang.foreign.ValueLayout.JAVA_INT
import java.util.Base64
import java.util.concurrent.TimeUnit

/** Host accessibility settings exposed to the desktop UI. */
data class SystemAccessibility(
    val reducedMotion: Boolean = false,
    val screenReader: Boolean = false,
    val textScale: Float = 1f,
)

/**
 * Pure JDK 25 FFM reader for Windows accessibility settings (`SystemParametersInfoW` + `TextScaleFactor`).
 * Returns neutral defaults off Windows.
 */
object WindowsAccessibility {
    const val DEFAULT_MAX_NODES = 180
    private const val MAX_ALLOWED_NODES = 500
    private const val UI_TREE_TIMEOUT_SECONDS = 5L
    private const val MAX_STDOUT_BYTES = 512 * 1024
    private const val SPI_GETSCREENREADER = 0x0046
    private const val SPI_GETCLIENTAREAANIMATION = 0x1042
    private const val ACCESSIBILITY_KEY = "Software\\Microsoft\\Accessibility"

    private val user32 by lazy { WindowsFfm.loadLibraryOrNull("user32") }
    private val systemParametersInfoW by lazy {
        user32?.bind(
            "SystemParametersInfoW",
            FunctionDescriptor.of(JAVA_INT, JAVA_INT, JAVA_INT, ADDRESS, JAVA_INT),
        )
    }

    fun read(): SystemAccessibility {
        if (!WindowsFfm.isWindowsOs()) return SystemAccessibility()
        val animationsEnabled = flag(SPI_GETCLIENTAREAANIMATION, default = true)
        val screenReader = flag(SPI_GETSCREENREADER, default = false)
        val scale = (WindowsRegistry.dword(WindowsRegistry.Root.CURRENT_USER, ACCESSIBILITY_KEY, "TextScaleFactor") ?: 100L) / 100f
        return SystemAccessibility(
            reducedMotion = !animationsEnabled,
            screenReader = screenReader,
            textScale = scale.coerceIn(0.75f, 2.5f),
        )
    }

    /** Returns an empty, schema-valid UIA tree JSON payload. */
    fun emptyUiTreeJson(): String = """{"window_title":"","elements":[]}"""

    /**
     * Captures the active window's Windows UI Automation tree as compact JSON:
     * `{"window_title":"...","elements":[{"name","control_type","automation_id","rect":{"x","y","w","h"},"is_enabled","is_offscreen"}]}`.
     * Safely returns [emptyUiTreeJson] on non-Windows JVMs, timeouts, or malformed output.
     */
    fun captureUiTreeJson(maxNodes: Int = DEFAULT_MAX_NODES): String {
        if (!WindowsFfm.isWindowsOs()) return emptyUiTreeJson()
        val script = buildUiTreeScript(maxNodes)
        val encoded = Base64.getEncoder().encodeToString(script.toByteArray(Charsets.UTF_16LE))
        return runCatching {
            val proc = ProcessBuilder(
                "powershell.exe",
                "-NoProfile",
                "-NonInteractive",
                "-WindowStyle",
                "Hidden",
                "-EncodedCommand",
                encoded,
            ).redirectError(ProcessBuilder.Redirect.DISCARD).start()
            val out = ByteArrayOutputStream()
            val reader = Thread {
                runCatching {
                    val buf = ByteArray(8192)
                    val stream = proc.inputStream
                    while (out.size() < MAX_STDOUT_BYTES) {
                        val read = stream.read(buf, 0, minOf(buf.size, MAX_STDOUT_BYTES - out.size()))
                        if (read <= 0) break
                        out.write(buf, 0, read)
                    }
                }
            }.apply {
                isDaemon = true
                start()
            }
            val finished = proc.waitFor(UI_TREE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            if (!finished) {
                proc.destroyForcibly()
                return@runCatching emptyUiTreeJson()
            }
            reader.join(500L)
            if (proc.exitValue() != 0) return@runCatching emptyUiTreeJson()
            sanitizeUiTreeJson(String(out.toByteArray(), Charsets.UTF_8))
        }.getOrElse { emptyUiTreeJson() }
    }

    internal fun buildUiTreeScript(maxNodes: Int = DEFAULT_MAX_NODES): String {
        val limit = maxNodes.coerceIn(1, MAX_ALLOWED_NODES)
        val d = '$'
        return """
            ${d}ErrorActionPreference = 'Stop'
            [Console]::OutputEncoding = [System.Text.Encoding]::UTF8
            Add-Type -AssemblyName UIAutomationClient
            Add-Type -AssemblyName UIAutomationTypes
            ${d}root = [System.Windows.Automation.AutomationElement]::RootElement
            ${d}walker = [System.Windows.Automation.TreeWalker]::ControlViewWalker
            ${d}curWin = [System.Windows.Automation.AutomationElement]::FocusedElement
            if (${d}null -eq ${d}curWin) { '{"window_title":"","elements":[]}'; exit 0 }
            while (${d}null -ne ${d}curWin -and ${d}curWin -ne ${d}root) {
                ${d}parent = ${d}null
                try { ${d}parent = ${d}walker.GetParent(${d}curWin) } catch { break }
                if (${d}null -eq ${d}parent -or ${d}parent -eq ${d}root) { break }
                ${d}curWin = ${d}parent
            }
            if (${d}null -eq ${d}curWin -or ${d}curWin -eq ${d}root) { '{"window_title":"","elements":[]}'; exit 0 }
            ${d}winTitle = ''
            try { ${d}winTitle = [string]${d}curWin.Current.Name } catch { ${d}winTitle = '' }
            ${d}queue = New-Object 'System.Collections.Generic.Queue[object]'
            ${d}queue.Enqueue(${d}curWin)
            ${d}elements = New-Object 'System.Collections.Generic.List[object]'
            while (${d}queue.Count -gt 0 -and ${d}elements.Count -lt $limit) {
                ${d}el = ${d}queue.Dequeue()
                try {
                    ${d}r = ${d}el.Current.BoundingRectangle
                    ${d}rx = if (${d}r.IsEmpty -or [double]::IsNaN(${d}r.X) -or [double]::IsInfinity(${d}r.X)) { 0 } else { [int][Math]::Round(${d}r.X) }
                    ${d}ry = if (${d}r.IsEmpty -or [double]::IsNaN(${d}r.Y) -or [double]::IsInfinity(${d}r.Y)) { 0 } else { [int][Math]::Round(${d}r.Y) }
                    ${d}rw = if (${d}r.IsEmpty -or [double]::IsNaN(${d}r.Width) -or [double]::IsInfinity(${d}r.Width)) { 0 } else { [int][Math]::Round(${d}r.Width) }
                    ${d}rh = if (${d}r.IsEmpty -or [double]::IsNaN(${d}r.Height) -or [double]::IsInfinity(${d}r.Height)) { 0 } else { [int][Math]::Round(${d}r.Height) }
                    ${d}ct = [string]${d}el.Current.ControlType.ProgrammaticName -replace '^ControlType\.', ''
                    ${d}elements.Add([PSCustomObject]@{
                        name = [string]${d}el.Current.Name
                        control_type = ${d}ct
                        automation_id = [string]${d}el.Current.AutomationId
                        rect = [PSCustomObject]@{ x = ${d}rx; y = ${d}ry; w = ${d}rw; h = ${d}rh }
                        is_enabled = [bool]${d}el.Current.IsEnabled
                        is_offscreen = [bool]${d}el.Current.IsOffscreen
                    })
                } catch { }
                try {
                    ${d}child = ${d}walker.GetFirstChild(${d}el)
                    while (${d}null -ne ${d}child -and (${d}elements.Count + ${d}queue.Count) -lt ($limit * 2)) {
                        ${d}queue.Enqueue(${d}child)
                        ${d}child = ${d}walker.GetNextSibling(${d}child)
                    }
                } catch { }
            }
            [PSCustomObject]@{ window_title = ${d}winTitle; elements = @(${d}elements) } | ConvertTo-Json -Depth 4 -Compress
        """.trimIndent()
    }

    internal fun sanitizeUiTreeJson(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return emptyUiTreeJson()
        return runCatching {
            val obj = JSONObject(trimmed)
            val title = obj.optString("window_title", "")
            val elems = obj.optJSONArray("elements") ?: JSONArray()
            JSONObject()
                .put("window_title", title)
                .put("elements", elems)
                .toString()
        }.getOrElse { emptyUiTreeJson() }
    }

    private fun flag(action: Int, default: Boolean): Boolean {
        val fn = systemParametersInfoW ?: return default
        return runCatching {
            Arena.ofConfined().use { arena ->
                val value = arena.allocate(JAVA_INT)
                val ok = (fn.invokeExact(action, 0, value, 0) as Int) != 0
                if (ok) value.get(JAVA_INT, 0L) != 0 else default
            }
        }.getOrDefault(default)
    }
}
