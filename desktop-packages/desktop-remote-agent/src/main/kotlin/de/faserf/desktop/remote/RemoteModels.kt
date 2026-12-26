// SPDX-License-Identifier: MIT
package de.faserf.desktop.remote

import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit

data class RemoteToolDef(
    val name: String,
    val description: String,
    val tier: RemoteTier,
    val inputSchema: JSONObject,
) {
    fun toMcpJson(): JSONObject = JSONObject()
        .put("name", name)
        .put("description", description)
        .put("inputSchema", inputSchema)
        .put("annotations", JSONObject().put("tier", tier.name))
}

data class RemoteToolResult(
    val ok: Boolean,
    val data: JSONObject = JSONObject(),
    val error: String? = null,
) {
    fun toMcpContent(): JSONObject {
        val payload = JSONObject(data.toString()).put("ok", ok)
        if (!error.isNullOrBlank()) payload.put("error", error)
        return JSONObject()
            .put("isError", !ok)
            .put(
                "content",
                JSONArray().put(
                    JSONObject()
                        .put("type", "text")
                        .put("text", payload.toString()),
                ),
            )
    }

    fun toApiJson(): JSONObject {
        val payload = JSONObject(data.toString()).put("ok", ok)
        if (!error.isNullOrBlank()) payload.put("error", error)
        return payload
    }

    companion object {
        fun success(data: JSONObject = JSONObject()): RemoteToolResult = RemoteToolResult(ok = true, data = data)
        fun failure(error: String, data: JSONObject = JSONObject()): RemoteToolResult =
            RemoteToolResult(ok = false, data = data, error = error)
    }
}

/**
 * Optional host callbacks allowing desktop apps (e.g. `desktop-windows-core` consumers)
 * to plug in native WinRT Toast, UIAutomation, screenshot, input, window, and system hooks.
 */
data class RemotePlatformHooks(
    val screenshotProvider: ((format: String) -> JSONObject?)? = null,
    val uiStateProvider: ((includeScreenshot: Boolean) -> JSONObject?)? = null,
    val inputHandler: ((command: JSONObject) -> JSONObject?)? = null,
    val appHandler: ((action: String, args: JSONObject) -> JSONObject?)? = null,
    val windowHandler: ((action: String, args: JSONObject) -> JSONObject?)? = null,
    val clipboardGetter: (() -> String?)? = null,
    val clipboardSetter: ((String) -> Boolean)? = null,
    val toastNotifier: ((title: String, body: String, appLabel: String) -> Boolean)? = null,
    val systemActionHandler: ((action: String, args: JSONObject) -> JSONObject?)? = null,
    val localApprovalHook: ((caller: String, tier: RemoteTier, action: String) -> Boolean)? = null,
)

internal object RemoteRuntime {
    val isWindows: Boolean = System.getProperty("os.name").orEmpty().startsWith("Windows", ignoreCase = true)

    fun jsonSchema(
        properties: JSONObject = JSONObject(),
        required: List<String> = emptyList(),
    ): JSONObject {
        val schema = JSONObject()
            .put("type", "object")
            .put("properties", properties)
            .put("additionalProperties", true)
        if (required.isNotEmpty()) schema.put("required", JSONArray(required))
        return schema
    }

    fun prop(type: String, description: String, enumValues: List<String>? = null): JSONObject {
        val obj = JSONObject().put("type", type).put("description", description)
        if (enumValues != null) obj.put("enum", JSONArray(enumValues))
        return obj
    }

    fun runProcess(
        command: List<String>,
        timeoutSeconds: Int,
        workingDir: java.io.File? = null,
        maxOutputBytes: Int = 256 * 1024,
    ): JSONObject {
        val clampedTimeout = timeoutSeconds.coerceIn(1, 600)
        val builder = ProcessBuilder(command)
        if (workingDir != null && workingDir.isDirectory) builder.directory(workingDir)
        val process = builder.start()
        val stdoutBuf = ByteArrayOutputStream()
        val stderrBuf = ByteArrayOutputStream()
        val outThread = Thread { drainStream(process.inputStream, stdoutBuf, maxOutputBytes) }.apply {
            isDaemon = true
            start()
        }
        val errThread = Thread { drainStream(process.errorStream, stderrBuf, maxOutputBytes) }.apply {
            isDaemon = true
            start()
        }
        val finished = process.waitFor(clampedTimeout.toLong(), TimeUnit.SECONDS)
        if (!finished) {
            process.destroyForcibly()
            process.waitFor(2, TimeUnit.SECONDS)
        }
        outThread.join(1000)
        errThread.join(1000)
        return JSONObject()
            .put("exitCode", if (finished) process.exitValue() else -1)
            .put("stdout", stdoutBuf.toString(StandardCharsets.UTF_8))
            .put("stderr", stderrBuf.toString(StandardCharsets.UTF_8))
            .put("timedOut", !finished)
    }

    private fun drainStream(stream: InputStream, dest: ByteArrayOutputStream, maxBytes: Int) {
        val buffer = ByteArray(4096)
        runCatching {
            stream.use { input ->
                var total = 0
                while (true) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    val allowed = (maxBytes - total).coerceAtLeast(0)
                    if (allowed > 0) {
                        dest.write(buffer, 0, minOf(read, allowed))
                        total += minOf(read, allowed)
                    }
                }
            }
        }
    }

    fun escapeXml(input: String): String = buildString(input.length) {
        for (ch in input) {
            when (ch) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&apos;")
                else -> append(ch)
            }
        }
    }

    fun escapePowerShellSingleQuoted(input: String): String = input.replace("'", "''")
}
