// SPDX-License-Identifier: MIT
package de.faserf.integration

import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IntegrationCoreTest {
    @Test
    fun resolveConnectionModeCoversAllCases() {
        assertEquals(ConnectionMode.UNCONFIGURED, resolveConnectionMode("", "", false))
        assertEquals(ConnectionMode.DIRECT, resolveConnectionMode("https://example.invalid", "", false))
        assertEquals(ConnectionMode.HA_BRIDGE, resolveConnectionMode("", "https://ha.example.invalid", true))
        assertEquals(ConnectionMode.HYBRID, resolveConnectionMode("https://example.invalid", "https://ha.example.invalid", true))
        assertEquals(ConnectionMode.UNCONFIGURED, resolveConnectionMode("ftp://bad", "https://ha.example.invalid", false))
    }

    @Test
    fun haPanelAuthBridgeBuildsSpecAndCallsService() = runTest {
        val server = MockWebServer()
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"message":"API running."}"""))
        server.enqueue(MockResponse().setResponseCode(200).setBody("""[]"""))
        server.start()
        try {
            val bridge = HaPanelAuthBridge(
                haBaseUrlProvider = { server.url("/").toString() },
                haTokenProvider = { "test-token" },
            )
            val spec = bridge.buildPanelLaunchSpec("/finance-hub", "Finance Hub")
            assertNotNull(spec)
            assertTrue(spec!!.url.endsWith("/finance-hub"))
            assertEquals("Bearer test-token", spec.authHeaders["Authorization"])

            val health = bridge.pingHealth()
            assertEquals(HealthStatus.OK, health.status)

            val res = bridge.callService("openwrt", "wake_on_lan")
            assertTrue(res.isSuccess)
            val req1 = server.takeRequest()
            val req2 = server.takeRequest()
            assertEquals("Bearer test-token", req1.getHeader("Authorization"))
            assertEquals("/api/services/openwrt/wake_on_lan", req2.path)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun integrationIdExposesCanonicalPluginAndFeatureMappings() {
        assertEquals("paperless", IntegrationId.PAPERLESS_NGX.pluginSlug)
        assertEquals("dbf-transit", IntegrationId.DBF.pluginSlug)
        assertEquals("dbf", IntegrationId.DBF.featureId)
        assertEquals("finance-hub", IntegrationId.FINANCE_HUB.pluginSlug)
        assertTrue(IntegrationId.TAILSCALE.storeUrl().endsWith("/store/tailscale/"))
        assertTrue(IntegrationId.TAILSCALE.myUrl().contains("?redirect=plugin&slug=tailscale"))
    }
}
