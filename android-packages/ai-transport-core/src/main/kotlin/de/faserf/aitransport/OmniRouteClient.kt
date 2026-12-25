// SPDX-License-Identifier: MIT
package de.faserf.aitransport

import de.faserf.network.FaserfHttpPool
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.min
import kotlin.random.Random
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

/**
 * Canonical cascade roles defined by `shared/ai-spec/omniroute-spec.json`.
 */
enum class OmniRouteCascadeRole(
    val wireValue: String,
    val defaultModels: List<String>,
) {
    FAST("fast", listOf("auto/fast", "auto/system1-router")),
    SMART("smart", listOf("auto/smart", "chat-cascade", "auto/fast")),
    REASONING("reasoning", listOf("auto/reasoning", "auto/smart", "chat-cascade")),
    CODING("coding", listOf("auto/coding", "auto/smart", "auto/fast")),
    SECURITY("security", listOf("auto/smart", "auto/coding", "auto/fast")),
    VISION("vision", listOf("auto/vision", "auto/smart")),
    EMBED("embed", listOf("auto/embed", "text-embedding-3-small")),
}

/**
 * Thrown when an OmniRoute endpoint's circuit breaker is open after repeated failures.
 */
class OmniRouteCircuitOpenException(
    val endpoint: String,
    val openUntilMs: Long,
) : IOException("OmniRoute circuit breaker open for $endpoint until $openUntilMs")

/**
 * Request configuration for [OmniRouteClient].
 */
data class OmniRouteChatRequest(
    val endpointUrl: String,
    val apiKey: String? = null,
    val role: OmniRouteCascadeRole = OmniRouteCascadeRole.SMART,
    val modelOverride: List<String> = emptyList(),
    val systemPrompt: String? = null,
    val userPrompt: String,
    val temperature: Double? = 0.2,
    val maxTokens: Int? = null,
    val sessionSource: String? = null,
    val cacheStrategy: String? = null,
    val failoverZeroDelay: Boolean = false,
    val stripThinkTags: Boolean = true,
    val stripMarkdownFences: Boolean = false,
    val cacheTtlSeconds: Long = DiskCoalescingAiCache.DEFAULT_TTL_SECONDS,
    val cacheKey: String? = null,
    val useCache: Boolean = true,
    val extraHeaders: Map<String, String> = emptyMap(),
) {
    val resolvedUrl: String
        get() {
            val base = endpointUrl.trim().trimEnd('/')
            return if (base.endsWith("/chat/completions")) base else "$base/chat/completions"
        }

    val candidateModels: List<String>
        get() = modelOverride.filter(String::isNotBlank).ifEmpty { role.defaultModels }
}

/**
 * Successful completion response returned by [OmniRouteClient].
 */
data class OmniRouteChatResponse(
    val content: String,
    val modelUsed: String,
    val fromCache: Boolean = false,
)

/**
 * Resilient pure-JVM OkHttp client implementing the canonical FaserF OmniRoute contract:
 * cascade fallback, `max_tokens`/`max_completion_tokens` negotiation, reasoning `temperature` drop,
 * 429/502/503/504 `Retry-After` + jittered exponential backoff, 5-failure -> 30-min circuit breaker,
 * canonical telemetry headers, and optional [DiskCoalescingAiCache].
 */
