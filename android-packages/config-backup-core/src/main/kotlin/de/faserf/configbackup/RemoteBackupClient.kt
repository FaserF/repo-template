// SPDX-License-Identifier: MIT
package de.faserf.configbackup

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * Shared OkHttp client for the single-latest-per-client 24h server backup API
 * (`/api/v1/launcher/backups`).
 */
class RemoteBackupClient(
    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build(),
) {
    private fun auth(builder: Request.Builder, token: String): Request.Builder {
        if (token.isNotBlank()) builder.header("Authorization", "Bearer $token")
        return builder
    }

    private fun enc(value: String): String = URLEncoder.encode(value, Charsets.UTF_8.name())

    suspend fun uploadLatest(
        baseUrl: String,
        token: String,
        deviceId: String,
        platform: ConfigPlatform,
        appVersion: String,
        payload: ByteArray,
        isZip: Boolean,
        contentSha256: String,
        note: String = "auto-24h",
        auto: Boolean = true,
    ): Result<UploadBackupResult> = withContext(Dispatchers.IO) {
        val base = baseUrl.trimEnd('/')
        if (base.isBlank()) return@withContext Result.failure(IllegalStateException("Server URL not configured"))
        runCatching {
            val safeDev = LauncherConfigCodec.sanitizeDeviceId(deviceId)
            val ext = if (isZip) "zip" else "json"
            val mime = (if (isZip) "application/zip" else "application/json").toMediaType()
            val form = MultipartBody.Builder()
                .setType(MultipartBody.FORM)
                .addFormDataPart("device_id", safeDev)
                .addFormDataPart("platform", platform.wire)
                .addFormDataPart("app_version", appVersion)
                .addFormDataPart("content_sha256", contentSha256)
                .addFormDataPart("note", note.take(200))
                .addFormDataPart("auto", auto.toString())
                .addFormDataPart("archive", "latest.$ext", payload.toRequestBody(mime))
                .build()
            val req = auth(Request.Builder().url("$base/api/v1/launcher/backups").post(form), token).build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("Backup upload HTTP ${resp.code}")
                val obj = JSONObject(resp.body?.string().orEmpty())
                val meta = parseMeta(obj.getJSONObject("backup"))
                UploadBackupResult(
                    ok = obj.optBoolean("ok", true),
                    unchanged = obj.optBoolean("unchanged", false),
                    backup = meta,
                )
            }
        }
    }

    suspend fun fetchLatestMeta(
        baseUrl: String,
        token: String,
        deviceId: String,
    ): Result<RemoteBackupMeta?> = withContext(Dispatchers.IO) {
        val base = baseUrl.trimEnd('/')
        if (base.isBlank()) return@withContext Result.failure(IllegalStateException("Server URL not configured"))
        runCatching {
            val url = "$base/api/v1/launcher/backups/latest/meta?device_id=${enc(LauncherConfigCodec.sanitizeDeviceId(deviceId))}"
            val req = auth(Request.Builder().url(url).get(), token).build()
            http.newCall(req).execute().use { resp ->
                if (resp.code == 404) return@use null
                if (!resp.isSuccessful) error("Backup meta HTTP ${resp.code}")
                parseMeta(JSONObject(resp.body?.string().orEmpty()).getJSONObject("backup"))
            }
        }
    }

    suspend fun downloadLatest(
        baseUrl: String,
        token: String,
        deviceId: String,
    ): Result<ByteArray> = withContext(Dispatchers.IO) {
        val base = baseUrl.trimEnd('/')
        if (base.isBlank()) return@withContext Result.failure(IllegalStateException("Server URL not configured"))
        runCatching {
            val url = "$base/api/v1/launcher/backups/latest?device_id=${enc(LauncherConfigCodec.sanitizeDeviceId(deviceId))}"
            val req = auth(Request.Builder().url(url).get(), token).build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("Backup download HTTP ${resp.code}")
                resp.body?.bytes() ?: error("Empty backup payload")
            }
        }
    }

    suspend fun listDevices(
        baseUrl: String,
        token: String,
    ): Result<List<RemoteBackupMeta>> = withContext(Dispatchers.IO) {
        val base = baseUrl.trimEnd('/')
        if (base.isBlank()) return@withContext Result.failure(IllegalStateException("Server URL not configured"))
        runCatching {
            val req = auth(Request.Builder().url("$base/api/v1/launcher/backups/devices").get(), token).build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("Backup devices HTTP ${resp.code}")
                val arr = JSONObject(resp.body?.string().orEmpty()).optJSONArray("devices")
                    ?: return@use emptyList()
                (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.let(::parseMeta) }
            }
        }
    }

    private fun parseMeta(obj: JSONObject): RemoteBackupMeta = RemoteBackupMeta(
        backupId = obj.optString("backup_id"),
        deviceId = obj.optString("device_id"),
        platform = obj.optString("platform", "android_tv"),
        createdAt = obj.optLong("created_at", 0L),
        lastCheckedAt = obj.optLong("last_checked_at", obj.optLong("created_at", 0L)),
        sizeBytes = obj.optLong("size_bytes", 0L),
        sha256 = obj.optString("sha256"),
        contentSha256 = obj.optString("content_sha256", obj.optString("sha256")),
        format = obj.optString("format", "zip"),
        appVersion = obj.optString("app_version"),
        note = obj.optString("note"),
        auto = obj.optBoolean("auto", false),
    )
}
