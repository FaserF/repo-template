// SPDX-License-Identifier: MIT
package de.faserf.weather

import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WeatherCoreTest {
    @Test
    fun parsesForecastAndCachesResult() = runTest {
        val server = MockWebServer()
        server.enqueue(
            MockResponse().setBody(
                """
                {
                  "current": {"time": "2026-12-28T10:00", "temperature_2m": 12.4, "apparent_temperature": 11.1, "relative_humidity_2m": 60, "wind_speed_10m": 14.2, "weather_code": 61, "is_day": 1},
                  "daily": {"temperature_2m_max": [15.0], "temperature_2m_min": [7.0], "sunrise": ["2026-12-28T08:15"], "sunset": ["2026-12-28T16:30"], "uv_index_max": [1.5]},
                  "hourly": {"time": ["2026-12-28T10:00", "2026-12-28T11:00"], "temperature_2m": [12.4, 13.0], "precipitation_probability": [40, 80], "weather_code": [61, 61]}
                }
                """.trimIndent(),
            ),
        )
        server.enqueue(MockResponse().setBody("""{"current": {"european_aqi": 32}}"""))
        server.start()
        try {
            val client = OpenMeteoClient(
                client = OkHttpClient(),
                geocodingBaseUrl = server.url("/search").toString(),
                forecastBaseUrl = server.url("/forecast").toString(),
                airQualityBaseUrl = server.url("/air").toString(),
            )
            val loc = WeatherLocation(52.52, 13.405, "Berlin")
            val first = client.conditions(loc)
            val second = client.conditions(loc)
            assertEquals(12, first.temperature)
            assertEquals(WeatherCondition.Rain, first.condition)
            assertEquals(32, first.aqiEuropean)
            assertTrue(first.derivedWarning.contains("Rain expected"))
            assertEquals(first, second)
            assertEquals(2, server.requestCount)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun searchParsesPlacesAndRejectsShortQueries() = runTest {
        val server = MockWebServer()
        server.enqueue(
            MockResponse().setBody(
                """{"results":[{"name":"Munich","admin1":"Bavaria","country":"Germany","latitude":48.137,"longitude":11.576}]}""",
            ),
        )
        server.start()
        try {
            val client = OpenMeteoClient(
                client = OkHttpClient(),
                geocodingBaseUrl = server.url("/search").toString(),
            )
            val places = client.search("Munich")
            assertEquals(1, places.size)
            assertEquals("Bavaria, Germany", places[0].region)
            assertTrue(runCatching { client.search("M") }.isFailure)
        } finally {
            server.shutdown()
        }
    }
}
