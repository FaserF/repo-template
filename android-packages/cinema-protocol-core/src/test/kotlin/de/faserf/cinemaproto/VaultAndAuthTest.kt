// SPDX-License-Identifier: MIT
package de.faserf.cinemaproto

import de.faserf.cinemaproto.vault.LanServerDiscovery
import de.faserf.cinemaproto.vault.MediaServerAuthClient
import de.faserf.cinemaproto.vault.MediaServerConfig
import de.faserf.cinemaproto.vault.MediaServerKind
import de.faserf.cinemaproto.vault.MediaServerVault
import de.faserf.cinemaproto.vault.PinHasher
import de.faserf.cinemaproto.vault.ServerFailoverSelector
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.TimeUnit

class VaultAndAuthTest {
    @Test
    fun `vault migrates legacy single url, redacts secrets, and round-trips json`() {
        val vault = MediaServerVault.migrateLegacySingleUrl(
            baseUrl = "https://cinema.example.com/",
            fallbackBaseUrl = "http://192.0.2.10:8096/",
            token = "super-secret-token-123",
            userId = "user-1",
            userName = "alex",
            name = "Home Server",
            kind = MediaServerKind.JELLYFIN,
        )
        val active = vault.activeServer!!
        assertEquals(listOf("https://cinema.example.com", "http://192.0.2.10:8096"), active.normalizedBaseUrls)
        assertFalse(active.toString().contains("super-secret-token-123"))
        assertTrue(active.toString().contains("<redacted>"))

        val second = MediaServerConfig(
            id = "emby-2",
            name = "Family Emby",
            kind = MediaServerKind.EMBY,
            baseUrls = listOf("https://emby.example.com"),
            userId = "u2",
            userName = "sam",
            token = "emby-tok",
            pinHash = PinHasher.hashPin("4321"),
        )
        val updated = vault.upsert(second, setActive = true)
        val restored = MediaServerVault.fromJsonString(updated.toJsonString())
        assertEquals(2, restored.servers.size)
        assertEquals("emby-2", restored.activeServerId)
        assertEquals(MediaServerKind.EMBY, restored.findByProfile("Family Emby")?.kind)
        assertTrue(PinHasher.verifyPin("4321", restored.findById("emby-2")?.pinHash))
        assertFalse(PinHasher.verifyPin("9999", restored.findById("emby-2")?.pinHash))
    }

