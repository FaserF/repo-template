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

class UnifiedTransitRepositoryTest {
    private lateinit var dbfServer: MockWebServer
    private lateinit var bvServer: MockWebServer

    @Before
    fun setUp() {
        dbfServer = MockWebServer().also(MockWebServer::start)
        bvServer = MockWebServer().also(MockWebServer::start)
    }

    @After
    fun tearDown() {
        dbfServer.shutdown()
        bvServer.shutdown()
    }

    @Test
    fun neitherConfiguredReportsUnavailable() = runTest {
        val repo = UnifiedTransitRepository(
            dbfClient = DbfTransitClient({ "" }),
            bahnvorhersageClient = BahnvorhersageClient({ "" }),
        )
        assertFalse(repo.capabilities().isConfigured)
        assertTrue(repo.loadLiveBoard("Zorneding").isFailure)
        assertTrue(repo.planJourneys(TransitConnectionQuery("Zorneding", "München Hbf")).isFailure)
    }

    @Test
    fun consolidatesBahnvorhersageJourneyWithLiveDbfLegOneOverlay() = runTest {
        bvServer.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """
                [
                  {
                    "legs": [
                      {
                        "type": "leg",
                        "origin": {"name": "Zorneding"},
                        "destination": {"name": "München Hbf (tief)"},
                        "departure": "2026-12-29T08:02:00+01:00",
                        "plannedDeparture": "2026-12-29T08:02:00+01:00",
                        "departurePlatform": "5",
                        "plannedDeparturePlatform": "5",
                        "direction": "Tutzing",
                        "line": {"name": "S6", "productName": "S"}
                      }
                    ]
                  }
                ]
                """.trimIndent(),
            ),
        )
        dbfServer.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """
                {
                  "departures": [
                    {
                      "train": "S S6",
                      "destination": "Tutzing",
                      "platform": "4",
                      "scheduledPlatform": "5",
                      "scheduledDeparture": "08:02",
                      "delayDeparture": 6,
                      "isCancelled": 0,
                      "messages": {"delay": ["Signalstörung"], "qos": []}
                    }
                  ]
                }
                """.trimIndent(),
            ),
        )
        val repo = UnifiedTransitRepository(
            dbfClient = DbfTransitClient({ dbfServer.url("").toString() }),
            bahnvorhersageClient = BahnvorhersageClient({ bvServer.url("").toString() }),
        )
        assertTrue(repo.capabilities().isConfigured)
        assertTrue(repo.capabilities().hasGeolocation)
        assertTrue(repo.capabilities().hasJourneyPlanning)

        val journeys = repo.planJourneys(TransitConnectionQuery("Zorneding", "München Hbf", "29.12.2026 08:00")).getOrThrow()
        assertEquals(1, journeys.size)
        val journey = journeys.first()
        assertTrue(journey.hasLiveEnrichment)
        assertEquals(setOf(TransitProviderId.BAHNVORHERSAGE, TransitProviderId.DBF), journey.sources)
        val leg = journey.firstLeg!!
        assertEquals("4", leg.departurePlatform)
        assertEquals("5", leg.plannedDeparturePlatform)
        assertEquals(6, leg.liveDelayMinutes)
        assertTrue(leg.remarks.contains("Signalstörung"))
    }
}
