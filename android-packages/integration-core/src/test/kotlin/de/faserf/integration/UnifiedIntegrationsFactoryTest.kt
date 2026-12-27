// SPDX-License-Identifier: MIT
package de.faserf.integration

import de.faserf.integration.transit.TransitReachability
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UnifiedIntegrationsFactoryTest {
    @Test
    fun registryContainsAllThirteenCanonicalConnectors() {
        val registry = UnifiedIntegrationsFactory.buildRegistry()
        val all = registry.all()
        assertEquals(13, all.size)
        val registeredIds = all.map { it.id }.toSet()
        assertEquals(IntegrationId.entries.toSet(), registeredIds)
    }

    @Test
    fun directAndHaBridgeConnectorsReturnDetailSnapshots() = runTest {
        val server = MockWebServer()
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"ok":true}"""))
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"ok":true}"""))
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"message":"API running."}"""))
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"message":"API running."}"""))
        server.start()
        try {
            val base = server.url("/").toString().trimEnd('/')
            val haBridge = HaPanelAuthBridge(
                haBaseUrlProvider = { base },
                haTokenProvider = { "tok-test" },
            )
            val registry = UnifiedIntegrationsFactory.buildRegistry(
                configs = mapOf(
                    IntegrationId.PAPERLESS_NGX to IntegrationEndpointConfig(directUrl = base, apiKey = "pl-key"),
                    IntegrationId.PRIVATE_DNS to IntegrationEndpointConfig(localEnabled = true),
                ),
                haBridge = haBridge,
                availableHaDomains = setOf("finance_hub"),
            )
            val paperless = registry.get(IntegrationId.PAPERLESS_NGX)!!
            assertEquals(ConnectionMode.DIRECT, paperless.connectionMode)
            val detail = paperless.fetchDetailSnapshot()
            assertEquals(IntegrationId.PAPERLESS_NGX, detail.id)
            assertEquals(HealthStatus.OK, detail.status)
            assertTrue(detail.metrics.isNotEmpty())

            val finance = registry.get(IntegrationId.FINANCE_HUB)!!
            assertEquals(ConnectionMode.HA_BRIDGE, finance.connectionMode)
            val financeDetail = finance.fetchDetailSnapshot()
            assertEquals(HealthStatus.OK, financeDetail.status)

            val dns = registry.get(IntegrationId.PRIVATE_DNS)!!
            assertEquals(ConnectionMode.LOCAL_OS, dns.connectionMode)
            assertEquals(HealthStatus.OK, dns.healthCheck().status)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun commuteBufferComputesLeaveNowWithWeatherAndDelay() {
        val leaveNow = UnifiedIntegrationsFactory.computeCommuteBuffer(
            station = "Central",
            walkMinutes = 6,
            scheduledDepartureInMinutes = 8,
            delayMinutes = 2,
            rainProbabilityPct = 80,
        )
        assertEquals(4, leaveNow.weatherBufferMinutes)
        assertEquals(0, leaveNow.leaveInMinutes)
        assertEquals(TransitReachability.LEAVE_NOW, leaveNow.reachability)
        assertTrue(leaveNow.summary.contains("LEAVE_NOW"))

        val walk = UnifiedIntegrationsFactory.estimateStationWalkMinutes(400)
        assertEquals(5, walk)
    }
}