    @Test
    fun `auth client handles AuthenticateByName, QuickConnect, and Public users`() = runTest {
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.path == "/Users/Public" -> MockResponse().setBody(
                    """[{"Id":"u1","Name":"Alice","HasPassword":true,"PrimaryImageTag":"tag1"}]""",
                )
                request.path == "/Users/AuthenticateByName" -> MockResponse().setBody(
                    """{"User":{"Id":"u1","Name":"Alice"},"AccessToken":"tok-abc","ServerId":"srv-1"}""",
                )
                request.path == "/QuickConnect/Enabled" -> MockResponse().setBody("true")
                request.path == "/QuickConnect/Initiate" -> MockResponse().setBody(
                    """{"Secret":"sec-1","Code":"123456","Authenticated":false}""",
                )
                request.path?.startsWith("/QuickConnect/Connect") == true -> MockResponse().setBody(
                    """{"Secret":"sec-1","Code":"123456","Authenticated":true}""",
                )
                request.path == "/Users/AuthenticateWithQuickConnect" -> MockResponse().setBody(
                    """{"User":{"Id":"u2","Name":"Bob"},"AccessToken":"tok-qc","ServerId":"srv-1"}""",
                )
                request.path == "/Users/Me" -> MockResponse().setResponseCode(404)
                request.path == "/Users" -> MockResponse().setBody(
                    """[
                        {"Id":"u-disabled","Name":"Old","Policy":{"IsDisabled":true,"IsAdministrator":true}},
                        {"Id":"u-user","Name":"Member","Policy":{"IsDisabled":false,"IsAdministrator":false}},
                        {"Id":"u-admin","Name":"Admin","Policy":{"IsDisabled":false,"IsAdministrator":true}}
                    ]""",
                )
                else -> MockResponse().setResponseCode(404)
            }
        }
        server.start()
        try {
            val base = server.url("/").toString().trimEnd('/')
            val client = MediaServerAuthClient(OkHttpClient(), clientName = "TestClient", deviceName = "JVM")

            val users = client.listPublicUsers(base, "dev-1")
            assertEquals(1, users.size)
            assertEquals("Alice", users.first().name)

            val session = client.authenticateByName(base, "Alice", "pw", "dev-1")
            assertEquals("tok-abc", session.accessToken)
            assertEquals("srv-1", session.serverId)

            assertTrue(client.isQuickConnectEnabled(base, "dev-1"))
            val qcInit = client.initiateQuickConnect(base, "dev-1")
            assertEquals("123456", qcInit.code)
            assertFalse(qcInit.authenticated)

            val qcPolled = client.pollQuickConnect(base, qcInit.secret, "dev-1")
            assertTrue(qcPolled.authenticated)

            val qcSession = client.authenticateWithQuickConnect(base, qcInit.secret, "dev-1")
            assertEquals("Bob", qcSession.userName)
            assertEquals("tok-qc", qcSession.accessToken)

            val resolvedUserId = client.resolveTokenUserId(base, "tok-api", "dev-1")
            assertEquals("u-admin", resolvedUserId)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `failover selector falls back from failing url to fastest healthy url`() = runTest {
        val badServer = MockWebServer()
        badServer.enqueue(MockResponse().setResponseCode(503))
        badServer.start()

        val slowServer = MockWebServer()
        slowServer.enqueue(
            MockResponse()
                .setBodyDelay(150, TimeUnit.MILLISECONDS)
                .setBody("""{"ServerName":"WAN","Id":"srv-1","Version":"10.10.3"}"""),
        )
        slowServer.start()

        val fastServer = MockWebServer()
        fastServer.enqueue(
            MockResponse()
                .setBody("""{"ServerName":"LAN","Id":"srv-1","Version":"10.10.3"}"""),
        )
        fastServer.start()

        try {
            val selector = ServerFailoverSelector(ServerFailoverSelector.defaultProbeClient(1_500))
            val best = selector.selectFastestHealthy(
                listOf(
                    badServer.url("/").toString(),
                    slowServer.url("/").toString(),
                    fastServer.url("/").toString(),
                ),
            )
            assertNotNull(best)
            assertEquals("LAN", best!!.serverName)
            assertTrue(best.healthy)
        } finally {
            badServer.shutdown()
            slowServer.shutdown()
            fastServer.shutdown()
        }
    }

    @Test
    fun `lan discovery parses jellyfin and emby udp json payloads`() {
        val jf = LanServerDiscovery.parseResponse(
            """{"Address":"http://192.0.2.5:8096/","Id":"jf-1","Name":"Living Room JF","EndpointAddress":"192.0.2.5"}""",
        )
        assertNotNull(jf)
        assertEquals(MediaServerKind.JELLYFIN, jf!!.kind)
        assertEquals("http://192.0.2.5:8096", jf.address)

        val emby = LanServerDiscovery.parseResponse(
            """{"Address":"http://192.0.2.6:8096","Id":"em-1","Name":"Media Emby","LocalAddress":"http://192.0.2.6:8096"}""",
            fallbackKind = MediaServerKind.EMBY,
        )
        assertNotNull(emby)
        assertEquals(MediaServerKind.EMBY, emby!!.kind)

        assertNull(LanServerDiscovery.parseResponse("not json"))
        assertEquals("Who is JellyfinServer?", LanServerDiscovery.probePayloadFor(MediaServerKind.JELLYFIN))
        assertEquals("Who is EmbyServer?", LanServerDiscovery.probePayloadFor(MediaServerKind.EMBY))
    }
}
