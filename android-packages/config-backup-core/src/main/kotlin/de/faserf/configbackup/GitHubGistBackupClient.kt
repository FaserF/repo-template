// SPDX-License-Identifier: MIT
package de.faserf.configbackup

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

data class GistDeviceFlowStart(
    val deviceCode: String,
    val userCode: String,
    val verificationUri: String,
    val expiresInSec: Int,
    val intervalSec: Int,
)

data class GistDeviceFlowPoll(
    val status: String,
    val accessToken: String? = null,
    val userLogin: String? = null,
    val error: String? = null,
)

data class GistDeviceBackupEntry(
    val deviceId: String,
    val platform: String,
    val encrypted: Boolean,
    val updatedAtEpochMs: Long,
    val fileName: String,
    val sha256: String,
)

data class GistUploadResult(
    val gistId: String,
    val htmlUrl: String,
    val fileName: String,
    val encrypted: Boolean,
)

/**
 * Pure-JVM GitHub OAuth Device Flow (`scope=gist`) and shared Secret Gist backup client.
 * Always creates private Gists (`public: false`) with one file per device plus an index file.
 */
class GitHubGistBackupClient(
    private val githubBaseUrl: String = "https://github.com",
    private val apiBaseUrl: String = "https://api.github.com",
    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build(),
) {
    fun startDeviceFlow(
        clientId: String = DEFAULT_GITHUB_CLIENT_ID,
        scope: String = "gist",
    ): Result<GistDeviceFlowStart> = runCatching {
        val form = "client_id=${enc(clientId)}&scope=${enc(scope)}"
        val (code, body) = request(
            method = "POST",
            url = "${githubBaseUrl.trimEnd('/')}/login/device/code",
            headers = mapOf("Accept" to "application/json", "Content-Type" to "application/x-www-form-urlencoded"),
            payload = form,
        )
        require(code in 200..299) { "GitHub device flow start failed (HTTP $code): ${extractError(body)}" }
        val obj = JSONObject(body)
        val deviceCode = obj.optString("device_code")
        val userCode = obj.optString("user_code")
        require(deviceCode.isNotBlank() && userCode.isNotBlank()) { "Incomplete device flow response" }
        GistDeviceFlowStart(
            deviceCode = deviceCode,
            userCode = userCode,
            verificationUri = obj.optString("verification_uri", "https://github.com/login/device"),
            expiresInSec = obj.optInt("expires_in", 900),
            intervalSec = obj.optInt("interval", 5).coerceAtLeast(1),
        )
    }

    fun pollDeviceFlow(
        deviceCode: String,
        clientId: String = DEFAULT_GITHUB_CLIENT_ID,
    ): Result<GistDeviceFlowPoll> = runCatching {
        val form = "client_id=${enc(clientId)}&device_code=${enc(deviceCode.trim())}" +
            "&grant_type=${enc("urn:ietf:params:oauth:grant-type:device_code")}"
        val (_, body) = request(
            method = "POST",
            url = "${githubBaseUrl.trimEnd('/')}/login/oauth/access_token",
            headers = mapOf("Accept" to "application/json", "Content-Type" to "application/x-www-form-urlencoded"),
            payload = form,
        )
        val obj = JSONObject(body)
        val token = obj.optString("access_token")
        if (token.isNotBlank()) {
            val login = fetchAuthenticatedUser(token).getOrDefault("")
            return@runCatching GistDeviceFlowPoll(
                status = "authorized",
                accessToken = token,
                userLogin = login,
            )
        }
        val err = obj.optString("error", "unknown_error")
        GistDeviceFlowPoll(
            status = err,
            error = obj.optString("error_description").ifBlank { null },
        )
    }

    fun fetchAuthenticatedUser(token: String): Result<String> = runCatching {
        val (code, body) = apiRequest("GET", "/user", token)
        require(code in 200..299) { "GitHub /user failed (HTTP $code): ${extractError(body)}" }
        JSONObject(body).optString("login").ifBlank { error("GitHub user login missing") }
    }

    fun discoverBackupGistId(token: String): Result<String?> = runCatching {
        val (code, body) = apiRequest("GET", "/gists?per_page=100", token)
        require(code in 200..299) { "GitHub list gists failed (HTTP $code): ${extractError(body)}" }
        val arr = JSONArray(body)
        for (i in 0 until arr.length()) {
            val gist = arr.optJSONObject(i) ?: continue
            val files = gist.optJSONObject("files")
            val desc = gist.optString("description")
            if (files?.has(INDEX_FILE_NAME) == true || desc.contains(GIST_MARKER)) {
                val id = gist.optString("id")
                if (id.isNotBlank()) return@runCatching id
            }
        }
        null
    }

    fun uploadDeviceBackup(
        token: String,
        deviceId: String,
        platform: ConfigPlatform,
        payloadJson: String,
        encrypted: Boolean,
        contentSha256: String,
        knownGistId: String? = null,
    ): Result<GistUploadResult> = runCatching {
        val safeDev = LauncherConfigCodec.sanitizeDeviceId(deviceId)
        val fileName = "$BACKUP_FILE_PREFIX$safeDev.json"
        var gistId = knownGistId?.trim()?.takeIf { it.isNotBlank() }
            ?: discoverBackupGistId(token).getOrNull()

        var existingIndex = JSONObject()
            .put("schemaVersion", 1)
            .put("devices", JSONObject())
        if (gistId != null) {
            val (code, body) = apiRequest("GET", "/gists/$gistId", token)
            if (code == 404) {
                gistId = null
            } else if (code in 200..299) {
                val rawIndex = extractFileContent(JSONObject(body), INDEX_FILE_NAME, token)
                if (!rawIndex.isNullOrBlank()) {
                    existingIndex = runCatching { JSONObject(rawIndex) }.getOrDefault(existingIndex)
                }
            } else {
                error("Failed reading existing Gist (HTTP $code): ${extractError(body)}")
            }
        }

        val devices = existingIndex.optJSONObject("devices") ?: JSONObject().also {
            existingIndex.put("devices", it)
        }
        devices.put(
            safeDev,
            JSONObject()
                .put("deviceId", safeDev)
                .put("platform", platform.wire)
                .put("encrypted", encrypted)
                .put("updatedAtEpochMs", System.currentTimeMillis())
                .put("fileName", fileName)
                .put("sha256", contentSha256),
        )
        existingIndex.put("schemaVersion", 1)

        val filesPayload = JSONObject()
            .put(fileName, JSONObject().put("content", payloadJson))
            .put(INDEX_FILE_NAME, JSONObject().put("content", existingIndex.toString(2)))

        val reqBody = JSONObject()
            .put("description", GIST_DESCRIPTION)
            .put("files", filesPayload)
        if (gistId == null) {
            // Secret Gist only — never publish client backups publicly.
            reqBody.put("public", false)
        }

        val (method, path) = if (gistId == null) "POST" to "/gists" else "PATCH" to "/gists/$gistId"
        val (code, body) = apiRequest(method, path, token, reqBody.toString())
        require(code in 200..299) { "GitHub Gist upload failed (HTTP $code): ${extractError(body)}" }
        val resObj = JSONObject(body)
        GistUploadResult(
            gistId = resObj.optString("id"),
            htmlUrl = resObj.optString("html_url"),
            fileName = fileName,
            encrypted = encrypted,
        )
    }

    fun listDeviceBackups(
        token: String,
        knownGistId: String? = null,
    ): Result<List<GistDeviceBackupEntry>> = runCatching {
        val gistId = knownGistId?.trim()?.takeIf { it.isNotBlank() }
            ?: discoverBackupGistId(token).getOrNull()
            ?: return@runCatching emptyList()
        val (code, body) = apiRequest("GET", "/gists/$gistId", token)
        if (code == 404) return@runCatching emptyList()
        require(code in 200..299) { "GitHub Gist read failed (HTTP $code): ${extractError(body)}" }
        val gistObj = JSONObject(body)
        val entries = mutableListOf<GistDeviceBackupEntry>()
        val rawIndex = extractFileContent(gistObj, INDEX_FILE_NAME, token)
        if (!rawIndex.isNullOrBlank()) {
            val devices = runCatching { JSONObject(rawIndex).optJSONObject("devices") }.getOrNull()
            if (devices != null) {
                val keys = devices.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val item = devices.optJSONObject(key) ?: continue
                    val fn = item.optString("fileName")
                    if (fn.isBlank()) continue
                    entries.add(
                        GistDeviceBackupEntry(
                            deviceId = item.optString("deviceId", key),
                            platform = item.optString("platform", "unknown"),
                            encrypted = item.optBoolean("encrypted", false),
                            updatedAtEpochMs = item.optLong("updatedAtEpochMs", 0L),
                            fileName = fn,
                            sha256 = item.optString("sha256"),
                        ),
                    )
                }
            }
        }
        if (entries.isEmpty()) {
            val files = gistObj.optJSONObject("files") ?: JSONObject()
            val names = files.keys()
            while (names.hasNext()) {
                val fn = names.next()
                if (!fn.startsWith(BACKUP_FILE_PREFIX) || !fn.endsWith(".json") || fn == INDEX_FILE_NAME) continue
                val dev = fn.removePrefix(BACKUP_FILE_PREFIX).removeSuffix(".json")
                entries.add(GistDeviceBackupEntry(dev, "unknown", false, 0L, fn, ""))
            }
        }
        entries.sortedByDescending { it.updatedAtEpochMs }
    }

    fun downloadDeviceBackup(
        token: String,
        fileName: String,
        knownGistId: String? = null,
    ): Result<String> = runCatching {
        val gistId = knownGistId?.trim()?.takeIf { it.isNotBlank() }
            ?: discoverBackupGistId(token).getOrNull()
            ?: error("No Cevlon backup Gist found")
        val (code, body) = apiRequest("GET", "/gists/$gistId", token)
        require(code in 200..299) { "GitHub Gist fetch failed (HTTP $code): ${extractError(body)}" }
        extractFileContent(JSONObject(body), fileName, token)
            ?: error("Backup file not found in Gist: $fileName")
    }

    private fun extractFileContent(gistObj: JSONObject, fileName: String, token: String): String? {
        val fileObj = gistObj.optJSONObject("files")?.optJSONObject(fileName) ?: return null
        val truncated = fileObj.optBoolean("truncated", false)
        val rawUrl = fileObj.optString("raw_url")
        if (!truncated && fileObj.has("content") && !fileObj.isNull("content")) {
            return fileObj.optString("content")
        }
        if (rawUrl.isNotBlank()) {
            val (code, rawBody) = request("GET", rawUrl, authHeaders(token), null)
            if (code in 200..299) return rawBody
        }
        return fileObj.optString("content").ifBlank { null }
    }

    private fun apiRequest(method: String, path: String, token: String, payload: String? = null): Pair<Int, String> =
        request(method, "${apiBaseUrl.trimEnd('/')}$path", authHeaders(token), payload)

    private fun authHeaders(token: String): Map<String, String> = mapOf(
        "Authorization" to "Bearer $token",
        "Accept" to "application/vnd.github+json",
        "X-GitHub-Api-Version" to "2022-11-28",
        "Content-Type" to "application/json",
    )

    private fun request(
        method: String,
        url: String,
        headers: Map<String, String>,
        payload: String?,
    ): Pair<Int, String> {
        val builder = Request.Builder()
            .url(url)
            .header("User-Agent", "Cevlon-ConfigBackup/2.0")
        headers.forEach { (k, v) -> builder.header(k, v) }
        val contentType = (headers["Content-Type"] ?: "application/json").toMediaType()
        when (method.uppercase()) {
            "GET" -> builder.get()
            "POST" -> builder.post((payload ?: "").toRequestBody(contentType))
            "PATCH" -> builder.patch((payload ?: "").toRequestBody(contentType))
            else -> builder.method(method.uppercase(), payload?.toRequestBody(contentType))
        }
        return http.newCall(builder.build()).execute().use { resp ->
            resp.code to resp.body?.string().orEmpty()
        }
    }

    private fun extractError(body: String): String =
        runCatching { JSONObject(body).optString("message").ifBlank { body.take(160) } }
            .getOrDefault(body.take(160))

    private fun enc(raw: String): String = URLEncoder.encode(raw, Charsets.UTF_8.name())

    companion object {
        const val DEFAULT_GITHUB_CLIENT_ID = "Ov23liE95Rkax0xQLKIe"
        const val GIST_MARKER = "[cevlon-backup-v2]"
        const val GIST_DESCRIPTION = "Cevlon Client-Only Config Backups $GIST_MARKER"
        const val INDEX_FILE_NAME = "cevlon-backup-index.json"
        const val BACKUP_FILE_PREFIX = "cevlon-backup-"
    }
}
