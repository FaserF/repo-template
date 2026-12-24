// SPDX-License-Identifier: MIT
package de.faserf.integration.live

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveIntegrationSnapshotTest {

    private fun state(
        entityId: String,
        value: String,
        friendlyName: String = "",
        unit: String = "",
        extraAttrs: Map<String, Any> = emptyMap(),
    ): JSONObject {
        val attrs = JSONObject()
        if (friendlyName.isNotEmpty()) attrs.put("friendly_name", friendlyName)
        if (unit.isNotEmpty()) attrs.put("unit_of_measurement", unit)
        extraAttrs.forEach { (k, v) -> attrs.put(k, v) }
        return JSONObject()
            .put("entity_id", entityId)
            .put("state", value)
            .put("attributes", attrs)
    }

    @Test
    fun extractFromHaStatesMatchesAllSupportedIntegrations() {
        val states = JSONArray()
            .put(state("sensor.finance_net_worth", "42000", "Net Worth", "EUR"))
            .put(state("sensor.openwrt_connected_clients", "18", "Connected Clients"))
            .put(state("sensor.shield_dns_blocked_queries", "1240", "Blocked Queries"))
            .put(state("sensor.aegis_security_incidents", "2", "Security Incidents"))
            .put(state("sensor.paperless_document_count", "312", "Documents"))
            .put(state("sensor.tailscale_mesh_peers", "7", "Mesh Peers"))
            .put(
                state(
                    "weather.home",
                    "partlycloudy",
                    "Local Weather",
                    extraAttrs = mapOf("temperature" to 21, "temperature_unit" to "°C", "humidity" to 55, "wind_speed" to 12),
                ),
            )
            .put(
                state(
                    "calendar.family",
                    "on",
                    "Main Calendar",
                    extraAttrs = mapOf("message" to "Team Sync", "start_time" to "2026-12-25 10:00:00"),
                ),
            )
            .put(state("light.kitchen", "on", "Kitchen Light"))

        val snapshots = LiveIntegrationFormatter.extractFromHaStates(states, german = false)
        assertEquals(
            setOf("finance_hub", "openwrt", "shield_dns", "aegis_bot", "paperless_ngx", "tailscale", "weather", "calendar"),
            snapshots.keys,
        )
        assertEquals(LiveIntegrationHealth.OK, snapshots["finance_hub"]?.health)
        assertEquals("Net Worth: 42000 EUR", snapshots["finance_hub"]?.headline)
        assertEquals(LiveIntegrationHealth.WARN, snapshots["aegis_bot"]?.health)
        assertEquals("Warn", snapshots["aegis_bot"]?.badge)
        assertEquals("21°C · Partlycloudy", snapshots["weather"]?.headline)
        assertTrue(snapshots["weather"]?.metrics?.any { it.contains("55%") } == true)
        assertEquals("Team Sync", snapshots["calendar"]?.headline)
        assertEquals(IntegrationRoutingMode.HOME_ASSISTANT, snapshots["openwrt"]?.routingMode)
    }

    @Test
    fun formatHealthBadgeAndOfflineErrorStates() {
        assertEquals("OK", LiveIntegrationFormatter.formatHealthBadge(LiveIntegrationHealth.OK, german = false))
        assertEquals("Warnung", LiveIntegrationFormatter.formatHealthBadge(LiveIntegrationHealth.WARN, german = true))
        assertEquals("Fehler", LiveIntegrationFormatter.formatHealthBadge(LiveIntegrationHealth.ERROR, german = true))
        assertEquals("Offline", LiveIntegrationFormatter.formatHealthBadge(LiveIntegrationHealth.OFFLINE, german = false))

        val states = JSONArray()
            .put(state("sensor.router_wan_status", "unavailable", "WAN Status"))
            .put(state("sensor.aegis_status", "critical alert", "Aegis Status"))
        val snapshots = LiveIntegrationFormatter.extractFromHaStates(states, german = true)
        assertEquals(LiveIntegrationHealth.OFFLINE, snapshots["openwrt"]?.health)
        assertEquals("Offline", snapshots["openwrt"]?.badge)
        assertEquals(LiveIntegrationHealth.ERROR, snapshots["aegis_bot"]?.health)
        assertEquals("Fehler", snapshots["aegis_bot"]?.badge)
    }

    @Test
    fun buildProactiveInsightsPrioritizesUrgencyAndCapsAtFour() {
        val states = JSONArray()
            .put(state("sensor.paperless_inbox_documents", "5", "Inbox"))
            .put(state("sensor.openwrt_connected_clients", "12", "Clients"))
            .put(state("sensor.tailscale_exit_node", "unavailable", "Exit Node"))
            .put(state("sensor.shielddns_status", "warning", "Shield DNS"))
            .put(state("sensor.aegis_intrusion", "error", "Intrusion"))
            .put(state("weather.main", "sunny", "Weather", extraAttrs = mapOf("temperature" to 22)))

        val insights = LiveIntegrationFormatter.buildProactiveInsights(states, german = false)
        assertEquals(4, insights.size)
        assertEquals("insight_aegis_bot", insights[0].id)
        assertEquals(LiveIntegrationHealth.ERROR, insights[0].health)
        assertEquals("insight_shield_dns", insights[1].id)
        assertEquals(LiveIntegrationHealth.WARN, insights[1].health)
        assertEquals("insight_tailscale", insights[2].id)
        assertEquals(LiveIntegrationHealth.OFFLINE, insights[2].health)
        assertTrue(LiveIntegrationFormatter.buildProactiveInsights(JSONArray()).isEmpty())
    }

    @Test
    fun parsesRichWeatherWarningAndMultiCalendarDetails() {
        val states = JSONArray()
            .put(
                state(
                    "weather.home",
                    "rainy",
                    "Local Weather",
                    extraAttrs = mapOf("temperature" to 11, "humidity" to 92, "pressure" to 1004),
                ),
            )
            .put(
                state(
                    "sensor.dwd_weather_warning",
                    "2",
                    "DWD Warning",
                    extraAttrs = mapOf(
                        "warning_1_level" to 2,
                        "warning_1_name" to "DAUERREGEN",
                        "warning_1_headline" to "Amtliche WARNUNG vor DAUERREGEN",
                        "warning_1_description" to "Es tritt ergiebiger Dauerregen mit 45 l/m2 auf.",
                        "warning_1_instruction" to "Überflutete Straßen meiden.",
                        "warning_1_start" to "2026-12-24 14:00:00",
                        "warning_1_end" to "2026-12-24 22:00:00",
                        "region_name" to "Test Region",
                    ),
                ),
            )
            .put(state("calendar.workday_sensor", "on", "Workday Sensor", extraAttrs = mapOf("message" to "Workday")))
            .put(
                state(
                    "calendar.personal",
                    "on",
                    "Personal",
                    extraAttrs = mapOf(
                        "message" to "Dentist",
                        "start_time" to "2026-12-24 15:00:00",
                        "end_time" to "2026-12-24 16:00:00",
                        "location" to "Main Street 4",
                        "description" to "Annual checkup",
                    ),
                ),
            )
            .put(
                state(
                    "calendar.family",
                    "on",
                    "Family",
                    extraAttrs = mapOf(
                        "message" to "Dinner",
                        "start_time" to "2026-12-24 19:00:00",
                        "end_time" to "2026-12-24 21:00:00",
                    ),
                ),
            )
            .put(state("sensor.openwrt_connected_clients", "14", "Clients"))
            .put(state("sensor.openwrt_wan_status", "Online", "WAN"))

        val snapshots = LiveIntegrationFormatter.extractFromHaStates(states, german = true)
        val weather = snapshots["weather"]!!
        assertEquals(LiveIntegrationHealth.WARN, weather.health)
        assertTrue(weather.badge.contains("Stufe 2"))
        assertTrue(weather.badge.contains("14:00–22:00"))
        assertTrue(weather.subtitle.contains("45 l/m2"))
        assertTrue(weather.subtitle.contains("Überflutete Straßen meiden"))

        val cal = snapshots["calendar"]!!
        assertEquals("Dentist", cal.headline)
        assertTrue(cal.subtitle.contains("15:00–16:00"))
        assertTrue(cal.subtitle.contains("Main Street 4"))
        assertTrue(cal.subtitle.contains("Annual checkup"))
        assertTrue(cal.metrics.any { it.contains("Dinner") })

        val openwrt = snapshots["openwrt"]!!
        assertTrue(openwrt.subtitle.contains("WAN: Online"))
    }
}
