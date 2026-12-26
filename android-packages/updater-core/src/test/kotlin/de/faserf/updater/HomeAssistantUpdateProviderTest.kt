// SPDX-License-Identifier: MIT
package de.faserf.updater

import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class HomeAssistantUpdateProviderTest {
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
    fun parsesFeaturesSkipsLoopEntitiesAndDispatchesBackupAndSkipServices() = runTest {
        val statesJson = """
            [
              {
                "entity_id": "update.home_assistant_core_update",
                "state": "on",
                "attributes": {
                  "friendly_name": "Home Assistant Core",
                  "installed_version": "2026.11.0",
                  "latest_version": "2026.12.0",
                  "supported_features": 31,
                  "release_summary": "Big release",
                  "release_url": "https://example.org/ha",
                  "entity_picture": "/api/hassio/icon.png",
                  "in_progress": false
                }
              },
              {
                "entity_id": "update.tv_launcher_update",
                "state": "on",
                "attributes": {
                  "friendly_name": "TV Launcher",
                  "managed_by": "smarthome_launcher",
                  "installed_version": "1.0.0",
                  "latest_version": "1.1.0"
                }
              },
              {
                "entity_id": "update.excluded_sensor",
                "state": "on",
                "attributes": { "friendly_name": "Excluded" }
              }
            ]
        """.trimIndent()
        server.enqueue(MockResponse().setBody(statesJson).setResponseCode(200))
        server.enqueue(MockResponse().setBody("[]").setResponseCode(200))
        server.enqueue(MockResponse().setBody("[]").setResponseCode(200))
        server.enqueue(MockResponse().setBody("[]").setResponseCode(200))

        val base = server.url("").toString().trimEnd('/')
        val provider = HomeAssistantUpdateProvider(OkHttpClient()) {
            HaUpdateProviderConfig(
                haUrl = base,
                haToken = "test-token",
                backupBeforeUpdate = true,
                useWebSocket = false,
                entityExcludeGlobs = listOf("update.excluded_*"),
            )
        }

        val items = provider.checkUpdates(UpdateCheckContext())
        assertEquals(1, items.size)
        val core = items.first()
        assertEquals("update.home_assistant_core_update", core.id)
        assertTrue(core.supportsBackup)
        assertTrue(core.supportsReleaseNotes)
        assertTrue(core.supportsSpecificVersion)
        assertTrue(core.isHomeAssistantOrigin())
        assertEquals("$base/api/hassio/icon.png", core.iconUrl)
        assertEquals("Big release", provider.fetchReleaseNotes(core))

        val installRes = provider.installUpdate(core, backup = false, version = "2026.12.0")
        assertTrue(installRes.ok)
        server.takeRequest() // GET /api/states
        val installReq = server.takeRequest()
        assertEquals("/api/services/update/install", installReq.path)
        val installBody = installReq.body.readUtf8()
        assertTrue(installBody.contains("\"backup\":false"))
        assertTrue(installBody.contains("\"version\":\"2026.12.0\""))

        val skipRes = provider.skipUpdate(core)
        assertTrue(skipRes.ok)
        assertEquals("/api/services/update/skip", server.takeRequest().path)
        assertTrue(provider.clearSkip(core).ok)
        assertEquals("/api/services/update/clear_skip", server.takeRequest().path)
    }
}