class OmniRouteClient(
    private val httpClient: OkHttpClient = FaserfHttpPool.client(
        connectTimeoutMs = DEFAULT_CONNECT_TIMEOUT_MS,
        readTimeoutMs = DEFAULT_READ_TIMEOUT_MS,
    ),
    private val cache: DiskCoalescingAiCache? = null,
    private val maxRetriesPerModel: Int = DEFAULT_MAX_RETRIES_PER_MODEL,
    private val baseBackoffMs: Long = DEFAULT_BASE_BACKOFF_MS,
    private val maxBackoffMs: Long = DEFAULT_MAX_BACKOFF_MS,
    private val jitterRatio: Double = DEFAULT_JITTER_RATIO,
    private val circuitFailureThreshold: Int = CIRCUIT_BREAKER_FAILURE_THRESHOLD,
    private val circuitCooldownMs: Long = CIRCUIT_BREAKER_COOLDOWN_MS,
    private val clockMs: () -> Long = System::currentTimeMillis,
    private val sleepMs: (Long) -> Unit = { Thread.sleep(it) },
    private val jitterSample: () -> Double = { Random.nextDouble(-1.0, 1.0) },
) {
    private enum class TokenParamMode {
        MAX_TOKENS,
        MAX_COMPLETION_TOKENS,
    }

    private data class EndpointState(
        val consecutiveFailures: AtomicInteger = AtomicInteger(0),
        val openUntilMs: AtomicLong = AtomicLong(0L),
    )

    private val tokenParamCache = ConcurrentHashMap<String, TokenParamMode>()
    private val dropTemperatureCache = ConcurrentHashMap<String, Boolean>()
    private val endpointStates = ConcurrentHashMap<String, EndpointState>()

    suspend fun complete(request: OmniRouteChatRequest): Result<OmniRouteChatResponse> =
        withContext(Dispatchers.IO) {
            runCatching { completeBlocking(request) }
        }

    fun completeBlocking(request: OmniRouteChatRequest): OmniRouteChatResponse {
        val url = request.resolvedUrl
        require(url.isNotBlank()) { "OmniRoute endpoint URL must not be blank" }

        val activeCache = if (request.useCache) cache else null
        val resolvedCacheKey = activeCache?.let { request.cacheKey ?: computeCacheKey(request) }
        if (activeCache != null && resolvedCacheKey != null) {
            activeCache.get(resolvedCacheKey)?.let { cached ->
                return decodeCachedResponse(cached, request.candidateModels.first(), fromCache = true)
            }
            var computed = false
            val encoded = activeCache.getOrComputeBlocking(
                key = resolvedCacheKey,
                ttlSeconds = request.cacheTtlSeconds,
            ) {
                computed = true
                encodeCachedResponse(executeWithCircuitBreaker(request))
            }
            return decodeCachedResponse(encoded, request.candidateModels.first(), fromCache = !computed)
        }

        return executeWithCircuitBreaker(request)
    }

    fun isCircuitOpen(endpointUrl: String): Boolean {
        val state = endpointStates[resolveCircuitKey(endpointUrl)] ?: return false
        return state.openUntilMs.get() > clockMs()
    }

    fun resetCircuitBreaker(endpointUrl: String? = null) {
        if (endpointUrl == null) {
            endpointStates.clear()
        } else {
            endpointStates.remove(resolveCircuitKey(endpointUrl))
        }
    }

    private fun executeWithCircuitBreaker(request: OmniRouteChatRequest): OmniRouteChatResponse {
        val endpoint = resolveCircuitKey(request.resolvedUrl)
        val state = endpointStates.computeIfAbsent(endpoint) { EndpointState() }
        val openUntil = state.openUntilMs.get()
        val now = clockMs()
        if (openUntil > now) {
            throw OmniRouteCircuitOpenException(endpoint = endpoint, openUntilMs = openUntil)
        }

        var lastError: Throwable? = null
        var sawServerOrTransportFailure = false

        for (model in request.candidateModels) {
            try {
                val response = executeModelWithRetries(request, endpoint, model)
                state.consecutiveFailures.set(0)
                state.openUntilMs.set(0L)
                return response
            } catch (e: RetryableHttpException) {
                sawServerOrTransportFailure = true
                lastError = e
            } catch (e: IOException) {
                sawServerOrTransportFailure = true
                lastError = e
            } catch (e: ModelRequestException) {
                if (e.statusCode in 500..599) {
                    sawServerOrTransportFailure = true
                }
                lastError = e
            }
        }

        if (sawServerOrTransportFailure) {
            val failures = state.consecutiveFailures.incrementAndGet()
            if (failures >= circuitFailureThreshold) {
                state.openUntilMs.set(clockMs() + circuitCooldownMs)
            }
        }

        throw lastError ?: IOException("OmniRoute cascade exhausted with no models for ${request.role.wireValue}")
    }

    private fun executeModelWithRetries(
        request: OmniRouteChatRequest,
        endpoint: String,
        model: String,
    ): OmniRouteChatResponse {
        val negKey = "$endpoint|$model"
        var attempt = 0
        var negotiationRetriedToken = false
        var negotiationRetriedTemp = false

        while (true) {
            val tokenMode = tokenParamCache[negKey] ?: TokenParamMode.MAX_TOKENS
            val dropTemp = dropTemperatureCache[negKey] == true
            val payload = buildPayload(request, model, tokenMode, dropTemp)
            val httpRequest = buildHttpRequest(request, payload)

            httpClient.newCall(httpRequest).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (resp.isSuccessful) {
                    val extracted = LlmJsonExtractor.extractContentFromResponseJson(
                        responseBody = body,
                        stripThinking = request.stripThinkTags,
                    )
                    val content = if (request.stripMarkdownFences) {
                        LlmJsonExtractor.stripCodeFences(extracted)
                    } else {
                        extracted
                    }
                    if (content.isBlank()) {
                        throw IOException("OmniRoute returned empty content for model $model")
                    }
                    return OmniRouteChatResponse(content = content, modelUsed = model, fromCache = false)
                }

                val code = resp.code
                val lowerBody = body.lowercase()
                if (code == 400 || code == 422) {
                    if (!negotiationRetriedToken && request.maxTokens != null) {
                        val wantsCompletionTokens = lowerBody.contains("max_completion_tokens") &&
                            tokenMode == TokenParamMode.MAX_TOKENS
                        val wantsMaxTokens = lowerBody.contains("max_tokens") &&
                            lowerBody.contains("unsupported") &&
                            tokenMode == TokenParamMode.MAX_COMPLETION_TOKENS
                        if (wantsCompletionTokens) {
                            tokenParamCache[negKey] = TokenParamMode.MAX_COMPLETION_TOKENS
                            negotiationRetriedToken = true
                            continue
                        }
                        if (wantsMaxTokens) {
                            tokenParamCache[negKey] = TokenParamMode.MAX_TOKENS
                            negotiationRetriedToken = true
                            continue
                        }
                    }
                    if (!negotiationRetriedTemp && !dropTemp && request.temperature != null &&
                        lowerBody.contains("temperature") &&
                        (lowerBody.contains("unsupported") ||
                            lowerBody.contains("not supported") ||
                            lowerBody.contains("only the default") ||
                            lowerBody.contains("reasoning"))
                    ) {
                        dropTemperatureCache[negKey] = true
                        negotiationRetriedTemp = true
                        continue
                    }
                }

                if (code in RETRY_STATUS_CODES) {
                    if (attempt < maxRetriesPerModel) {
                        val retryAfterMs = parseRetryAfterMs(resp.header("Retry-After"))
                        val waitMs = retryAfterMs ?: computeBackoffMs(attempt)
                        attempt++
                        if (waitMs > 0L) sleepMs(waitMs)
                        continue
                    }
                    throw RetryableHttpException(code, "OmniRoute HTTP $code for $model: $body")
                }

                throw ModelRequestException(code, "OmniRoute HTTP $code for $model: $body")
            }
        }
    }

    private fun buildPayload(
        request: OmniRouteChatRequest,
        model: String,
        tokenMode: TokenParamMode,
        dropTemperature: Boolean,
    ): JSONObject {
        val messages = JSONArray().apply {
            if (!request.systemPrompt.isNullOrBlank()) {
                put(JSONObject().put("role", "system").put("content", request.systemPrompt))
            }
            put(JSONObject().put("role", "user").put("content", request.userPrompt))
        }
        return JSONObject().apply {
            put("model", model)
            put("messages", messages)
            if (!dropTemperature && request.temperature != null) {
                put("temperature", request.temperature)
            }
            if (request.maxTokens != null) {
                val paramName = when (tokenMode) {
                    TokenParamMode.MAX_TOKENS -> "max_tokens"
                    TokenParamMode.MAX_COMPLETION_TOKENS -> "max_completion_tokens"
                }
                put(paramName, request.maxTokens)
            }
        }
    }

    private fun buildHttpRequest(request: OmniRouteChatRequest, payload: JSONObject): Request {
        val builder = Request.Builder()
            .url(request.resolvedUrl)
            .header("Content-Type", "application/json")
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))

        request.apiKey?.trim()?.takeIf(String::isNotEmpty)?.let { key ->
            builder.header("Authorization", "Bearer $key")
        }
        request.sessionSource?.trim()?.takeIf(String::isNotEmpty)?.let { source ->
            builder.header(HEADER_SESSION_SOURCE, source)
        }
        request.cacheStrategy?.trim()?.takeIf(String::isNotEmpty)?.let { strategy ->
            builder.header(HEADER_CACHE_STRATEGY, strategy)
        }
        if (request.failoverZeroDelay) {
            builder.header(HEADER_FAILOVER_ZERO_DELAY, "true")
        }
        request.extraHeaders.forEach { (k, v) -> builder.header(k, v) }
        return builder.build()
    }

    private fun computeBackoffMs(attempt: Int): Long {
        val exp = baseBackoffMs * (1L shl attempt.coerceAtMost(10))
        val capped = min(maxBackoffMs, exp)
        val jittered = capped * (1.0 + (jitterSample().coerceIn(-1.0, 1.0) * jitterRatio))
        return jittered.toLong().coerceIn(0L, maxBackoffMs)
    }

    private fun parseRetryAfterMs(header: String?): Long? {
        val seconds = header?.trim()?.toLongOrNull() ?: return null
        if (seconds < 0L) return null
        return min(maxBackoffMs, seconds * 1000L)
    }

    private fun computeCacheKey(request: OmniRouteChatRequest): String = DiskCoalescingAiCache.buildKey(
        normalizeEndpoint(request.resolvedUrl),
        request.role.wireValue,
        request.candidateModels.joinToString(","),
        request.systemPrompt.orEmpty(),
        request.userPrompt,
        request.temperature?.toString().orEmpty(),
        request.maxTokens?.toString().orEmpty(),
        request.stripThinkTags.toString(),
        request.stripMarkdownFences.toString(),
    )

    private fun encodeCachedResponse(response: OmniRouteChatResponse): String = JSONObject()
        .put("content", response.content)
        .put("modelUsed", response.modelUsed)
        .toString()

    private fun decodeCachedResponse(
        encoded: String,
        fallbackModel: String,
        fromCache: Boolean,
    ): OmniRouteChatResponse {
        val obj = JSONObject(encoded)
        return OmniRouteChatResponse(
            content = obj.optString("content", ""),
            modelUsed = obj.optString("modelUsed", fallbackModel),
            fromCache = fromCache,
        )
    }

    private fun resolveCircuitKey(url: String): String {
        val base = url.trim().trimEnd('/').lowercase()
        return if (base.endsWith("/chat/completions")) base else "$base/chat/completions"
    }

    private fun normalizeEndpoint(url: String): String = resolveCircuitKey(url)

    private class RetryableHttpException(val statusCode: Int, message: String) : IOException(message)
    private class ModelRequestException(val statusCode: Int, message: String) : IOException(message)

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        const val DEFAULT_BASE_URL: String = "http://omniroute:20128/v1"
        const val DEFAULT_CONNECT_TIMEOUT_MS: Long = 8_000L
        const val DEFAULT_READ_TIMEOUT_MS: Long = 45_000L
        val RETRY_STATUS_CODES: Set<Int> = setOf(429, 502, 503, 504)
        const val DEFAULT_MAX_RETRIES_PER_MODEL: Int = 2
        const val DEFAULT_BASE_BACKOFF_MS: Long = 400L
        const val DEFAULT_MAX_BACKOFF_MS: Long = 8_000L
        const val DEFAULT_JITTER_RATIO: Double = 0.25
        const val CIRCUIT_BREAKER_FAILURE_THRESHOLD: Int = 5
        const val CIRCUIT_BREAKER_COOLDOWN_MS: Long = 1_800_000L

        const val HEADER_SESSION_SOURCE: String = "X-Session-Source"
        const val HEADER_CACHE_STRATEGY: String = "X-Cache-Strategy"
        const val HEADER_FAILOVER_ZERO_DELAY: String = "X-Failover-Zero-Delay"
    }
}
