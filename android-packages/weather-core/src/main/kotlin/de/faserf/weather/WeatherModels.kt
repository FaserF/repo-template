// SPDX-License-Identifier: MIT
package de.faserf.weather

import kotlin.math.roundToInt
import org.json.JSONObject

data class WeatherLocation(
    val latitude: Double,
    val longitude: Double,
    val name: String,
    val fahrenheit: Boolean = false,
)

data class HourlyWeatherSlot(
    val hourLabel: String,
    val temperature: Int,
    val code: Int,
    val precipProbPct: Int = 0,
) {
    val condition: WeatherCondition get() = WeatherCondition.fromCode(code)
}

data class WeatherReading(
    val temperature: Int,
    val code: Int,
    val isDay: Boolean = true,
    val apparentTemp: Int? = null,
    val highTemp: Int? = null,
    val lowTemp: Int? = null,
    val humidityPct: Int? = null,
    val windKmh: Int? = null,
    val uvIndex: Float? = null,
    val aqiEuropean: Int? = null,
    val precipProbNextHour: Int? = null,
    val sunriseIso: String = "",
    val sunsetIso: String = "",
    val hourlySlots: List<HourlyWeatherSlot> = emptyList(),
    val derivedWarning: String = "",
) {
    val condition: WeatherCondition get() = WeatherCondition.fromCode(code)
}

enum class WeatherCondition(val label: String) {
    Clear("Clear"),
    PartlyCloudy("Partly cloudy"),
    Overcast("Overcast"),
    Fog("Fog"),
    Drizzle("Drizzle"),
    Rain("Rain"),
    Snow("Snow"),
    Thunderstorm("Thunderstorm"),
    Unknown("Weather"),
    ;

    companion object {
        /** Open-Meteo WMO condition codes; unfamiliar codes do not imply clear weather. */
        fun fromCode(code: Int): WeatherCondition = when (code) {
            0, 1 -> Clear
            2 -> PartlyCloudy
            3 -> Overcast
            45, 48 -> Fog
            51, 53, 55, 56, 57 -> Drizzle
            61, 63, 65, 66, 67, 80, 81, 82 -> Rain
            71, 73, 75, 77, 85, 86 -> Snow
            95, 96, 97, 99 -> Thunderstorm
            else -> Unknown
        }
    }
}

data class PlaceResult(
    val name: String,
    val region: String,
    val latitude: Double,
    val longitude: Double,
)

/** Open-Meteo response parsers and warning rules shared across Cevlon clients and Hub. */
object OpenMeteoParsers {
    fun parseConditions(current: JSONObject): WeatherReading {
        val temperature = current.getDouble("temperature_2m")
        require(temperature.isFinite() && temperature >= Int.MIN_VALUE && temperature <= Int.MAX_VALUE) {
            "Weather returned an invalid temperature"
        }
        val daylight = current.getDouble("is_day")
        require(daylight == 0.0 || daylight == 1.0) { "Weather returned an invalid day/night value" }
        val code = current.getDouble("weather_code")
        require(code.isFinite() && code >= Int.MIN_VALUE && code <= Int.MAX_VALUE && code % 1.0 == 0.0) {
            "Weather returned an invalid condition"
        }
        return WeatherReading(
            temperature = temperature.roundToInt(),
            code = code.toInt(),
            isDay = daylight == 1.0,
            apparentTemp = current.optDouble("apparent_temperature", Double.NaN).takeIf(Double::isFinite)?.roundToInt(),
            humidityPct = current.optDouble("relative_humidity_2m", Double.NaN).takeIf(Double::isFinite)?.roundToInt(),
            windKmh = current.optDouble("wind_speed_10m", Double.NaN).takeIf(Double::isFinite)?.roundToInt(),
        )
    }

    fun parseExtendedConditions(
        root: JSONObject,
        aqiEuropean: Int? = null,
        fahrenheit: Boolean = false,
    ): WeatherReading {
        val current = root.getJSONObject("current")
        val base = parseConditions(current)
        val currentTimePrefix = current.optString("time").take(13)
        val daily = root.optJSONObject("daily")
        val high = daily?.optJSONArray("temperature_2m_max")?.optDouble(0, Double.NaN)?.takeIf(Double::isFinite)?.roundToInt()
        val low = daily?.optJSONArray("temperature_2m_min")?.optDouble(0, Double.NaN)?.takeIf(Double::isFinite)?.roundToInt()
        val uv = daily?.optJSONArray("uv_index_max")?.optDouble(0, Double.NaN)?.takeIf(Double::isFinite)?.toFloat()
        val sunrise = daily?.optJSONArray("sunrise")?.optString(0).orEmpty()
        val sunset = daily?.optJSONArray("sunset")?.optString(0).orEmpty()

        val hourly = root.optJSONObject("hourly")
        val times = hourly?.optJSONArray("time")
        val temps = hourly?.optJSONArray("temperature_2m")
        val probs = hourly?.optJSONArray("precipitation_probability")
        val codes = hourly?.optJSONArray("weather_code")
        val slots = mutableListOf<HourlyWeatherSlot>()
        if (times != null && temps != null) {
            var startIdx = 0
            if (currentTimePrefix.length == 13) {
                for (i in 0 until times.length()) {
                    if (times.optString(i).startsWith(currentTimePrefix)) {
                        startIdx = i
                        break
                    }
                }
            }
            val endIdx = minOf(times.length(), startIdx + 12)
            for (i in startIdx until endIdx) {
                val t = temps.optDouble(i, Double.NaN).takeIf(Double::isFinite)?.roundToInt() ?: continue
                val hour = times.optString(i).substringAfter('T', "").take(5).ifBlank { "+${i - startIdx}h" }
                val prob = probs?.optInt(i, 0)?.coerceIn(0, 100) ?: 0
                val c = codes?.optInt(i, base.code) ?: base.code
                slots.add(HourlyWeatherSlot(hourLabel = hour, temperature = t, code = c, precipProbPct = prob))
            }
        }
        val precipNext = slots.getOrNull(1)?.precipProbPct ?: slots.firstOrNull()?.precipProbPct
        val warning = deriveWeatherWarning(base.temperature, base.code, uv, aqiEuropean, precipNext, fahrenheit)
        return base.copy(
            highTemp = high,
            lowTemp = low,
            uvIndex = uv,
            aqiEuropean = aqiEuropean,
            precipProbNextHour = precipNext,
            sunriseIso = sunrise,
            sunsetIso = sunset,
            hourlySlots = slots,
            derivedWarning = warning,
        )
    }

    fun deriveWeatherWarning(
        temp: Int,
        code: Int,
        uv: Float?,
        aqi: Int?,
        precipNextHour: Int?,
        fahrenheit: Boolean,
    ): String {
        val freezeThresh = if (fahrenheit) 32 else 0
        val heatThresh = if (fahrenheit) 95 else 35
        return when {
            code in setOf(95, 96, 97, 99) -> "Thunderstorm alert"
            code in setOf(65, 67, 82) -> "Heavy rain warning"
            (precipNextHour ?: 0) >= 75 -> "Rain expected (${precipNextHour}%)"
            temp <= freezeThresh -> "Frost warning ($temp°)"
            temp >= heatThresh -> "Heat warning ($temp°)"
            (aqi ?: 0) >= 75 -> "Poor air quality (AQI $aqi)"
            (uv ?: 0f) >= 8f -> "High UV (${uv?.roundToInt()})"
            else -> ""
        }
    }
}
