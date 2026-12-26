// SPDX-License-Identifier: MIT
package de.faserf.remotecontrol

import de.faserf.network.FaserfHttpPool
import de.faserf.network.optFirstNonBlank
import de.faserf.network.optStringOrNull
import de.faserf.network.toObjectList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.atomic.AtomicReference

/**
 * Thread-safe pure-JVM OkHttp client for Smart Home Launcher Companion v2 endpoints.
 * Usable from both Android (`smarthome-launcher` app/features) and Desktop JVM apps.
 */
class RemoteDeviceClient(
    val endpoint: RemoteDeviceEndpoint,
    private val httpClient: OkHttpClient = FaserfHttpPool.client(
        connectTimeoutMs = 5_000L,
        readTimeoutMs = 15_000L,
        writeTimeoutMs = 10_000L,
    ),
) {
    private val tokenRef = AtomicReference(endpoint.bearerToken.trim())

    fun currentToken(): String = tokenRef.get()

    fun updateToken(token: String) {
        tokenRef.set(token.trim())
    }

    /** Builds the WebSocket endpoint URL (`ws://` or `wss://` + `/ws/remote`). */
    fun wsRemoteUrl(includeTokenQuery: Boolean = false): String =
        endpoint.wsRemoteUrl(token = currentToken(), includeTokenQuery = includeTokenQuery)

    /** Builds the Companion MCP HTTP endpoint URL (`http://` or `https://` + `:<mcpPort>/mcp`). */
    fun mcpUrl(): String = endpoint.mcpUrl()

    suspend fun fetchInfo(): Result<RemoteDeviceInfo> =
        executeJson(buildGet("/api/v1/info", authenticated = false)).mapCatching(RemoteDeviceInfo::fromJson)

    suspend fun pair(pin: String): Result<String> {
        val body = JSONObject().put("pin", pin.trim())
        return executeJson(buildPost("/api/v1/pair", body, authenticated = false)).mapCatching { json ->
            val token = json.optStringOrNull("token")
                ?: throw RemoteError.BadResponse(200, "Pair response missing token", json.toString())
            updateToken(token)
            token
        }
    }

    suspend fun fetchVitals(): Result<RemoteVitals> =
        executeJson(buildGet("/api/v1/vitals")).mapCatching(RemoteVitals::fromJson)

    suspend fun fetchScreenshotJpeg(telegramApproved: Boolean = true): Result<ByteArray> =
        withContext(Dispatchers.IO) {
            val url = urlBuilder("/api/v1/remote/frame").apply {
                if (telegramApproved) addQueryParameter("approved", "1")
            }.build()
            executeBytes(requestBuilder(url, authenticated = true).get().build())
        }

    suspend fun sendInput(
        event: RemoteInputEvent,
        telegramApproved: Boolean = false,
    ): Result<RemoteActionResult> {
        val body = JSONObject()
            .put("action", event.action)
            .put("params", event.toParams())
            .put("telegram_approved", telegramApproved)
        return executeJson(buildPost("/api/v1/remote/input", body)).mapCatching {
            RemoteActionResult.fromJson(it, fallbackAction = event.action)
        }
    }

    suspend fun listWindows(): Result<List<RemoteWindowInfo>> =
        executeJson(buildGet("/api/v1/windows")).mapCatching { json ->
            json.optJSONArray("windows").toObjectList().map(RemoteWindowInfo::fromJson)
        }

    suspend fun windowAction(
        action: String,
        handleOrTitle: String,
        x: Int? = null,
        y: Int? = null,
        width: Int? = null,
        height: Int? = null,
        telegramApproved: Boolean = false,
    ): Result<RemoteActionResult> {
        val body = JSONObject().apply {
            put("action", action)
            put("target", handleOrTitle)
            put("telegram_approved", telegramApproved)
            x?.let { put("x", it) }
            y?.let { put("y", it) }
            width?.let { put("width", it) }
            height?.let { put("height", it) }
        }
        return executeJson(buildPost("/api/v1/windows/action", body)).mapCatching {
            RemoteActionResult.fromJson(it, fallbackAction = action)
        }
    }

    suspend fun listProcesses(): Result<List<RemoteProcessInfo>> =
        executeJson(buildGet("/api/v1/processes")).mapCatching { json ->
            json.optJSONArray("processes").toObjectList().map(RemoteProcessInfo::fromJson)
        }

    suspend fun killProcess(
        pid: Int,
        force: Boolean = false,
        telegramApproved: Boolean = false,
    ): Result<RemoteActionResult> {
        val body = JSONObject()
            .put("pid", pid)
            .put("force", force)
            .put("telegram_approved", telegramApproved)
        return executeJson(buildPost("/api/v1/processes/kill", body)).mapCatching {
            RemoteActionResult.fromJson(it, fallbackAction = "kill_process")
        }
    }

    suspend fun listFiles(path: String = "."): Result<List<RemoteFileEntry>> {
        val url = urlBuilder("/api/v1/files").addQueryParameter("path", path).build()
        return executeJson(requestBuilder(url, authenticated = true).get().build()).mapCatching { json ->
            val arr = json.optJSONArray("entries") ?: json.optJSONArray("files")
            arr.toObjectList().map(RemoteFileEntry::fromJson)
        }
    }

    suspend fun readFile(path: String): Result<String> {
        val url = urlBuilder("/api/v1/files/read").addQueryParameter("path", path).build()
        return executeJson(requestBuilder(url, authenticated = true).get().build()).mapCatching { json ->
            if (json.has("content") && !json.isNull("content")) json.optString("content", "")
            else throw RemoteError.BadResponse(200, "File response missing content", json.toString())
        }
    }

    suspend fun writeFile(
        path: String,
        content: String,
        overwrite: Boolean = true,
        telegramApproved: Boolean = false,
    ): Result<RemoteActionResult> {
        val body = JSONObject()
            .put("path", path)
            .put("content", content)
            .put("overwrite", overwrite)
            .put("telegram_approved", telegramApproved)
        return executeJson(buildPost("/api/v1/files/write", body)).mapCatching {
            RemoteActionResult.fromJson(it, fallbackAction = "write_file")
        }
    }

    suspend fun deleteFile(
        path: String,
        telegramApproved: Boolean = false,
    ): Result<RemoteActionResult> {
        val url = urlBuilder("/api/v1/files")
            .addQueryParameter("path", path)
            .addQueryParameter("telegram_approved", telegramApproved.toString())
            .build()
        return executeJson(requestBuilder(url, authenticated = true).delete().build()).mapCatching {
            RemoteActionResult.fromJson(it, fallbackAction = "delete_file")
        }
    }

    suspend fun runShell(
        command: String,
        shell: String = "powershell",
        timeoutSeconds: Int = 30,
        telegramApproved: Boolean = false,
    ): Result<RemoteShellResult> {
        val body = JSONObject()
            .put("command", command)
            .put("shell", shell)
            .put("timeout_seconds", timeoutSeconds.coerceAtLeast(1))
            .put("telegram_approved", telegramApproved)
        return executeJson(buildPost("/api/v1/shell/exec", body)).mapCatching {
            RemoteShellResult.fromJson(it, fallbackCommand = command, fallbackShell = shell)
        }
    }

    suspend fun getClipboard(): Result<String> =
        executeJson(buildGet("/api/v1/clipboard")).mapCatching { it.optString("text", "") }

    suspend fun setClipboard(
        text: String,
        telegramApproved: Boolean = false,
    ): Result<RemoteActionResult> {
        val body = JSONObject().put("text", text).put("telegram_approved", telegramApproved)
        return executeJson(buildPost("/api/v1/clipboard", body)).mapCatching {
            RemoteActionResult.fromJson(it, fallbackAction = "set_clipboard")
        }
    }

    suspend fun sendNotification(title: String, message: String): Result<RemoteActionResult> {
        val body = JSONObject().put("title", title).put("message", message)
        return executeJson(buildPost("/api/v1/notify", body)).mapCatching {
            RemoteActionResult.fromJson(it, fallbackAction = "notify")
        }
    }

    suspend fun systemAction(
        action: String,
        params: JSONObject = JSONObject(),
        telegramApproved: Boolean = false,
    ): Result<RemoteActionResult> {
        val safeAction = action.trim().trim('/')
        val url = urlBuilder("/api/v1/system").addPathSegment(safeAction).build()
        val payload = JSONObject(params.toString()).put("telegram_approved", telegramApproved)
        val req = requestBuilder(url, authenticated = true)
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()
        return executeJson(req).mapCatching {
            RemoteActionResult.fromJson(it, fallbackAction = safeAction)
        }
    }

    suspend fun fetchPolicy(): Result<RemotePolicySnapshot> =
        executeJson(buildGet("/api/v1/policy")).mapCatching(RemotePolicySnapshot::fromJson)

    suspend fun updatePolicy(patch: JSONObject): Result<RemotePolicySnapshot> =
        executeJson(buildPost("/api/v1/policy", patch)).mapCatching(RemotePolicySnapshot::fromJson)

    suspend fun fetchAuditLog(limit: Int = 100): Result<List<RemoteAuditEntry>> {
        val url = urlBuilder("/api/v1/audit")
            .addQueryParameter("limit", limit.coerceAtLeast(1).toString())
            .build()
        return executeJson(requestBuilder(url, authenticated = true).get().build()).mapCatching { json ->
            val arr = json.optJSONArray("entries") ?: json.optJSONArray("audit")
            arr.toObjectList().map(RemoteAuditEntry::fromJson)
        }
    }

    suspend fun launchApp(
        target: String,
        telegramApproved: Boolean = false,
    ): Result<RemoteActionResult> {
        val body = JSONObject().put("target", target).put("telegram_approved", telegramApproved)
        return executeJson(buildPost("/api/v1/apps/launch", body)).mapCatching {
            RemoteActionResult.fromJson(it, fallbackAction = "launch_app")
        }
    }

    suspend fun listApps(): Result<List<String>> =
        executeJson(buildGet("/api/v1/apps")).mapCatching { parseAppList(it.optJSONArray("apps")) }

    private fun parseAppList(array: JSONArray?): List<String> {
        if (array == null) return emptyList()
        return (0 until array.length()).mapNotNull { idx ->
            when (val item = array.opt(idx)) {
                is String -> item.trim().ifEmpty { null }
                is JSONObject -> item.optFirstNonBlank("id", "name", "title", "target").ifEmpty { null }
                else -> null
            }
        }
    }

    private fun urlBuilder(path: String): HttpUrl.Builder =
        (endpoint.baseHttpUrl() + path).toHttpUrl().newBuilder()

    private fun requestBuilder(url: HttpUrl, authenticated: Boolean): Request.Builder {
        val builder = Request.Builder().url(url).header("Accept", "application/json")
        if (authenticated) {
            val token = currentToken()
            if (token.isNotEmpty()) builder.header("Authorization", "Bearer $token")
        }
        return builder
    }

    private fun buildGet(path: String, authenticated: Boolean = true): Request =
        requestBuilder(urlBuilder(path).build(), authenticated).get().build()

    private fun buildPost(path: String, body: JSONObject, authenticated: Boolean = true): Request =
        requestBuilder(urlBuilder(path).build(), authenticated)
            .post(body.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()

    private suspend fun executeJson(request: Request): Result<JSONObject> =
        executeBytes(request).mapCatching { bytes ->
            val raw = bytes.toString(Charsets.UTF_8)
            if (raw.isBlank()) {
                JSONObject()
            } else {
                try {
                    JSONObject(raw)
                } catch (err: Exception) {
                    throw RemoteError.BadResponse(200, "Invalid JSON response: ${err.message}", raw)
                }
            }
        }

    private suspend fun executeBytes(request: Request): Result<ByteArray> =
        withContext(Dispatchers.IO) {
            try {
                httpClient.newCall(request).execute().use { response ->
                    val bytes = response.body?.bytes() ?: ByteArray(0)
                    if (response.isSuccessful) {
                        Result.success(bytes)
                    } else {
                        Result.failure(parseRemoteErrorResponse(response.code, bytes.toString(Charsets.UTF_8)))
                    }
                }
            } catch (err: IOException) {
                Result.failure(RemoteError.NetworkError(err.message ?: "Network I/O failure", err))
            } catch (err: RemoteError) {
                Result.failure(err)
            }
        }

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}
