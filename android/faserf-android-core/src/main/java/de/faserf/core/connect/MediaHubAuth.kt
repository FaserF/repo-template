package de.faserf.core.connect

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

data class TvQrSession(
    val code: String,
    val approveUrl: String,
    val expiresInSec: Int,
)

data class TvQrPollResult(
    val status: String,
    val token: String = "",
    val userId: String = "",
    val role: String = "",
)

/**
 * Encrypted token store + TV-QR pairing client (`/api/v1/auth/tv-qr/{create,poll}`).
 */
class MediaHubAuth(
    context: Context,
    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .build(),
    prefsName: String = "faserf_media_auth",
) {
    private val prefs: SharedPreferences = createEncryptedPrefs(context.applicationContext, prefsName)

    private fun createEncryptedPrefs(ctx: Context, name: String): SharedPreferences = runCatching {
        val masterKey = MasterKey.Builder(ctx)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        EncryptedSharedPreferences.create(
            ctx,
            name,
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
    }.getOrElse {
        ctx.getSharedPreferences("${name}_fallback", Context.MODE_PRIVATE)
    }

    fun getToken(baseUrl: String): String =
        prefs.getString(tokenKey(baseUrl), "").orEmpty()

    fun saveToken(baseUrl: String, token: String) {
        prefs.edit().putString(tokenKey(baseUrl), token.trim()).apply()
    }

    fun clearToken(baseUrl: String) {
        prefs.edit().remove(tokenKey(baseUrl)).apply()
    }

    private fun tokenKey(baseUrl: String): String =
        "tok_" + baseUrl.trim().trimEnd('/').lowercase()

    suspend fun createTvQr(baseUrl: String, deviceName: String): TvQrSession? = withContext(Dispatchers.IO) {
        val base = baseUrl.trim().trimEnd('/')
        if (base.isBlank()) return@withContext null
        val body = JSONObject()
            .put("device_name", deviceName)
            .toString()
            .toRequestBody("application/json".toMediaType())
        val req = Request.Builder().url("$base/api/v1/auth/tv-qr/create").post(body).build()
        runCatching {
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val o = JSONObject(resp.body?.string().orEmpty())
                val code = o.optString("code").ifBlank { o.optString("id") }
                if (code.isBlank()) return@use null
                TvQrSession(
                    code = code,
                    approveUrl = o.optString("approve_url").ifBlank { "$base/?qr=$code" },
                    expiresInSec = o.optInt("expires_in", 300),
                )
            }
        }.getOrNull()
    }

    suspend fun pollTvQr(baseUrl: String, code: String): TvQrPollResult = withContext(Dispatchers.IO) {
        val base = baseUrl.trim().trimEnd('/')
        if (base.isBlank() || code.isBlank()) return@withContext TvQrPollResult("error")
        val encoded = URLEncoder.encode(code, "UTF-8")
        val req = Request.Builder().url("$base/api/v1/auth/tv-qr/poll?code=$encoded").get().build()
        runCatching {
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use TvQrPollResult("error")
                val o = JSONObject(resp.body?.string().orEmpty())
                val status = o.optString("status", if (o.optBoolean("approved")) "approved" else "pending")
                val token = o.optString("device_token").ifBlank { o.optString("token") }
                if (status == "approved" && token.isNotBlank()) {
                    saveToken(base, token)
                }
                TvQrPollResult(
                    status = status,
                    token = token,
                    userId = o.optString("user_id"),
                    role = o.optString("role"),
                )
            }
        }.getOrDefault(TvQrPollResult("error"))
    }

    fun buildNativeHandoffUrl(baseUrl: String, token: String, nextPath: String = "/"): String {
        val base = baseUrl.trim().trimEnd('/')
        val encodedTok = URLEncoder.encode(token, "UTF-8")
        val encodedNext = URLEncoder.encode(nextPath, "UTF-8")
        return "$base/api/v1/auth/native-handoff?token=$encodedTok&next=$encodedNext"
    }
}
