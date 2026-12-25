// SPDX-License-Identifier: MIT
package de.faserf.shorts

import java.util.concurrent.TimeUnit
import kotlin.math.min
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

/**
 * Optional opt-in semantic embedding client speaking OpenAI-compatible `/v1/embeddings`
 * (e.g. local Ollama or OmniRoute). Gracefully returns empty results when disabled or offline.
 */
class OptionalSemanticEmbeddingClient(
    private val httpClient: OkHttpClient = defaultHttpClient,
    private val maxCacheEntries: Int = 512,
) {
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()
    private val cache = object : LinkedHashMap<String, FloatArray>(128, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, FloatArray>?): Boolean =
            size > maxCacheEntries
    }

    suspend fun embedBatch(
        baseUrl: String,
        apiKey: String = "",
        model: String = "text-embedding-3-small",
        texts: List<String>,
    ): Map<String, FloatArray> = withContext(Dispatchers.IO) {
        val cleanBase = baseUrl.trim().trimEnd('/')
        if (cleanBase.isEmpty() || texts.isEmpty()) return@withContext emptyMap()

        val result = linkedMapOf<String, FloatArray>()
        val missing = mutableListOf<String>()
        synchronized(cache) {
            texts.distinct().forEach { text ->
                val hit = cache[text]
                if (hit != null) result[text] = hit else missing += text
            }
        }
        if (missing.isEmpty()) return@withContext result

        val endpoint = if (cleanBase.endsWith("/embeddings")) cleanBase else "$cleanBase/v1/embeddings"
        val bodyJson = JSONObject().apply {
            put("model", model)
            put("input", JSONArray(missing))
        }.toString()

        val req = Request.Builder()
            .url(endpoint)
            .apply { if (apiKey.isNotBlank()) header("Authorization", "Bearer $apiKey") }
            .post(bodyJson.toRequestBody(jsonMediaType))
            .build()

        runCatching {
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use
                val raw = resp.body?.string().orEmpty()
                val data = JSONObject(raw).optJSONArray("data") ?: return@use
                synchronized(cache) {
                    val count = min(missing.size, data.length())
                    for (i in 0 until count) {
                        val entry = data.optJSONObject(i) ?: continue
                        val idx = entry.optInt("index", i).coerceIn(0, missing.lastIndex)
                        val embArr = entry.optJSONArray("embedding") ?: continue
                        val vec = FloatArray(embArr.length()) { j -> embArr.optDouble(j, 0.0).toFloat() }
                        OnDeviceShortVectorEngine.l2NormalizeInPlace(vec)
                        cache[missing[idx]] = vec
                        result[missing[idx]] = vec
                    }
                }
            }
        }
        result
    }

    fun clearCache() {
        synchronized(cache) { cache.clear() }
    }

    companion object {
        val defaultHttpClient: OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(1200, TimeUnit.MILLISECONDS)
            .readTimeout(1500, TimeUnit.MILLISECONDS)
            .writeTimeout(1200, TimeUnit.MILLISECONDS)
            .build()
    }
}
