// SPDX-License-Identifier: MIT
package de.faserf.streaming

import de.faserf.network.FaserfHttpPool

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Fetches trending and search results tagged for Netflix (8), Disney+ (337), and Prime Video (9/119).
 * Prefers a configured Seerr / Media-Hub proxy and falls back to the direct TMDB v3 API.
 */
class TmdbWatchProviderClient(
    private val httpClient: OkHttpClient = defaultHttpClient(),
    private val tmdbBaseUrl: String = DEFAULT_TMDB_BASE_URL,
    private val tmdbImageBaseUrl: String = DEFAULT_TMDB_IMAGE_BASE_URL,
    private val maxEnrichResults: Int = DEFAULT_MAX_ENRICH_RESULTS,
    private val providerCacheSize: Int = DEFAULT_PROVIDER_CACHE_SIZE,
    private val onLog: (level: String, message: String, error: Throwable?) -> Unit = { _, _, _ -> },
) {
    private val watchProviderCache = object : LinkedHashMap<String, List<ProviderAvailability>>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<ProviderAvailability>>?): Boolean =
            size > providerCacheSize.coerceAtLeast(1)
    }
    suspend fun fetchTrending(
        config: StreamingConfig,
        contentType: StreamingContentType = StreamingContentType.MOVIE,
        page: Int = 1,
    ): Result<List<StreamingTitle>> = withContext(Dispatchers.IO) {
        val services = config.enabledServices()
        if (services.isEmpty()) return@withContext Result.success(emptyList())
        val region = config.normalizedRegion()
        val proxyBase = config.effectiveProxyBaseUrl()
        var proxyError: Throwable? = null

        if (config.useSeerrProxy && proxyBase.isNotEmpty()) {
            val isHubProxy = config.seerrUrl.isBlank() && config.mediaHubUrl.isNotBlank()
            val proxyResult = fetchFromSeerrDiscover(proxyBase, config, services, region, contentType, page, isHubProxy)
            if (proxyResult.isSuccess) return@withContext proxyResult
            proxyError = proxyResult.exceptionOrNull()
            val hubFallback = config.mediaHubUrl.trim().trimEnd('/')
            if (!isHubProxy && hubFallback.isNotEmpty() && !hubFallback.equals(proxyBase, ignoreCase = true)) {
                onLog("W", "Seerr proxy discover failed, attempting Media Hub proxy fallback", proxyError)
                val hubResult = fetchFromSeerrDiscover(hubFallback, config, services, region, contentType, page, isMediaHubProxy = true)
                if (hubResult.isSuccess) return@withContext hubResult
                proxyError = hubResult.exceptionOrNull() ?: proxyError
            }
            onLog("W", "Seerr/Hub proxy discover failed, attempting TMDB fallback", proxyError)
        }

        if (config.tmdbApiToken.isBlank()) {
            return@withContext Result.failure(
                proxyError ?: IllegalStateException("Neither Seerr proxy nor TMDB API token is configured"),
            )
        }
        fetchFromTmdbDiscover(config.tmdbApiToken, services, region, contentType, page)
    }

    suspend fun searchTitles(
        config: StreamingConfig,
        query: String,
        page: Int = 1,
    ): Result<List<StreamingTitle>> = withContext(Dispatchers.IO) {
        val cleanQuery = query.trim()
        if (cleanQuery.isEmpty()) return@withContext Result.success(emptyList())
        val services = config.enabledServices()
        if (services.isEmpty()) return@withContext Result.success(emptyList())
        val region = config.normalizedRegion()
        val proxyBase = config.effectiveProxyBaseUrl()
        var proxyError: Throwable? = null

        if (config.useSeerrProxy && proxyBase.isNotEmpty()) {
            val isHubProxy = config.seerrUrl.isBlank() && config.mediaHubUrl.isNotBlank()
            val proxyResult = fetchFromSeerrSearch(proxyBase, config, services, region, cleanQuery, page, isHubProxy)
            if (proxyResult.isSuccess) return@withContext proxyResult
            proxyError = proxyResult.exceptionOrNull()
            val hubFallback = config.mediaHubUrl.trim().trimEnd('/')
            if (!isHubProxy && hubFallback.isNotEmpty() && !hubFallback.equals(proxyBase, ignoreCase = true)) {
                onLog("W", "Seerr proxy search failed, attempting Media Hub proxy fallback", proxyError)
                val hubResult = fetchFromSeerrSearch(hubFallback, config, services, region, cleanQuery, page, isMediaHubProxy = true)
                if (hubResult.isSuccess) return@withContext hubResult
                proxyError = hubResult.exceptionOrNull() ?: proxyError
            }
            onLog("W", "Seerr/Hub proxy search failed, attempting TMDB fallback", proxyError)
        }

        if (config.tmdbApiToken.isBlank()) {
            return@withContext Result.failure(
                proxyError ?: IllegalStateException("Neither Seerr proxy nor TMDB API token is configured"),
            )
        }
        fetchFromTmdbSearch(config.tmdbApiToken, services, region, cleanQuery, page)
    }

    private fun fetchFromSeerrDiscover(
        proxyBase: String,
        config: StreamingConfig,
        services: Set<StreamingService>,
        region: String,
        contentType: StreamingContentType,
        page: Int,
        isMediaHubProxy: Boolean,
    ): Result<List<StreamingTitle>> {
        val segment = if (contentType == StreamingContentType.SERIES) "tv" else "movies"
        val providerIds = services.flatMap { it.tmdbProviderIds }.sorted().joinToString("|")
        val url = if (isMediaHubProxy) {
            val base = "$proxyBase/api/v1/ecosystem/seerr/discover".toHttpUrlOrNull()
                ?: return Result.failure(IllegalArgumentException("Invalid Media Hub base URL"))
            base.newBuilder()
                .addQueryParameter("kind", segment)
                .addQueryParameter("page", page.coerceAtLeast(1).toString())
                .addQueryParameter("watch_region", region)
                .addQueryParameter("watch_providers", providerIds)
                .build()
        } else {
            val base = "$proxyBase/api/v1/discover/$segment".toHttpUrlOrNull()
                ?: return Result.failure(IllegalArgumentException("Invalid Seerr base URL"))
            base.newBuilder()
                .addQueryParameter("page", page.coerceAtLeast(1).toString())
                .addQueryParameter("watchRegion", region)
                .addQueryParameter("watchProviders", providerIds)
                .build()
        }
        return executeJsonRequest(url.toString(), buildProxyHeaders(config, isMediaHubProxy)).map { json ->
            if (isMediaHubProxy && json.has("configured") && !json.optBoolean("configured", true)) {
                throw IllegalStateException("Media Hub Seerr integration is not configured")
            }
            val parsed = parseResultsArray(
                results = json.optJSONArray("results"),
                services = services,
                region = region,
                fallbackType = contentType,
                source = StreamingSource.TMDB_TRENDING,
            )
            enrichWithWatchProviders(parsed, services, region, config.tmdbApiToken)
        }
    }

    private fun fetchFromSeerrSearch(
        proxyBase: String,
        config: StreamingConfig,
        services: Set<StreamingService>,
        region: String,
        query: String,
        page: Int,
        isMediaHubProxy: Boolean,
    ): Result<List<StreamingTitle>> {
        val url = if (isMediaHubProxy) {
            val base = "$proxyBase/api/v1/ecosystem/seerr/search".toHttpUrlOrNull()
                ?: return Result.failure(IllegalArgumentException("Invalid Media Hub base URL"))
            base.newBuilder()
                .addQueryParameter("q", query)
                .addQueryParameter("page", page.coerceAtLeast(1).toString())
                .build()
        } else {
            val base = "$proxyBase/api/v1/search".toHttpUrlOrNull()
                ?: return Result.failure(IllegalArgumentException("Invalid Seerr base URL"))
            base.newBuilder()
                .addQueryParameter("query", query)
                .addQueryParameter("page", page.coerceAtLeast(1).toString())
                .build()
        }
        return executeJsonRequest(url.toString(), buildProxyHeaders(config, isMediaHubProxy)).map { json ->
            if (isMediaHubProxy && json.has("configured") && !json.optBoolean("configured", true)) {
                throw IllegalStateException("Media Hub Seerr integration is not configured")
            }
            val parsed = parseResultsArray(
                results = json.optJSONArray("results"),
                services = services,
                region = region,
                fallbackType = StreamingContentType.UNKNOWN,
                source = StreamingSource.TMDB_SEARCH,
            )
            enrichWithWatchProviders(parsed, services, region, config.tmdbApiToken)
        }
    }

    private fun fetchFromTmdbDiscover(
        token: String,
        services: Set<StreamingService>,
        region: String,
        contentType: StreamingContentType,
        page: Int,
    ): Result<List<StreamingTitle>> {
        val segment = if (contentType == StreamingContentType.SERIES) "tv" else "movie"
        val base = "${tmdbBaseUrl.trimEnd('/')}/discover/$segment".toHttpUrlOrNull()
            ?: return Result.failure(IllegalArgumentException("Invalid TMDB base URL"))
        val providerIds = services.flatMap { it.tmdbProviderIds }.sorted().joinToString("|")
        val url = base.newBuilder()
            .addQueryParameter("watch_region", region)
            .addQueryParameter("with_watch_providers", providerIds)
            .addQueryParameter("with_watch_monetization_types", "flatrate")
            .addQueryParameter("sort_by", "popularity.desc")
            .addQueryParameter("page", page.coerceAtLeast(1).toString())
            .build()
        val headers = mapOf("Authorization" to "Bearer ${token.trim()}")
        return executeJsonRequest(url.toString(), headers).map { json ->
            val parsed = parseResultsArray(
                results = json.optJSONArray("results"),
                services = services,
                region = region,
                fallbackType = contentType,
                source = StreamingSource.TMDB_TRENDING,
            )
            enrichWithWatchProviders(parsed, services, region, token)
        }
    }

    private fun fetchFromTmdbSearch(
        token: String,
        services: Set<StreamingService>,
        region: String,
        query: String,
        page: Int,
    ): Result<List<StreamingTitle>> {
        val base = "${tmdbBaseUrl.trimEnd('/')}/search/multi".toHttpUrlOrNull()
            ?: return Result.failure(IllegalArgumentException("Invalid TMDB base URL"))
        val url = base.newBuilder()
            .addQueryParameter("query", query)
            .addQueryParameter("page", page.coerceAtLeast(1).toString())
            .addQueryParameter("include_adult", "false")
            .build()
        val headers = mapOf("Authorization" to "Bearer ${token.trim()}")
        return executeJsonRequest(url.toString(), headers).map { json ->
            val parsed = parseResultsArray(
                results = json.optJSONArray("results"),
                services = services,
                region = region,
                fallbackType = StreamingContentType.UNKNOWN,
                source = StreamingSource.TMDB_SEARCH,
            )
            enrichWithWatchProviders(parsed, services, region, token)
        }
    }

    /**
     * Resolves regional `/3/{movie|tv}/{id}/watch/providers` (LRU-cached) for top items lacking
     * embedded provider metadata so each title maps to its actual flatrate/rent service & link.
     */
    internal fun enrichWithWatchProviders(
        items: List<StreamingTitle>,
        enabledServices: Set<StreamingService>,
        region: String,
        tmdbToken: String,
    ): List<StreamingTitle> {
        if (tmdbToken.isBlank() || items.isEmpty() || maxEnrichResults <= 0) return items
        var enrichedCount = 0
        return items.map { item ->
            val tmdbId = item.tmdbId ?: return@map item
            // Skip items that already carry verified embedded provider data.
            if (item.availabilities.isNotEmpty() || enrichedCount >= maxEnrichResults) return@map item
            if (item.contentType != StreamingContentType.MOVIE && item.contentType != StreamingContentType.SERIES) {
                return@map item
            }
            enrichedCount++
            val resolved = fetchWatchProvidersCached(tmdbId, item.contentType, region, enabledServices, tmdbToken)
            if (resolved.isEmpty()) return@map item
            val primary = resolved.first()
            item.copy(
                id = "tmdb:${item.contentType.wireName}:$tmdbId:${primary.service.id}",
                service = primary.service,
                webUrl = primary.deepLinkUrl ?: item.webUrl,
                availabilities = resolved,
            )
        }
    }

    private fun fetchWatchProvidersCached(
        tmdbId: Int,
        contentType: StreamingContentType,
        region: String,
        enabledServices: Set<StreamingService>,
        tmdbToken: String,
    ): List<ProviderAvailability> {
        val normRegion = region.trim().uppercase().ifEmpty { DEFAULT_REGION }
        val cacheKey = "${contentType.wireName}:$tmdbId:$normRegion"
        val cached = synchronized(watchProviderCache) { watchProviderCache[cacheKey] }
        if (cached != null) {
            return cached.filter { it.service in enabledServices }
        }
        val segment = if (contentType == StreamingContentType.SERIES) "tv" else "movie"
        val url = "${tmdbBaseUrl.trimEnd('/')}/$segment/$tmdbId/watch/providers"
        val headers = mapOf("Authorization" to "Bearer ${tmdbToken.trim()}")
        val allProviders = executeJsonRequest(url, headers).getOrNull()?.let { json ->
            parseWatchProvidersResponse(json, normRegion)
        } ?: return emptyList()
        synchronized(watchProviderCache) {
            watchProviderCache[cacheKey] = allProviders
        }
        return allProviders.filter { it.service in enabledServices }
    }

    private fun parseWatchProvidersResponse(json: JSONObject, region: String): List<ProviderAvailability> {
        val regionObj = json.optJSONObject("results")?.optJSONObject(region) ?: return emptyList()
        val regionLink = regionObj.optString("link").trim().ifBlank { null }
        val byService = LinkedHashMap<StreamingService, ProviderAvailability>()
        fun collect(arr: JSONArray?, isFlatrate: Boolean, isRentOrBuy: Boolean) {
            if (arr == null) return
            for (i in 0 until arr.length()) {
                val p = arr.optJSONObject(i) ?: continue
                val svc = StreamingService.fromTmdbProviderId(p.optInt("provider_id")) ?: continue
                val existing = byService[svc]
                if (existing == null) {
                    byService[svc] = ProviderAvailability(
                        service = svc,
                        region = region,
                        deepLinkUrl = regionLink,
                        isFlatrate = isFlatrate,
                        isRentOrBuy = isRentOrBuy,
                    )
                } else {
                    byService[svc] = existing.copy(
                        isFlatrate = existing.isFlatrate || isFlatrate,
                        isRentOrBuy = existing.isRentOrBuy || isRentOrBuy,
                    )
                }
            }
        }
        collect(regionObj.optJSONArray("flatrate"), isFlatrate = true, isRentOrBuy = false)
        collect(regionObj.optJSONArray("rent"), isFlatrate = false, isRentOrBuy = true)
        collect(regionObj.optJSONArray("buy"), isFlatrate = false, isRentOrBuy = true)
        return byService.values.toList()
    }

    private fun executeJsonRequest(url: String, headers: Map<String, String>): Result<JSONObject> =
        try {
            val req = Request.Builder().url(url).get().apply {
                addHeader("Accept", "application/json")
                headers.forEach { (k, v) -> if (v.isNotBlank()) addHeader(k, v) }
            }.build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    return Result.failure(IOException("HTTP ${resp.code} from ${resp.request.url.encodedPath}"))
                }
                val body = resp.body?.string().orEmpty()
                if (body.isBlank()) return Result.failure(IOException("Empty response body"))
                Result.success(JSONObject(body))
            }
        } catch (ex: Exception) {
            onLog("W", "Request failed for streaming catalog endpoint", ex)
            Result.failure(ex)
        }

    internal fun parseResultsArray(
        results: JSONArray?,
        services: Set<StreamingService>,
        region: String,
        fallbackType: StreamingContentType,
        source: StreamingSource,
    ): List<StreamingTitle> {
        if (results == null || results.length() == 0) return emptyList()
        val defaultService = services.first()
        val out = ArrayList<StreamingTitle>(results.length())
        for (i in 0 until results.length()) {
            val item = results.optJSONObject(i) ?: continue
            val mediaTypeRaw = item.optString("mediaType").ifBlank { item.optString("media_type") }
            if (mediaTypeRaw.equals("person", ignoreCase = true)) continue
            val title = item.optString("title")
                .ifBlank { item.optString("name") }
                .ifBlank { item.optString("original_title") }
                .ifBlank { item.optString("original_name") }
                .trim()
            if (title.isEmpty()) continue
            val tmdbId = item.optInt("id", -1).takeIf { it > 0 }
            val resolvedType = StreamingContentType.fromWire(mediaTypeRaw).takeIf { it != StreamingContentType.UNKNOWN }
                ?: fallbackType
            val matchedServices = extractMatchedServices(item, region, services)
            val primaryService = matchedServices.firstOrNull() ?: defaultService
            val posterPath = item.optString("posterPath")
                .ifBlank { item.optString("poster_path") }
                .ifBlank { item.optString("poster_url") }
                .trim()
            val backdropPath = item.optString("backdropPath")
                .ifBlank { item.optString("backdrop_path") }
                .ifBlank { item.optString("backdrop_url") }
                .trim()
            val dateRaw = item.optString("releaseDate")
                .ifBlank { item.optString("release_date") }
                .ifBlank { item.optString("firstAirDate") }
                .ifBlank { item.optString("first_air_date") }
            val year = dateRaw.take(4).toIntOrNull()
            val rating = item.optDouble("voteAverage", Double.NaN)
                .takeIf { !it.isNaN() && it > 0.0 }
                ?: item.optDouble("vote_average", Double.NaN).takeIf { !it.isNaN() && it > 0.0 }
            val overview = item.optString("overview").trim()
            // Leave availabilities empty when unverified so enrichWithWatchProviders() resolves real providers.
            val availabilities = matchedServices.map { svc ->
                ProviderAvailability(
                    service = svc,
                    region = region,
                    deepLinkUrl = StreamingDeepLinkBuilder.buildSearchUrl(svc, title),
                    isFlatrate = true,
                )
            }
            out.add(
                StreamingTitle(
                    id = "tmdb:${resolvedType.wireName}:${tmdbId ?: title.lowercase()}:${primaryService.id}",
                    title = title,
                    subtitle = overview.take(120),
                    service = primaryService,
                    contentType = resolvedType,
                    source = source,
                    tmdbId = tmdbId,
                    posterUrl = resolveImageUrl(posterPath),
                    backdropUrl = resolveImageUrl(backdropPath),
                    webUrl = StreamingDeepLinkBuilder.buildSearchUrl(primaryService, title),
                    rating = rating,
                    year = year,
                    availabilities = availabilities,
                ),
            )
        }
        return out
    }

    private fun extractMatchedServices(
        item: JSONObject,
        region: String,
        enabled: Set<StreamingService>,
    ): List<StreamingService> {
        val found = LinkedHashSet<StreamingService>()
        // Direct provider_id / watchProviderIds hints (from proxies or enriched payloads)
        val directIds = item.optJSONArray("watch_provider_ids") ?: item.optJSONArray("watchProviderIds")
        if (directIds != null) {
            for (i in 0 until directIds.length()) {
                StreamingService.fromTmdbProviderId(directIds.optInt(i))?.let {
                    if (it in enabled) found.add(it)
                }
            }
        }
        // Standard TMDB watch/providers nested object
        val wpRegion = item.optJSONObject("watch/providers")
            ?.optJSONObject("results")
            ?.optJSONObject(region)
            ?: item.optJSONObject("watch_providers")?.optJSONObject(region)
        val flatrate = wpRegion?.optJSONArray("flatrate")
        if (flatrate != null) {
            for (i in 0 until flatrate.length()) {
                val p = flatrate.optJSONObject(i) ?: continue
                StreamingService.fromTmdbProviderId(p.optInt("provider_id"))?.let {
                    if (it in enabled) found.add(it)
                }
            }
        }
        return found.toList()
    }

    private fun buildProxyHeaders(config: StreamingConfig, isMediaHubProxy: Boolean): Map<String, String> = buildMap {
        if (isMediaHubProxy) {
            if (config.mediaHubToken.isNotBlank()) put("Authorization", "Bearer ${config.mediaHubToken.trim()}")
        } else {
            if (config.seerrApiKey.isNotBlank()) put("X-Api-Key", config.seerrApiKey.trim())
        }
    }

    private fun resolveImageUrl(path: String): String? {
        if (path.isBlank()) return null
        if (path.startsWith("http://") || path.startsWith("https://")) return path
        val normalized = if (path.startsWith("/")) path else "/$path"
        return "${tmdbImageBaseUrl.trimEnd('/')}$normalized"
    }

    companion object {
        const val DEFAULT_TMDB_BASE_URL = "https://api.themoviedb.org/3"
        const val DEFAULT_TMDB_IMAGE_BASE_URL = "https://image.tmdb.org/t/p/w500"
        const val DEFAULT_REGION = "DE"
        const val DEFAULT_MAX_ENRICH_RESULTS = 10
        const val DEFAULT_PROVIDER_CACHE_SIZE = 256

        fun defaultHttpClient(): OkHttpClient = FaserfHttpPool.client(connectTimeoutMs = 10_000L, readTimeoutMs = 15_000L)
    }
}
