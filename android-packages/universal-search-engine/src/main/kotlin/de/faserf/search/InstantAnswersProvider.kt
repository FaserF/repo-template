// SPDX-License-Identifier: MIT
package de.faserf.search

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Rich Pixel-style Instant Answers powered by free keyless APIs with 15-minute TTL cache
 * and graceful offline fallbacks:
 * - Direct URL open (synchronous)
 * - World Clock (synchronous via java.time.ZoneId)
 * - Live FX rates via Frankfurter API (offline fallback via SmartCalculatorAndConverter)
 * - Weather via Open-Meteo Geocoding + Forecast API
 * - Dictionary via Free Dictionary API
 */
class InstantAnswersProvider(
    private val german: Boolean = true,
    private val onCopyText: (String) -> Unit = {},
    private val onOpenUrl: (String) -> Unit = {},
    private val cacheTtlMs: Long = DEFAULT_CACHE_TTL_MS,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val httpGet: suspend (String) -> String? = ::defaultHttpGet,
) : UniversalSearchProvider {
    override val id: String = "instant_answers"
    override val scope: SearchScope = SearchScope.SYSTEM
    override val isAsync: Boolean = true

    private data class CacheEntry(val expiresAtMs: Long, val item: UniversalSearchItem)
    private val cache = ConcurrentHashMap<String, CacheEntry>()

    /** Synchronous instant answers (Direct URL & World Clock) safe for Phase A (0ms). */
    fun tryLocalInstantAnswer(rawQuery: String): UniversalSearchItem? {
        val q = rawQuery.trim()
        if (q.length < 3) return null
        SmartCalculatorAndConverter.parseDirectUrl(q)?.let { url ->
            return UniversalSearchItem(
                id = "url:$url",
                kind = SearchResultKind.DIRECT_URL,
                scope = SearchScope.SYSTEM,
                title = q,
                subtitle = if (german) "Website öffnen · $url" else "Open website · $url",
                badge = "URL",
                iconKey = "google",
                baseScore = 132.0,
                onPrimaryAction = { onOpenUrl(url) },
            )
        }
        SmartCalculatorAndConverter.evaluateWorldClock(q, german)?.let { clock ->
            return UniversalSearchItem(
                id = "clock:${q.lowercase(Locale.ROOT)}",
                kind = SearchResultKind.INSTANT_ANSWER,
                scope = SearchScope.SYSTEM,
                title = clock.formattedValue,
                subtitle = clock.subtitle,
                badge = if (german) "Weltzeit" else "World Clock",
                iconKey = "system",
                baseScore = 135.0,
                onPrimaryAction = { onCopyText(clock.copyValue) },
            )
        }
        return null
    }

    override suspend fun search(query: ParsedSearchQuery): List<UniversalSearchItem> {
        val q = query.cleanQuery.trim()
        if (q.length < 4) return emptyList()
        val key = q.lowercase(Locale.ROOT)
        val now = clockMs()
        cache[key]?.takeIf { it.expiresAtMs > now }?.let { return listOf(it.item) }

        val resolved = fetchWeather(q) ?: fetchLiveFx(q) ?: fetchDefinition(q) ?: return emptyList()
        cache[key] = CacheEntry(now + cacheTtlMs, resolved)
        return listOf(resolved)
    }

    private suspend fun fetchWeather(query: String): UniversalSearchItem? {
        val match = WEATHER_RE.matchEntire(query) ?: return null
        val city = match.groupValues[1].trim()
        if (city.length < 2) return null
        val encoded = URLEncoder.encode(city, StandardCharsets.UTF_8.name())
        val geoJson = httpGet("https://geocoding-api.open-meteo.com/v1/search?name=$encoded&count=1&language=${if (german) "de" else "en"}")
            ?: return null
        val first = runCatching { JSONObject(geoJson).optJSONArray("results")?.optJSONObject(0) }.getOrNull() ?: return null
        val lat = first.optDouble("latitude", Double.NaN)
        val lon = first.optDouble("longitude", Double.NaN)
        if (!lat.isFinite() || !lon.isFinite()) return null
        val resolvedName = first.optString("name", city)
        val country = first.optString("country_code", "")
        val wxJson = httpGet("https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon&current=temperature_2m,apparent_temperature,weather_code,wind_speed_10m&timezone=auto")
            ?: return null
        val current = runCatching { JSONObject(wxJson).optJSONObject("current") }.getOrNull() ?: return null
        val temp = current.optDouble("temperature_2m", Double.NaN)
        if (!temp.isFinite()) return null
        val feels = current.optDouble("apparent_temperature", temp)
        val wind = current.optDouble("wind_speed_10m", 0.0)
        val tempStr = "${"%.1f".format(Locale.ROOT, temp)}°C"
        val locLabel = if (country.isNotBlank()) "$resolvedName, $country" else resolvedName
        val sub = if (german) {
            "$locLabel · Gefühlt ${"%.1f".format(Locale.ROOT, feels)}°C · Wind ${"%.0f".format(Locale.ROOT, wind)} km/h"
        } else {
            "$locLabel · Feels ${"%.1f".format(Locale.ROOT, feels)}°C · Wind ${"%.0f".format(Locale.ROOT, wind)} km/h"
        }
        return UniversalSearchItem(
            id = "instant:weather:${resolvedName.lowercase(Locale.ROOT)}",
            kind = SearchResultKind.INSTANT_ANSWER,
            scope = SearchScope.SYSTEM,
            title = "$resolvedName: $tempStr",
            subtitle = sub,
            badge = if (german) "Wetter" else "Weather",
            iconKey = "system",
            baseScore = 138.0,
            onPrimaryAction = { onCopyText("$resolvedName $tempStr") },
        )
    }

    private suspend fun fetchLiveFx(query: String): UniversalSearchItem? {
        val match = FX_RE.matchEntire(query) ?: return null
        val amount = match.groupValues[1].replace(',', '.').toDoubleOrNull() ?: return null
        val from = normalizeCurrency(match.groupValues[2])
        val to = normalizeCurrency(match.groupValues[3])
        if (from == to) return null
        val fxJson = httpGet("https://api.frankfurter.app/latest?amount=$amount&from=$from&to=$to") ?: return null
        val rate = runCatching { JSONObject(fxJson).optJSONObject("rates")?.optDouble(to, Double.NaN) }.getOrNull()
        if (rate == null || !rate.isFinite()) return null
        val fmt = DecimalFormat("#,##0.00", DecimalFormatSymbols(if (german) Locale.GERMANY else Locale.US))
        val valueStr = "${fmt.format(rate)} $to"
        return UniversalSearchItem(
            id = "instant:fx:$from:$to:$amount",
            kind = SearchResultKind.INSTANT_ANSWER,
            scope = SearchScope.SYSTEM,
            title = valueStr,
            subtitle = if (german) "$amount $from → $to · Live-Kurs (Frankfurter)" else "$amount $from → $to · Live rate (Frankfurter)",
            badge = "FX Live",
            iconKey = "finance",
            baseScore = 139.0,
            onPrimaryAction = { onCopyText(fmt.format(rate)) },
        )
    }

    private suspend fun fetchDefinition(query: String): UniversalSearchItem? {
        val match = DEFINE_RE.matchEntire(query) ?: return null
        val word = match.groupValues[1].trim()
        if (word.length < 2 || word.contains(' ')) return null
        val encoded = URLEncoder.encode(word.lowercase(Locale.ROOT), StandardCharsets.UTF_8.name())
        val raw = httpGet("https://api.dictionaryapi.dev/api/v2/entries/en/$encoded") ?: return null
        val defText = runCatching {
            val arr = JSONArray(raw)
            val meaning = arr.optJSONObject(0)?.optJSONArray("meanings")?.optJSONObject(0)
            val part = meaning?.optString("partOfSpeech", "").orEmpty()
            val def = meaning?.optJSONArray("definitions")?.optJSONObject(0)?.optString("definition", "").orEmpty()
            if (def.isBlank()) null else if (part.isNotBlank()) "($part) $def" else def
        }.getOrNull() ?: return null
        return UniversalSearchItem(
            id = "instant:dict:${word.lowercase(Locale.ROOT)}",
            kind = SearchResultKind.INSTANT_ANSWER,
            scope = SearchScope.SYSTEM,
            title = word.replaceFirstChar { it.uppercase(Locale.ROOT) },
            subtitle = defText,
            badge = if (german) "Wörterbuch" else "Dictionary",
            iconKey = "document",
            baseScore = 134.0,
            onPrimaryAction = { onCopyText("$word: $defText") },
        )
    }

    private fun normalizeCurrency(raw: String): String = when (raw.lowercase(Locale.ROOT)) {
        "€" -> "EUR"
        "$" -> "USD"
        "£" -> "GBP"
        else -> raw.uppercase(Locale.ROOT)
    }

    companion object {
        const val DEFAULT_CACHE_TTL_MS = 15L * 60L * 1000L
        private val WEATHER_RE = Regex("""^(?:weather|wetter)\s+(?:in\s+)?(.+)$""", RegexOption.IGNORE_CASE)
        private val FX_RE = Regex(
            """^\s*(-?\d+(?:[.,]\d+)?)\s*(eur|€|usd|\$|gbp|£|chf|jpy|cad|aud|pln|sek|nok|dkk)\s+(?:in|to|nach|zu|=)\s*(eur|€|usd|\$|gbp|£|chf|jpy|cad|aud|pln|sek|nok|dkk)\s*$""",
            RegexOption.IGNORE_CASE,
        )
        private val DEFINE_RE = Regex("""^(?:define|definition|meaning|bedeutung|was ist)\s+([a-zA-ZäöüÄÖÜß-]+)$""", RegexOption.IGNORE_CASE)

        suspend fun defaultHttpGet(urlStr: String): String? = withContext(Dispatchers.IO) {
            runCatching {
                val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 1_800
                    readTimeout = 1_800
                    requestMethod = "GET"
                    setRequestProperty("Accept", "application/json")
                    setRequestProperty("User-Agent", "FaserF-UniversalSearch/12.7")
                }
                try {
                    if (conn.responseCode in 200..299) {
                        conn.inputStream.bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
                    } else {
                        null
                    }
                } finally {
                    conn.disconnect()
                }
            }.getOrNull()
        }
    }
}
