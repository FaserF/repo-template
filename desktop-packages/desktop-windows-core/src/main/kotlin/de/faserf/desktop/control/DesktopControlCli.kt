// SPDX-License-Identifier: MIT
package de.faserf.desktop.control

import de.faserf.desktop.windows.WindowsFfm
import de.faserf.desktop.windows.WindowsFfm.bind
import org.json.JSONObject
import java.io.FileOutputStream
import java.io.PrintStream
import java.lang.foreign.FunctionDescriptor
import java.lang.foreign.ValueLayout.JAVA_INT
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration

/**
 * Generic CLI client for `app ctl <cmd> [json]` talking to [DesktopControlServer].
 * Uses pure JDK 25 FFM `Kernel32.AttachConsole(-1)` (`ATTACH_PARENT_PROCESS`) on Windows GUI subsystems.
 */
object DesktopControlCli {
    private const val ATTACH_PARENT_PROCESS = -1

    private val kernel32 by lazy { WindowsFfm.loadLibraryOrNull("kernel32") }
    private val attachConsole by lazy {
        kernel32?.bind("AttachConsole", FunctionDescriptor.of(JAVA_INT, JAVA_INT))
    }

    fun attachParentConsoleIfNeeded() {
        if (!WindowsFfm.isWindowsOs() || System.console() != null) return
        val fn = attachConsole ?: return
        runCatching {
            if ((fn.invokeExact(ATTACH_PARENT_PROCESS) as Int) != 0) {
                val out = PrintStream(FileOutputStream("CONOUT$"), true, StandardCharsets.UTF_8)
                System.setOut(out)
                System.setErr(out)
            }
        }
    }

    fun execute(
        command: String,
        dataDir: Path,
        argsJson: String? = null,
        timeout: Duration = Duration.ofSeconds(15),
    ): Int {
        attachParentConsoleIfNeeded()
        val controlFile = dataDir.resolve(DesktopControlServer.CONTROL_FILE_NAME)
        if (!Files.isRegularFile(controlFile)) {
            System.err.println(errorJson("not_running", "Control descriptor not found at $controlFile. Start with --control-api."))
            return 1
        }
        val descriptor = try {
            JSONObject(Files.readString(controlFile, StandardCharsets.UTF_8))
        } catch (e: Exception) {
            System.err.println(errorJson("bad_descriptor", e.message ?: "invalid control.json"))
            return 1
        }
        val port = descriptor.optInt("port", -1)
        val token = descriptor.optString("token", "")
        if (port !in 1..65535 || token.isBlank()) {
            System.err.println(errorJson("bad_descriptor", "Invalid port/token"))
            return 1
        }
        val argsObj = if (argsJson.isNullOrBlank()) {
            JSONObject()
        } else {
            try {
                JSONObject(argsJson)
            } catch (e: Exception) {
                System.err.println(errorJson("bad_args", "Invalid JSON args: ${e.message}"))
                return 1
            }
        }
        val body = JSONObject().put("id", "ctl-1").put("cmd", command).put("args", argsObj).toString()
        val client = HttpClient.newBuilder().connectTimeout(timeout).build()
        val request = HttpRequest.newBuilder()
            .uri(URI.create("http://${DesktopControlServer.LOOPBACK_HOST}:$port/control"))
            .timeout(timeout)
            .header("Content-Type", "application/json; charset=utf-8")
            .header("Authorization", "Bearer $token")
            .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
            .build()
        return try {
            val response = client.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8))
            println(response.body())
            val ok = runCatching { JSONObject(response.body()).optBoolean("ok", false) }.getOrDefault(false)
            if (response.statusCode() in 200..299 && ok) 0 else 1
        } catch (e: Exception) {
            System.err.println(errorJson("transport_error", e.message ?: "request failed"))
            1
        }
    }

    private fun errorJson(code: String, message: String): String =
        JSONObject()
            .put("id", "ctl-1")
            .put("ok", false)
            .put("error", JSONObject().put("code", code).put("message", message))
            .toString()
}
