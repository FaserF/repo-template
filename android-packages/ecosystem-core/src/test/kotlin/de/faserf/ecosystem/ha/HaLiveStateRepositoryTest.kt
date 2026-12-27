// SPDX-License-Identifier: MIT
package de.faserf.ecosystem.ha

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HaLiveStateRepositoryTest {
    @Test
    fun filtersSupportedDomainsAndSkipsUnavailable() {
        val light = JSONObject()
            .put("entity_id", "light.living_room")
            .put("state", "on")
            .put("attributes", JSONObject().put("friendly_name", "Living Room").put("brightness", 128))
        val sensor = JSONObject()
            .put("entity_id", "sensor.uptime")
            .put("state", "42")
        val dead = JSONObject()
            .put("entity_id", "switch.broken")
            .put("state", "unavailable")

        val parsedLight = HaLiveStateRepository.parseEntity(light)
        assertEquals("light", parsedLight?.domain)
        assertEquals("50%", parsedLight?.detail)
        assertNull(HaLiveStateRepository.parseEntity(sensor))
        assertNull(HaLiveStateRepository.parseEntity(dead))
    }

    @Test
    fun appliesStatesArrayAndDeltaInPlace() {
        val repo = HaLiveStateRepository(cacheFile = null)
        val arr = JSONArray()
            .put(JSONObject().put("entity_id", "light.a").put("state", "off").put("attributes", JSONObject().put("friendly_name", "Alpha")))
            .put(JSONObject().put("entity_id", "switch.b").put("state", "on").put("attributes", JSONObject().put("friendly_name", "Beta")))
        repo.applyStatesArray(arr)
        assertEquals(2, repo.state.value.entities.size)

        repo.applyStateDelta(
            "light.a",
            JSONObject().put("entity_id", "light.a").put("state", "on").put("attributes", JSONObject().put("friendly_name", "Alpha")),
        )
        val alpha = repo.state.value.entities.first { it.entityId == "light.a" }
        assertEquals("on", alpha.state)
        assertTrue(repo.state.value.entities.first().state == "on")
    }

    @Test
    fun excludesHiddenDisabledRestoredAndGlobPatterns() {
        val repo = HaLiveStateRepository(cacheFile = null)
        val restored = JSONObject()
            .put("entity_id", "switch.old_orphan")
            .put("state", "on")
            .put("attributes", JSONObject().put("friendly_name", "Old Orphan").put("restored", true))
        assertNull(HaLiveStateRepository.parseEntity(restored))

        repo.applyAreaRegistryArray(JSONArray().put(JSONObject().put("area_id", "living").put("name", "Wohnzimmer")))
        repo.applyEntityRegistryArray(
            JSONArray()
                .put(JSONObject().put("entity_id", "light.visible").put("hidden_by", JSONObject.NULL).put("disabled_by", JSONObject.NULL).put("area_id", "living"))
                .put(JSONObject().put("entity_id", "light.user_hidden").put("hidden_by", "user").put("disabled_by", JSONObject.NULL))
                .put(JSONObject().put("entity_id", "light.group_member_hidden").put("hidden_by", "integration").put("disabled_by", JSONObject.NULL))
                .put(JSONObject().put("entity_id", "switch.disabled_one").put("hidden_by", JSONObject.NULL).put("disabled_by", "user")),
        )
        repo.applyStatesArray(
            JSONArray()
                .put(JSONObject().put("entity_id", "light.visible").put("state", "on").put("attributes", JSONObject().put("friendly_name", "Visible")))
                .put(JSONObject().put("entity_id", "light.user_hidden").put("state", "on").put("attributes", JSONObject().put("friendly_name", "Hidden")))
                .put(JSONObject().put("entity_id", "light.group_member_hidden").put("state", "on").put("attributes", JSONObject().put("friendly_name", "Group Member")))
                .put(JSONObject().put("entity_id", "switch.disabled_one").put("state", "on").put("attributes", JSONObject().put("friendly_name", "Disabled")))
                .put(JSONObject().put("entity_id", "switch.node_route_0").put("state", "on").put("attributes", JSONObject().put("friendly_name", "Route"))),
        )
        assertEquals(listOf("switch.node_route_0", "light.visible"), repo.state.value.entities.map { it.entityId })
        assertEquals("Wohnzimmer", repo.state.value.entities.first { it.entityId == "light.visible" }.areaName)

        repo.setExclusionConfig(listOf("switch.*_route_*"), includeHidden = false)
        assertEquals(listOf("light.visible"), repo.state.value.entities.map { it.entityId })

        repo.setExclusionConfig(listOf("switch.*_route_*"), includeHidden = true)
        assertEquals(
            setOf("light.visible", "light.user_hidden", "light.group_member_hidden", "switch.node_route_0"),
            repo.state.value.entities.map { it.entityId }.toSet(),
        )
    }
}
