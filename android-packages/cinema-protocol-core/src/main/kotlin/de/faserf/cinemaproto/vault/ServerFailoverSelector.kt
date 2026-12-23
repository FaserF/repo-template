// SPDX-License-Identifier: MIT
package de.faserf.cinemaproto.vault

import de.faserf.cinemaproto.common.normalizeBaseUrl
import de.faserf.cinemaproto.common.optNonBlankString
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Health probe outcome for a single candidate Jellyfin or Emby base URL.
 */
data class ServerHealthResult(
    val baseUrl: String,
    val healthy: Boolean,
    val latencyMs: Long,
    val serverName: String? = null,
    val serverId: String? = null,
    val version: String? = null,
    val productName: String? = null,
    val errorMessage: String? = null,
)

/**
 * Concurrent and ordered LAN->WAN health probe selector backed by `/System/Info/Public`.
 */
class ServerFailoverSelector(
    private val httpClient: OkHttpClient = defaultProbeClient(),
) {
    /**
     * Probes every candidate URL concurrently and selects the fastest healthy endpoint.
     * Ties preserve the caller's priority order (e.g., LAN before WAN).
     */
    suspend fun selectFastestHealthy(baseUrls: List<String>): ServerHealthResult? {
        val results = probeAll(baseUrls)
        return results
            .withIndex()
            .filter { it.value.healthy }
            .minWithOrNull(compareBy<IndexedValue<ServerHealthResult>> { it.value.latencyMs }.thenBy { it.index })
            ?.value
    }

    /**
     * Probes candidates strictly in order (LAN first, then WAN) and returns the first healthy URL.
     */
    suspend fun selectFirstHealthy(baseUrls: List<String>): ServerHealthResult? {
        val normalized = baseUrls.map(::normalizeBaseUrl).filter { it.isNotEmpty() }.distinct()
        for (url in normalized) {
            val result = probe(url)
            if (result.healthy) return result
        }
        return null
    }

    /**
     * Probes all candidate URLs concurrently and returns results in the original input order.
     */
    suspend fun probeAll(baseUrls: List<String>): List<ServerHealthResult> = coroutineScope {
        val normalized = baseUrls.map(::normalizeBaseUrl).filter { it.isNotEmpty() }.distinct()
        normalized.map { url -> async(Dispatchers.IO) { probe(url) } }.awaitAll()
    }

    /**
     * Probes a single base URL via `GET /System/Info/Public`.
     */
    suspend fun probe(baseUrl: String): ServerHealthResult = withContext(Dispatchers.IO) {
        val clean = normalizeBaseUrl(baseUrl)
        val started = System.nanoTime()
        val req = Request.Builder().url("$clean/System/Info/Public").get().build()
        try {
            httpClient.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                val latencyMs = ((System.nanoTime() - started) / 1_000_000L).coerceAtLeast(0L)
                if (!resp.isSuccessful) {
                    return@use ServerHealthResult(
                        baseUrl = clean,
                        healthy = false,
                        latencyMs = latencyMs,
                        errorMessage = "HTTP ${resp.code}",
                    )
                }
                val json = JSONObject(body)
                ServerHealthResult(
                    baseUrl = clean,
                    healthy = true,
                    latencyMs = latencyMs,
                    serverName = json.optNonBlankString("ServerName"),
                    serverId = json.optNonBlankString("Id"),
                    version = json.optNonBlankString("Version"),
                    productName = json.optNonBlankString("ProductName"),
                )
            }
        } catch (ex: IOException) {
            val latencyMs = ((System.nanoTime() - started) / 1_000_000L).coerceAtLeast(0L)
            ServerHealthResult(
                baseUrl = clean,
                healthy = false,
                latencyMs = latencyMs,
                errorMessage = ex.message ?: ex::class.simpleName,
            )
        } catch (ex: CancellationException) {
            throw ex
        } catch (ex: RuntimeException) {
            val latencyMs = ((System.nanoTime() - started) / 1_000_000L).coerceAtLeast(0L)
            ServerHealthResult(
                baseUrl = clean,
                healthy = false,
                latencyMs = latencyMs,
                errorMessage = ex.message ?: ex::class.simpleName,
            )
        }
    }

    companion object {
        fun defaultProbeClient(timeoutMs: Long = 2_500L): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(timeoutMs, TimeUnit.MILLISECONDS)
            .readTimeout(timeoutMs, TimeUnit.MILLISECONDS)
            .callTimeout(timeoutMs + 500L, TimeUnit.MILLISECONDS)
            .build()
    }
}
