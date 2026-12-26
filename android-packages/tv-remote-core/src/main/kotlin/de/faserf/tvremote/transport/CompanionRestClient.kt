// SPDX-License-Identifier: MIT
package de.faserf.tvremote.transport

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.InputStream
import java.net.URLEncoder

/**
 * REST fast-path client matching `TvCompanionServer.kt` `/api/v1/<route>` routes on port `:8765`.
 */
internal class CompanionRestClient(
    private val host: String,
    private val port: Int,
    private val tokenProvider: () -> String,
    private val httpClient: OkHttpClient,
) {
    private fun baseUrl(): String = "http://$host:$port"
    private fun jsonMedia() = "application/json; charset=utf-8".toMediaType()
    private fun octetMedia() = "application/octet-stream".toMediaType()

    private fun Request.Builder.withAuth(): Request.Builder {
        val tok = tokenProvider()
        if (tok.isNotBlank()) header("Authorization", "Bearer $tok")
        return this
    }

    suspend fun pairWithPin(pin: String, deviceName: String): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val payload = JSONObject().put("pin", pin.trim()).put("device_name", deviceName).toString()
            val req = Request.Builder()
                .url("${baseUrl()}/api/v1/pair")
                .post(payload.toRequestBody(jsonMedia()))
                .build()
            httpClient.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                val json = runCatching { JSONObject(raw) }.getOrDefault(JSONObject())
                if (!resp.isSuccessful || !json.optBoolean("ok", false)) {
                    error(json.optString("error").ifBlank { "Pairing failed (HTTP ${resp.code})" })
                }
                json.optString("token").ifBlank { error("Companion returned empty bearer token") }
            }
        }
    }

    suspend fun postJson(path: String, body: JSONObject): Result<JSONObject> = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder()
                .url("${baseUrl()}$path")
                .withAuth()
                .post(body.toString().toRequestBody(jsonMedia()))
                .build()
            httpClient.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                val json = runCatching { JSONObject(raw) }.getOrDefault(JSONObject())
                if (!resp.isSuccessful) error(json.optString("error").ifBlank { "HTTP ${resp.code} on $path" })
                json
            }
        }
    }

    suspend fun getJson(path: String): Result<JSONObject> = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder().url("${baseUrl()}$path").withAuth().get().build()
            httpClient.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                val json = runCatching { JSONObject(raw) }.getOrDefault(JSONObject())
                if (!resp.isSuccessful) error(json.optString("error").ifBlank { "HTTP ${resp.code} on $path" })
                json
            }
        }
    }

    suspend fun getBytes(path: String): Result<ByteArray> = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder().url("${baseUrl()}$path").withAuth().get().build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("HTTP ${resp.code} on $path")
                resp.body?.bytes() ?: ByteArray(0)
            }
        }
    }

    suspend fun deleteJson(path: String): Result<JSONObject> = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder().url("${baseUrl()}$path").withAuth().delete().build()
            httpClient.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                val json = runCatching { JSONObject(raw) }.getOrDefault(JSONObject())
                if (!resp.isSuccessful) error(json.optString("error").ifBlank { "HTTP ${resp.code} on $path" })
                json
            }
        }
    }

    suspend fun uploadStream(
        path: String,
        filename: String,
        bytes: ByteArray,
    ): Result<JSONObject> = withContext(Dispatchers.IO) {
        runCatching {
            val encodedName = URLEncoder.encode(filename, "UTF-8")
            val req = Request.Builder()
                .url("${baseUrl()}$path")
                .withAuth()
                .header("X-Filename", encodedName)
                .post(bytes.toRequestBody(octetMedia()))
                .build()
            httpClient.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                val json = runCatching { JSONObject(raw) }.getOrDefault(JSONObject())
                if (!resp.isSuccessful || !json.optBoolean("ok", true)) {
                    error(json.optString("error").ifBlank { "Upload failed (HTTP ${resp.code})" })
                }
                json
            }
        }
    }

    suspend fun downloadStream(
        remotePath: String,
        onChunk: suspend (ByteArray, Int) -> Unit,
        onProgress: (TransferProgress) -> Unit,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val rel = remotePath.removePrefix("/sdcard/").trimStart('/')
            val enc = URLEncoder.encode(rel, "UTF-8")
            val req = Request.Builder().url("${baseUrl()}/api/v1/files/download?path=$enc").withAuth().get().build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("Download failed (HTTP ${resp.code})")
                val body = resp.body ?: error("Empty download body")
                val total = body.contentLength().coerceAtLeast(0L)
                var transferred = 0L
                val buf = ByteArray(16 * 1024)
                body.byteStream().use { input ->
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        onChunk(buf.copyOf(n), n)
                        transferred += n
                        onProgress(TransferProgress(remotePath, transferred, total, isUpload = false))
                    }
                }
            }
        }
    }

    suspend fun uploadFileStream(
        remotePath: String,
        input: InputStream,
        totalBytes: Long,
        onProgress: (TransferProgress) -> Unit,
    ): Result<Unit> {
        val dir = remotePath.substringBeforeLast("/", "Download").removePrefix("/sdcard/").trimStart('/').ifBlank { "Download" }
        val name = remotePath.substringAfterLast("/").ifBlank { "upload.bin" }
        val encDir = URLEncoder.encode(dir, "UTF-8")
        val encName = URLEncoder.encode(name, "UTF-8")
        onProgress(TransferProgress(remotePath, 0L, totalBytes, isUpload = true))
        val bytes = withContext(Dispatchers.IO) { input.readBytes() }
        return uploadStream("/api/v1/files/upload?path=$encDir&name=$encName", name, bytes).map {
            onProgress(TransferProgress(remotePath, bytes.size.toLong(), totalBytes.coerceAtLeast(bytes.size.toLong()), isUpload = true))
        }
    }

    companion object {
        fun parseVitals(json: JSONObject): TvVitals = TvVitals(
            cpuPercent = json.optDouble("cpu_percent", 0.0).toFloat(),
            ramUsedMb = json.optLong("ram_used_mb", 0L),
            ramTotalMb = json.optLong("ram_total_mb", 0L),
            storageUsedMb = json.optLong("storage_used_mb", 0L),
            storageTotalMb = json.optLong("storage_total_mb", 0L),
            rxBytesPerSec = json.optLong("rx_bps", 0L),
            txBytesPerSec = json.optLong("tx_bps", 0L),
            temperatureC = if (json.has("temp_c") && !json.isNull("temp_c")) json.optDouble("temp_c").toFloat() else null,
            uptimeSeconds = json.optLong("uptime_s", 0L),
        )

        fun parseAppStats(json: JSONObject): List<AppProcessStat> {
            val arr = json.optJSONArray("apps") ?: JSONArray()
            return (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                AppProcessStat(
                    packageName = o.optString("package"),
                    label = o.optString("label"),
                    cpuPercent = o.optDouble("cpu_percent", 0.0).toFloat(),
                    ramMb = o.optDouble("ram_mb", 0.0).toLong(),
                    activeConnections = o.optInt("processes", 0),
                    dataBytes = o.optLong("device_net_bytes", 0L),
                )
            }
        }

        fun parseFiles(basePath: String, json: JSONObject): List<TvFileEntry> {
            val arr = json.optJSONArray("files") ?: JSONArray()
            return (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val rel = o.optString("path").trimStart('/')
                val full = if (rel.startsWith("/")) rel else "/sdcard/$rel"
                TvFileEntry(
                    name = o.optString("name"),
                    path = full,
                    isDirectory = o.optBoolean("dir", false),
                    sizeBytes = o.optLong("size", 0L),
                    lastModifiedMs = o.optLong("modified", 0L),
                )
            }
        }

        fun encodeRelativePath(remotePath: String): String =
            URLEncoder.encode(remotePath.removePrefix("/sdcard/").trimStart('/'), "UTF-8")
    }
}
