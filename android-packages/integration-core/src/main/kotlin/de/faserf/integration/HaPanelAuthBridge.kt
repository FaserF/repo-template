// SPDX-License-Identifier: MIT
package de.faserf.integration

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Lightweight Home Assistant REST & Custom Panel auth bridge.
 * Reuses the user's configured HA base URL and bearer token without storing credentials.
 */
class HaPanelAuthBridge(
    private val haBaseUrlProvider: () -> String,
    private val haTokenProvider: () -> String,
    private val client: OkHttpClient = defaultClient,
) {
    fun isReady(): Boolean {
        val url = normalizedBaseUrl()
        return url.isNotEmpty() && haTokenProvider().trim().isNotEmpty()
    }

    fun normalizedBaseUrl(): String =
        haBaseUrlProvider().trim().trimEnd('/')

    fun buildPanelLaunchSpec(
        panelPath: String,
        title: String,
        allowEmbedded: Boolean = true,
    ): PwaLaunchSpec? {
        val base = normalizedBaseUrl()
        if (base.isEmpty()) return null
        val cleanPath = panelPath.trim().trimStart('/')
        val token = haTokenProvider().trim()
        val headers = if (token.isNotEmpty()) mapOf("Authorization" to "Bearer $token") else emptyMap()
        return PwaLaunchSpec(
            url = "$base/$cleanPath",
            title = title,
            authHeaders = headers,
            allowEmbedded = allowEmbedded,
            haPanelPath = cleanPath,
        )
    }

    suspend fun getEntityState(entityId: String): Result<JSONObject> = withContext(Dispatchers.IO) {
        val base = normalizedBaseUrl()
        val token = haTokenProvider().trim()
        if (base.isEmpty() || token.isEmpty()) {
            return@withContext Result.failure(IllegalStateException("Home Assistant not configured"))
        }
        runCatching {
            val req = Request.Builder()
                .url("$base/api/states/$entityId")
                .header("Authorization", "Bearer $token")
                .header("Accept", "application/json")
                .get()
                .build()
            client.newCall(req).execute().use { resp ->
                check(resp.isSuccessful) { "HA state $entityId failed: HTTP ${resp.code}" }
                JSONObject(resp.body?.string().orEmpty())
            }
        }
    }

    suspend fun getStatesByPrefix(prefix: String): Result<List<JSONObject>> = withContext(Dispatchers.IO) {
        val base = normalizedBaseUrl()
        val token = haTokenProvider().trim()
        if (base.isEmpty() || token.isEmpty()) {
            return@withContext Result.failure(IllegalStateException("Home Assistant not configured"))
        }
        runCatching {
            val req = Request.Builder()
                .url("$base/api/states")
                .header("Authorization", "Bearer $token")
                .header("Accept", "application/json")
                .get()
                .build()
            client.newCall(req).execute().use { resp ->
                check(resp.isSuccessful) { "HA states failed: HTTP ${resp.code}" }
                val arr = JSONArray(resp.body?.string().orEmpty())
                buildList {
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        if (obj.optString("entity_id").contains(prefix, ignoreCase = true)) {
                            add(obj)
                        }
                    }
                }
            }
        }
    }

    suspend fun callService(
        domain: String,
        service: String,
        payload: JSONObject = JSONObject(),
    ): Result<String> = withContext(Dispatchers.IO) {
        val base = normalizedBaseUrl()
        val token = haTokenProvider().trim()
        if (base.isEmpty() || token.isEmpty()) {
            return@withContext Result.failure(IllegalStateException("Home Assistant not configured"))
        }
        runCatching {
            val body = payload.toString().toRequestBody(JSON_MEDIA_TYPE)
            val req = Request.Builder()
                .url("$base/api/services/$domain/$service")
                .header("Authorization", "Bearer $token")
                .header("Content-Type", "application/json")
                .post(body)
                .build()
            client.newCall(req).execute().use { resp ->
                check(resp.isSuccessful) { "HA service $domain.$service failed: HTTP ${resp.code}" }
                resp.body?.string().orEmpty()
            }
        }
    }

    suspend fun pingHealth(): IntegrationHealth = withContext(Dispatchers.IO) {
        if (!isReady()) {
            return@withContext IntegrationHealth(HealthStatus.UNCONFIGURED, ConnectionMode.UNCONFIGURED, detail = "HA not configured")
        }
        val start = System.currentTimeMillis()
        runCatching {
            val req = Request.Builder()
                .url("${normalizedBaseUrl()}/api/")
                .header("Authorization", "Bearer ${haTokenProvider().trim()}")
                .get()
                .build()
            client.newCall(req).execute().use { resp ->
                val latency = System.currentTimeMillis() - start
                if (resp.isSuccessful) {
                    IntegrationHealth(HealthStatus.OK, ConnectionMode.HA_BRIDGE, latency, "HTTP ${resp.code}")
                } else {
                    IntegrationHealth(HealthStatus.DEGRADED, ConnectionMode.HA_BRIDGE, latency, "HTTP ${resp.code}")
                }
            }
        }.getOrElse { err ->
            IntegrationHealth(
                HealthStatus.OFFLINE,
                ConnectionMode.HA_BRIDGE,
                System.currentTimeMillis() - start,
                err.message.orEmpty(),
            )
        }
    }

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val defaultClient: OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .build()
    }
}
