package de.faserf.ecosystem.auth

import android.content.Context
import android.content.SharedPreferences
import de.faserf.ecosystem.config.EncryptedPrefsFactory
import de.faserf.ecosystem.http.FaserfHttpPool
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

data class TvQrSession(val token: String, val userCode: String, val approveUrl: String, val expiresInSec: Int)
data class TvQrPollResult(val status: String, val deviceToken: String = "", val userId: String = "", val displayName: String = "")

class MediaHubAuth(
    context: Context,
    private val http: OkHttpClient = FaserfHttpPool.client(connectTimeoutMs = 8_000, readTimeoutMs = 12_000),
    prefsName: String = "faserf_media_auth",
) {
    private val prefs: SharedPreferences = EncryptedPrefsFactory.create(context, prefsName)

    fun getToken(baseUrl: String): String = prefs.getString(key(baseUrl), "").orEmpty()
    fun saveToken(baseUrl: String, token: String) { prefs.edit().putString(key(baseUrl), token.trim()).apply() }
    fun clearToken(baseUrl: String) { prefs.edit().remove(key(baseUrl)).apply() }
    private fun key(url: String): String = "tok_" + url.trim().trimEnd('/').lowercase()

    suspend fun createTvQr(baseUrl: String, deviceName: String): TvQrSession? = withContext(Dispatchers.IO) {
        val base = baseUrl.trim().trimEnd('/')
        if (base.isBlank()) return@withContext null
        val body = JSONObject().put("device_name", deviceName).toString().toRequestBody("application/json".toMediaType())
        runCatching {
            http.newCall(Request.Builder().url("$base/api/v1/auth/tv-qr/create").post(body).build()).execute().use { r ->
                if (!r.isSuccessful) return@use null
                val o = JSONObject(r.body?.string().orEmpty())
                val tok = o.optString("token").ifBlank { o.optString("code") }
                if (tok.isBlank()) return@use null
                val userCode = o.optString("user_code").ifBlank { tok.take(6).uppercase() }
                TvQrSession(tok, userCode, o.optString("approve_url").ifBlank { "$base/?qr=$userCode" }, o.optInt("expires_in", 300))
            }
        }.getOrNull()
    }

    suspend fun pollTvQr(baseUrl: String, token: String): TvQrPollResult = withContext(Dispatchers.IO) {
        val base = baseUrl.trim().trimEnd('/')
        if (base.isBlank() || token.isBlank()) return@withContext TvQrPollResult("error")
        val q = URLEncoder.encode(token, "UTF-8")
        runCatching {
            http.newCall(Request.Builder().url("$base/api/v1/auth/tv-qr/poll?token=$q").get().build()).execute().use { r ->
                if (!r.isSuccessful) return@use TvQrPollResult("error")
                val o = JSONObject(r.body?.string().orEmpty())
                val status = o.optString("status", "pending")
                val devTok = o.optString("device_token").ifBlank { o.optString("token") }
                if (status == "approved" && devTok.isNotBlank()) saveToken(base, devTok)
                TvQrPollResult(status, devTok, o.optString("user_id"), o.optString("display_name"))
            }
        }.getOrDefault(TvQrPollResult("error"))
    }

    fun buildNativeHandoffUrl(baseUrl: String, token: String, nextPath: String = "/"): String {
        val base = baseUrl.trim().trimEnd('/')
        return "$base/api/v1/auth/native-handoff?token=${URLEncoder.encode(token, "UTF-8")}&next=${URLEncoder.encode(nextPath, "UTF-8")}"
    }
}
