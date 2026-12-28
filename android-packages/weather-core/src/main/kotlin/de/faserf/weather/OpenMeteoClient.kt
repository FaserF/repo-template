// SPDX-License-Identifier: MIT
package de.faserf.weather

import de.faserf.network.FaserfHttpPool
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONObject

/**
 * Pure-JVM Open-Meteo geocoding, forecast, and air-quality client with in-memory TTL cache.
 */
class OpenMeteoClient(
    private val client: OkHttpClient = FaserfHttpPool.client(callTimeoutMs = 8_000, followRedirects = false),
    private val geocodingBaseUrl: String = "https://geocoding-api.open-meteo.com/v1/search",
    private val forecastBaseUrl: String = "https://api.open-meteo.com/v1/forecast",
    private val airQualityBaseUrl: String = "https://air-quality-api.open-meteo.com/v1/air-quality",
    private val cacheTtlNanos: Long = 600_000_000_000L,
    private val nowNanos: () -> Long = System::nanoTime,
) {
    private val closed = AtomicBoolean(false)
    private val conditionsLock = Mutex()
    private data class CachedConditions(val location: WeatherLocation, val reading: WeatherReading, val atNanos: Long)
    private var cached: CachedConditions? = null

    suspend fun search(query: String): List<PlaceResult> = withContext(Dispatchers.IO) {
        check(!closed.get()) { "Weather is closed" }
        val name = query.trim()
        require(name.length in 2..100) { "Enter at least two characters" }
        val url = geocodingBaseUrl.toHttpUrl().newBuilder()
            .addQueryParameter("name", name)
            .addQueryParameter("count", "5")
            .addQueryParameter("language", "en")
            .build()
        val results = readJson(url.toString()).optJSONArray("results") ?: return@withContext emptyList()
        (0 until minOf(results.length(), 5)).mapNotNull { index ->
            val row = results.getJSONObject(index)
            val latitude = row.optDouble("latitude")
            val longitude = row.optDouble("longitude")
            val place = row.optString("name").take(100)
            if (latitude !in -90.0..90.0 || longitude !in -180.0..180.0 || place.isBlank()) {
                null
            } else {
                val region = listOf(row.optString("admin1"), row.optString("country"))
                    .filter(String::isNotBlank)
                    .distinct()
                    .joinToString(", ")
                PlaceResult(place, region, latitude, longitude)
            }
        }
    }

    suspend fun conditions(location: WeatherLocation): WeatherReading = conditionsLock.withLock {
        check(!closed.get()) { "Weather is closed" }
        cached?.takeIf { it.location == location && nowNanos() - it.atNanos < cacheTtlNanos }
            ?.let { return@withLock it.reading }
        val url = forecastBaseUrl.toHttpUrl().newBuilder()
            .addQueryParameter("latitude", location.latitude.toString())
            .addQueryParameter("longitude", location.longitude.toString())
            .addQueryParameter("current", "temperature_2m,apparent_temperature,relative_humidity_2m,wind_speed_10m,weather_code,is_day")
            .addQueryParameter("hourly", "temperature_2m,precipitation_probability,weather_code")
            .addQueryParameter("daily", "temperature_2m_max,temperature_2m_min,sunrise,sunset,uv_index_max")
            .addQueryParameter("forecast_days", "2")
            .addQueryParameter("timezone", "auto")
            .addQueryParameter("temperature_unit", if (location.fahrenheit) "fahrenheit" else "celsius")
            .build()
        val forecastJson = readJson(url.toString())
        val aqi = runCatching { fetchEuropeanAqi(location) }.getOrNull()
        OpenMeteoParsers.parseExtendedConditions(forecastJson, aqi, location.fahrenheit)
            .also { cached = CachedConditions(location, it, nowNanos()) }
    }

    private suspend fun fetchEuropeanAqi(location: WeatherLocation): Int? {
        val url = airQualityBaseUrl.toHttpUrl().newBuilder()
            .addQueryParameter("latitude", location.latitude.toString())
            .addQueryParameter("longitude", location.longitude.toString())
            .addQueryParameter("current", "european_aqi")
            .build()
        return readJson(url.toString()).optJSONObject("current")?.optDouble("european_aqi", Double.NaN)
            ?.takeIf { it.isFinite() }?.roundToInt()
    }

    private suspend fun readJson(url: String): JSONObject = suspendCancellableCoroutine { cont ->
        if (!cont.isActive) return@suspendCancellableCoroutine
        if (closed.get()) {
            cont.resumeWithException(IllegalStateException("Weather is closed"))
            return@suspendCancellableCoroutine
        }
        val call = client.newCall(Request.Builder().url(url).build())
        cont.invokeOnCancellation { call.cancel() }
        if (!cont.isActive) return@suspendCancellableCoroutine
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (cont.isActive) cont.resumeWithException(IOException("Weather is unavailable", e))
            }

            override fun onResponse(call: Call, response: Response) {
                val result = runCatching {
                    response.use {
                        check(it.isSuccessful) { "Weather is unavailable" }
                        val body = requireNotNull(it.body) { "Weather response body missing" }
                        val source = body.source()
                        require(!source.request(MAX_RESPONSE_BYTES + 1)) { "Weather response is too large" }
                        JSONObject(source.readUtf8())
                    }
                }
                if (cont.isActive) {
                    result.fold(cont::resume) { err ->
                        cont.resumeWithException(IOException("Weather is unavailable", err))
                    }
                }
            }
        })
    }

    fun close() {
        closed.compareAndSet(false, true)
    }

    companion object {
        const val MAX_RESPONSE_BYTES: Long = 512 * 1024L
        const val DEFAULT_REFRESH_INTERVAL_MS: Long = 600_000L
        const val FIRST_RETRY_MS: Long = 30_000L
    }
}

/**
 * Exponential-backoff refresh loop that preserves the last valid reading on transient failures.
 */
suspend fun runWeatherRefreshLoop(
    load: suspend () -> WeatherReading,
    onReading: (WeatherReading) -> Unit,
    awaitActive: suspend () -> Unit = {},
    refreshIntervalMs: Long = OpenMeteoClient.DEFAULT_REFRESH_INTERVAL_MS,
    firstRetryMs: Long = OpenMeteoClient.FIRST_RETRY_MS,
) {
    var retryMs = firstRetryMs
    while (true) {
        awaitActive()
        val reading = try {
            load()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            delay(retryMs)
            retryMs = (retryMs * 2).coerceAtMost(refreshIntervalMs)
            continue
        }
        currentCoroutineContext().ensureActive()
        onReading(reading)
        retryMs = firstRetryMs
        delay(refreshIntervalMs)
    }
}
