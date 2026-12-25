// SPDX-License-Identifier: MIT
package de.faserf.integration.haapps

import de.faserf.integration.companion.CompanionCategory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HaAppEngineTest {

    @Test
    fun builtInCatalogContainsAll7RequestedAppsWithNoPrivateDomains() {
        val ids = HaAppBlueprintCatalog.builtIn.map { it.id }.toSet()
        assertEquals(
            setOf("finance_hub", "antigravity", "drillisch", "wikijs_pwa", "paperless_pwa", "komodo_pwa", "omniroute_pwa"),
            ids,
        )
        val raw = HaAppBlueprintCatalog.toJsonArray(HaAppBlueprintCatalog.builtIn).lowercase()
        assertFalse(raw.contains("fabiseitz.de"))
        assertFalse(raw.contains("tailnet"))
        assertFalse(raw.contains("100.64."))
        assertFalse(raw.contains("192.168."))
    }

    @Test
    fun parseAndMergeDiscoveredIngressApps() {
        val serverJson = """
            {
              "apps": [
                {
                  "id": "custom_addon",
                  "title": "Custom Addon",
                  "subtitle": "Supervisor Ingress add-on",
                  "category": "productivity",
                  "source": "ha_ingress",
                  "ha_panel_path": "custom-addon",
                  "ingress_slug": "custom_addon",
                  "entity_prefix": "custom_addon",
                  "controls": [{"id":"button.custom_sync","label":"Sync","domain":"button","service":"press","entity_id":"button.custom_sync"}]
                }
              ]
            }
        """.trimIndent()
        val discovered = HaAppBlueprintCatalog.parseDiscoveredAppsJson(serverJson)
        assertEquals(1, discovered.size)
        assertEquals(HaAppSource.HA_INGRESS, discovered[0].source)
        val merged = HaAppBlueprintCatalog.mergeBlueprints(discovered = discovered, disabledIds = setOf("wikijs_pwa"))
        assertNotNull(merged.firstOrNull { it.id == "custom_addon" })
        assertTrue(merged.none { it.id == "wikijs_pwa" })
    }

    @Test
    fun jsonRoundTripPreservesUserDefinedBlueprint() {
        val userApp = HaAppBlueprint(
            id = "solar_portal",
            title = "Solar Portal",
            subtitle = "Inverter telemetry",
            category = CompanionCategory.SMART_HOME,
            source = HaAppSource.HA_PANEL,
            iconKey = "bolt",
            haPanelPath = "solar-portal",
            entityMapping = HaEntityMapping(entityPrefix = "solar"),
            isUserDefined = true,
        )
        val decoded = HaAppBlueprintCatalog.fromJsonArray(HaAppBlueprintCatalog.toJsonArray(listOf(userApp)))
        assertEquals(1, decoded.size)
        assertEquals("solar_portal", decoded[0].id)
        assertEquals("solar-portal", decoded[0].haPanelPath)
        assertEquals("solar", decoded[0].entityMapping.entityPrefix)
        assertTrue(decoded[0].isUserDefined)
    }
}
