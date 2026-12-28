package de.faserf.common

import kotlinx.coroutines.CancellationException
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Fetches and briefly caches Home Assistant hidden entity IDs (both `hidden_by="user"` and
 * `hidden_by="integration"`, such as Light Group members) via `/api/template`.
 */
object HaHiddenEntitiesClient {
    private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
    private const val CACHE_TTL_MS = 60_000L
    private const val HIDDEN_TEMPLATE =
        "{{ states | map(attribute='entity_id') | select('is_hidden_entity') | list | tojson }}"

    private data class CacheEntry(val fetchedAtMs: Long, val ids: Set<String>)

    private val cache = ConcurrentHashMap<String, CacheEntry>()

    fun fetchHiddenEntityIds(
        http: OkHttpClient,
        baseUrl: String,
        token: String,
        forceRefresh: Boolean = false,
    ): Set<String> {
        val base = baseUrl.trim().trimEnd('/')
        if (base.isBlank() || token.isBlank()) return emptySet()
        val now = System.currentTimeMillis()
        val cached = cache[base]
        if (!forceRefresh && cached != null && (now - cached.fetchedAtMs) < CACHE_TTL_MS) {
            return cached.ids
        }
        return try {
            val body = JSONObject().put("template", HIDDEN_TEMPLATE).toString().toRequestBody(JSON_MEDIA)
            val req = Request.Builder()
                .url("$base/api/template")
                .header("Authorization", "Bearer $token")
                .post(body)
                .build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return cached?.ids.orEmpty()
                val arr = JSONArray(resp.body?.string().orEmpty().trim())
                val ids = buildSet(arr.length()) {
                    for (i in 0 until arr.length()) {
                        arr.optString(i).trim().lowercase(Locale.ROOT).takeIf(String::isNotEmpty)?.let(::add)
                    }
                }
                cache[base] = CacheEntry(now, ids)
                ids
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (err: Exception) {
            FaserfLogger.d("HaHiddenEntities", "Hidden entity lookup skipped: ${err.message}")
            cached?.ids.orEmpty()
        }
    }

    internal fun clearCache() {
        cache.clear()
    }
}
