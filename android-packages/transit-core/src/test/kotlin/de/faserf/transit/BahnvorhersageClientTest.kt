// SPDX-License-Identifier: MIT
package de.faserf.transit

import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class BahnvorhersageClientTest {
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
    fun unconfiguredClientFailsStrictly() = runTest {
        val client = BahnvorhersageClient(baseUrlProvider = { "" })
        assertFalse(client.isConfigured())
        val res = client.fetchJourneys(TransitConnectionQuery("Zorneding", "München Hbf"))
        assertTrue(res.isFailure)
        assertTrue(res.exceptionOrNull() is TransitNotConfiguredException)
    }

    @Test
    fun fetchesAndCachesStationList() = runTest {
        server.enqueue(
            MockResponse().setResponseCode(200).setBody("""{"stations":["München Hbf","Zorneding","Eglharting"]}"""),
        )
        var now = 1_000L
        val client = BahnvorhersageClient(baseUrlProvider = { server.url("").toString() }, nowMs = { now })

        val first = client.searchStations("zorn").getOrThrow()
        assertEquals(listOf("Zorneding"), first)
        now += 5_000L
        val second = client.searchStations("mün").getOrThrow()
        assertEquals(listOf("München Hbf"), second)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun parsesMultiLegJourneyWithTransferScoreAndDelayDistribution() = runTest {
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """
                [
                  {
                    "type": "journey",
                    "refreshToken": "tok-1",
                    "legs": [
                      {
                        "type": "leg",
                        "origin": {"id": "8006671", "name": "Zorneding"},
                        "destination": {"id": "8004158", "name": "München-Pasing"},
                        "departure": "2026-12-29T08:02:00+01:00",
                        "plannedDeparture": "2026-12-29T08:02:00+01:00",
                        "departurePlatform": "5",
                        "plannedDeparturePlatform": "5",
                        "arrival": "2026-12-29T08:38:00+01:00",
                        "plannedArrival": "2026-12-29T08:38:00+01:00",
                        "arrivalPlatform": "3",
                        "cancelled": false,
                        "direction": "Tutzing",
                        "line": {"name": "S6", "productName": "S", "isRegio": true, "operator": {"name": "S-Bahn München"}},
                        "remarks": [{"text": "nur 2. Klasse"}],
                        "departureDelayPrediction": {"offset": 1, "predictions": [0.05, 0.70, 0.15, 0.10]},
                        "stopovers": [
                          {"stop": {"id": "8006671", "name": "Zorneding"}, "departure": "2026-12-29T08:02:00+01:00", "cancelled": false}
                        ]
                      },
                      {
                        "type": "transfer",
                        "origin": {"id": "8004158", "name": "München-Pasing"},
                        "destination": {"id": "8004158", "name": "München-Pasing"},
                        "duration": "PT7M",
                        "transferScore": 0.8827,
                        "identicalPhysicalPlatform": false
                      },
                      {
                        "type": "leg",
                        "origin": {"id": "8004158", "name": "München-Pasing"},
                        "destination": {"id": "8000013", "name": "Augsburg Hbf"},
                        "departure": "2026-12-29T08:45:00+01:00",
                        "arrival": "2026-12-29T09:12:00+01:00",
                        "line": {"name": "ICE 690", "productName": "ICE", "isRegio": false}
                      }
                    ]
                  }
                ]
                """.trimIndent(),
            ),
        )
        val client = BahnvorhersageClient(baseUrlProvider = { server.url("").toString() })
        val journeys = client.fetchJourneys(
            TransitConnectionQuery("Zorneding", "Augsburg Hbf", dateTimeBerlin = "29.12.2026 08:00"),
        ).getOrThrow()

        val req = server.takeRequest()
        assertEquals("POST", req.method)
        assertEquals("/api/journeys", req.path)
        assertTrue(req.body.readUtf8().contains(""""start":"Zorneding""""))

        assertEquals(1, journeys.size)
        val j = journeys.first()
        assertEquals(1, j.transfersCount)
        assertEquals(0.8827, j.minTransferScore!!, 0.0001)
        assertEquals(TransitTransferRisk.SAFE, j.transferRisk)
        val firstLeg = j.firstLeg!!
        assertEquals("S6", firstLeg.lineName)
        assertNotNull(firstLeg.departureDelayPrediction)
        assertEquals(0.10, firstLeg.departureDelayPrediction!!.probabilityAtLeast(2), 0.001)
        assertEquals(7, j.transferLegs.first().transferDurationMinutes)
    }

    @Test
    fun surfacesApiErrorMessageOn500() = runTest {
        server.enqueue(MockResponse().setResponseCode(500).setBody("""{"error":"DB-Rate-Limit"}"""))
        val client = BahnvorhersageClient(baseUrlProvider = { server.url("").toString() })
        val res = client.fetchJourneys(TransitConnectionQuery("Zorneding", "München Hbf", "29.12.2026 08:00"))
        assertTrue(res.isFailure)
        assertEquals("DB-Rate-Limit", res.exceptionOrNull()?.message)
    }
}
