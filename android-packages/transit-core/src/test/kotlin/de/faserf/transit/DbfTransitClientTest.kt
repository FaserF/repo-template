// SPDX-License-Identifier: MIT
package de.faserf.transit

import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class DbfTransitClientTest {
    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun unconfiguredClientFailsWithNotConfiguredException() = runTest {
        val client = DbfTransitClient(baseUrlProvider = { "   " })
        assertFalse(client.isConfigured())
        val result = client.fetchDepartures("Zorneding")
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull() is TransitNotConfiguredException)
        val geo = client.fetchNearbyStations(48.088, 11.829)
        assertTrue(geo.isFailure)
        assertTrue(geo.exceptionOrNull() is TransitNotConfiguredException)
    }

    @Test
    fun resolvesAmbiguousStationAndParsesIrisBoard() = runTest {
        server.enqueue(
            MockResponse().setResponseCode(300).setBody(
                """{"api_version":"2.06","candidates":[{"code":"MZO","name":"Zorneding"}],"error":"ambiguous station code/name"}""",
            ),
        )
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """
                {
                  "departures": [
                    {
                      "train": "S S6",
                      "destination": "Tutzing",
                      "platform": "5",
                      "scheduledPlatform": "4",
                      "scheduledDeparture": "08:02",
                      "delayDeparture": 4,
                      "isCancelled": 0,
                      "via": ["Baldham", "München Ost"],
                      "messages": {"delay": ["Verspätung aus vorheriger Fahrt"], "qos": []}
                    }
                  ]
                }
                """.trimIndent(),
            ),
        )
        val client = DbfTransitClient(baseUrlProvider = { server.url("").toString() })
        val board = client.fetchDepartures("Zorneding", limit = 6).getOrThrow()

        assertEquals("Zorneding", board.station)
        assertEquals("MZO", board.resolvedCode)
        assertEquals(1, board.departures.size)
        val dep = board.departures.first()
        assertEquals("S6", dep.train)
        assertEquals("Tutzing", dep.destination)
        assertEquals("5", dep.platform)
        assertEquals("4", dep.scheduledPlatform)
        assertTrue(dep.platformChanged)
        assertEquals(4, dep.delayDepartureMinutes)
        assertEquals(listOf("Verspätung aus vorheriger Fahrt"), dep.messages)

        val req1 = server.takeRequest()
        assertTrue(req1.path!!.startsWith("/Zorneding.json"))
        val req2 = server.takeRequest()
        assertTrue(req2.path!!.startsWith("/MZO.json"))
    }

    @Test
    fun parsesEfaMvvPayload() = runTest {
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """
                {
                  "departures": [
                    {
                      "line": "S6",
                      "countdown": "12",
                      "datetime": 1798515720,
                      "sched_datetime": 1798515720,
                      "delay": "2",
                      "destination": "Tutzing",
                      "hints": ["Linie S6: Teilstrecke nur 2.Kl."],
                      "is_cancelled": 0,
                      "platform": "SEinw",
                      "platform_name": "5",
                      "train_no": "6612",
                      "type": "S-Bahn",
                      "next_route": [{"name": "Baldham"}, {"name": "Vaterstetten"}]
                    }
                  ]
                }
                """.trimIndent(),
            ),
        )
        val client = DbfTransitClient(
            baseUrlProvider = { server.url("").toString() },
            defaultDataSourceProvider = { "efa=MVV" },
        )
        val board = client.fetchDepartures("Zorneding", limit = 4).getOrThrow()
        assertEquals("efa=MVV", board.dataSourceUsed)
        assertEquals(1, board.departures.size)
        val dep = board.departures.first()
        assertEquals("S6", dep.train)
        assertEquals(12, dep.minutesUntilDeparture)
        assertEquals(2, dep.delayDepartureMinutes)
        assertEquals("5", dep.platform)
        assertEquals(listOf("Baldham", "Vaterstetten"), dep.via)
        assertEquals(listOf("Linie S6: Teilstrecke nur 2.Kl."), dep.messages)
        assertEquals("6612", dep.trainNumber)
        assertTrue(server.takeRequest().path!!.contains("efa=MVV"))
    }

    @Test
    fun geolocationUsesPostConvertsKmToMetersAndDeduplicates() = runTest {
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """
                {
                  "candidates": [
                    {"distance": 0.312, "eva": 8006671, "hafas": "ÖBB", "name": "Zorneding"},
                    {"distance": 0.3124, "ds100": "MZO", "eva": 8006671, "hafas": 0, "lat": 48.0896, "lon": 11.8325, "name": "Zorneding"},
                    {"distance": 2.696, "ds100": "MEGL", "eva": 8001682, "hafas": 0, "lat": 48.0823, "lon": 11.8643, "name": "Eglharting"}
                  ]
                }
                """.trimIndent(),
            ),
        )
        val client = DbfTransitClient(baseUrlProvider = { server.url("").toString() })
        val stations = client.fetchNearbyStations(48.088, 11.829).getOrThrow()

        val req = server.takeRequest()
        assertEquals("POST", req.method)
        assertEquals("/_geolocation", req.path)
        val body = req.body.readUtf8()
        assertTrue(body.contains("lat=48.088"))
        assertTrue(body.contains("lon=11.829"))

        assertEquals(2, stations.size)
        assertEquals("Zorneding", stations[0].name)
        assertEquals("MZO", stations[0].ds100)
        assertFalse(stations[0].isHafas)
        assertEquals(312, stations[0].distanceMeters)
        assertEquals(4, stations[0].walkMinutes)
        assertEquals("Eglharting", stations[1].name)
        assertEquals(2696, stations[1].distanceMeters)
    }
}
