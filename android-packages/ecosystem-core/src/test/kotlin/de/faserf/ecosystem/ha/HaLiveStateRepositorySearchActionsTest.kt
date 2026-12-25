// SPDX-License-Identifier: MIT
package de.faserf.ecosystem.ha

import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HaLiveStateRepositorySearchActionsTest {
    @Test
    fun interactiveDeviceDomainsExcludeAutomationsScenesAndScripts() {
        val domains = HaLiveStateRepository.INTERACTIVE_DEVICE_DOMAINS
        assertTrue("light" in domains)
        assertTrue("switch" in domains)
        assertTrue("fan" in domains)
        assertTrue("cover" in domains)
        assertTrue("climate" in domains)
        assertTrue("media_player" in domains)
        assertTrue("lock" in domains)
        assertTrue("vacuum" in domains)
        assertFalse("automation" in domains)
        assertFalse("scene" in domains)
        assertFalse("script" in domains)
    }

    @Test
    fun parsesRichAttributesForLightClimateCoverAndMedia() {
        val light = JSONObject()
            .put("entity_id", "light.tv_leds")
            .put("state", "on")
            .put("attributes", JSONObject().put("friendly_name", "Fernseher LEDs").put("brightness", 153).put("area_name", "Wohnzimmer"))
        val parsedLight = HaLiveStateRepository.parseEntity(light)!!
        assertEquals("Wohnzimmer", parsedLight.areaName)
        assertEquals("60%", parsedLight.detail)

        val climate = JSONObject()
            .put("entity_id", "climate.living")
            .put("state", "heat")
            .put("attributes", JSONObject().put("friendly_name", "Heizung").put("current_temperature", 20.5).put("temperature", 22.0))
        val parsedClimate = HaLiveStateRepository.parseEntity(climate)!!
        assertEquals(22.0, parsedClimate.targetTemp ?: 0.0, 0.01)
        assertEquals("20.5", parsedClimate.currentTemp)

        val cover = JSONObject()
            .put("entity_id", "cover.blinds")
            .put("state", "open")
            .put("attributes", JSONObject().put("friendly_name", "Rollo").put("current_position", 80))
        val parsedCover = HaLiveStateRepository.parseEntity(cover)!!
        assertEquals(80, parsedCover.coverPosition)
        assertEquals("80% · OPEN", parsedCover.detail)

        val media = JSONObject()
            .put("entity_id", "media_player.tv")
            .put("state", "playing")
            .put("attributes", JSONObject().put("friendly_name", "TV").put("media_title", "Dune").put("is_volume_muted", true))
        val parsedMedia = HaLiveStateRepository.parseEntity(media)!!
        assertEquals("Dune", parsedMedia.mediaTitle)
        assertTrue(parsedMedia.isMuted)
    }

    @Test
    fun optimisticToggleAndRollbackOnHttpError() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val repo = HaLiveStateRepository(cacheFile = null, http = OkHttpClient(), networkAvailableProvider = { true })
            repo.configure(server.url("/").toString().trimEnd('/'), "test-token")
            repo.applyStatesArray(
                JSONArray().put(
                    JSONObject()
                        .put("entity_id", "light.tv_leds")
                        .put("state", "off")
                        .put("attributes", JSONObject().put("friendly_name", "Fernseher LEDs")),
                ),
            )

            server.enqueue(MockResponse().setResponseCode(200).setBody("[]"))
            assertTrue(repo.toggle("light.tv_leds"))
            assertEquals("on", repo.state.value.entities.first { it.entityId == "light.tv_leds" }.state)
            val req = server.takeRequest()
            assertEquals("/api/services/light/toggle", req.path)

            server.enqueue(MockResponse().setResponseCode(500))
            assertFalse(repo.toggle("light.tv_leds"))
            assertEquals("on", repo.state.value.entities.first { it.entityId == "light.tv_leds" }.state)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun setLightBrightnessSendsBrightnessPctAndUpdatesOptimistically() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val repo = HaLiveStateRepository(cacheFile = null, http = OkHttpClient(), networkAvailableProvider = { true })
            repo.configure(server.url("/").toString().trimEnd('/'), "test-token")
            repo.applyStatesArray(
                JSONArray().put(
                    JSONObject()
                        .put("entity_id", "light.desk")
                        .put("state", "on")
                        .put("attributes", JSONObject().put("friendly_name", "Desk").put("brightness", 50)),
                ),
            )
            server.enqueue(MockResponse().setResponseCode(200).setBody("[]"))
            assertTrue(repo.setLightBrightness("light.desk", 75))
            val entity = repo.state.value.entities.first { it.entityId == "light.desk" }
            assertEquals("75%", entity.detail)
            val body = JSONObject(server.takeRequest().body.readUtf8())
            assertEquals(75, body.getInt("brightness_pct"))
        } finally {
            server.shutdown()
        }
    }
}
