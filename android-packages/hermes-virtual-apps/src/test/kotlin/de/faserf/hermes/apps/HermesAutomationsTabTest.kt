// SPDX-License-Identifier: MIT
package de.faserf.hermes.apps

import de.faserf.automation.SmartAutomationPresets
import de.faserf.automation.AutomationXmlCodec
import de.faserf.ecosystem.hermes.HermesAutomationParsers
import de.faserf.ecosystem.hermes.HermesAutomationPaths
import de.faserf.ecosystem.hermes.HermesDomainClient
import de.faserf.ecosystem.hermes.HermesHubClient
import de.faserf.ecosystem.hermes.HermesOfflineCache
import de.faserf.ecosystem.hermes.cronJobAction
import de.faserf.ecosystem.hermes.getAutomationFlows
import de.faserf.ecosystem.hermes.getCronJobs
import de.faserf.ecosystem.hermes.getHaAutomations
import de.faserf.ecosystem.hermes.getWindowsAutomations
import de.faserf.ecosystem.hermes.haAutomationAction
import de.faserf.ecosystem.hermes.windowsAutomationAction
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HermesAutomationsTabTest {

    @Test
    fun `automation endpoint paths cover flows, runs, xml import, cron, ha, and windows`() {
        val paths = listOf(
            HermesAutomationPaths.FLOWS,
            HermesAutomationPaths.RUNS,
            HermesAutomationPaths.IMPORT_XML,
            HermesAutomationPaths.CRON_JOBS,
            HermesAutomationPaths.HA_AUTOMATIONS,
            HermesAutomationPaths.WINDOWS_AUTOMATIONS,
        )
        assertEquals(6, paths.distinct().size)
        assertTrue(paths.all { it.startsWith("/api/v1/") })
    }

    @Test
    fun `parsers decode flows, runs, cron jobs, HA automations, and Windows snapshot`() {
        val flows = HermesAutomationParsers.parseFlows(
            JSONObject("""{"flows":[{"id":"f1","name":"Night Flow","trigger":"cron","enabled":true,"node_count":4}]}"""),
        )
        assertEquals(1, flows.size)
        assertEquals(4, flows.first().nodeCount)

        val runs = HermesAutomationParsers.parseRuns(
            JSONObject("""{"runs":[{"id":"r1","flow_id":"f1","name":"Night Flow","status":"ok","timestamp":"2026-12-23T17:00:00Z"}]}"""),
        )
        assertEquals("ok", runs.first().status)

        val jobs = HermesAutomationParsers.parseCronJobs(
            JSONObject("""{"jobs":[{"id":"j1","name":"Watchdog","schedule":"*/5 * * * *","enabled":false,"last_status":"ok"}]}"""),
        )
        assertTrue(jobs.first().paused)

        val ha = HermesAutomationParsers.parseHaAutomations(
            JSONObject("""{"automations":[{"entity_id":"scene.cinema","name":"Cinema","state":"on","active_override":"manual"}]}"""),
        )
        assertEquals("scene", ha.first().domain)
        assertEquals("manual", ha.first().activeOverride)

        val win = HermesAutomationParsers.parseWindowsAutomations(
            JSONObject("""{"host_online":true,"telegram_approval_required":true,"rules":[{"id":"w1","name":"Ad Silence","trigger":"title","enabled":true}],"permissions":[{"id":"audio","label":"Audio Endpoint","granted":true}]}"""),
        )
        assertTrue(win.hostOnline)
        assertTrue(win.telegramApprovalRequired)
        assertEquals(1, win.rules.size)
        assertEquals(1, win.permissions.size)
    }

    @Test
    fun `offline cache fallback and mutation outbox queue work for all 4 automation tabs`() = runTest {
        val hub = HermesHubClient(baseUrlProvider = { "" }, tokenProvider = { "" })
        val cache = HermesOfflineCache()
        cache.put(HermesAutomationPaths.FLOWS, JSONObject("""{"flows":[{"id":"f1","name":"Cached Flow"}]}"""))
        cache.put(HermesAutomationPaths.CRON_JOBS, JSONObject("""{"jobs":[{"id":"c1","name":"Cached Cron","schedule":"@hourly"}]}"""))
        cache.put(HermesAutomationPaths.HA_AUTOMATIONS, JSONObject("""{"automations":[{"entity_id":"automation.lights","name":"Lights"}]}"""))
        cache.put(HermesAutomationPaths.WINDOWS_AUTOMATIONS, JSONObject("""{"host_online":false,"rules":[{"id":"w1","name":"Night Mute"}]}"""))
        val client = HermesDomainClient(hub = hub, cache = cache, clockMs = { 5000L })

        assertTrue(client.getAutomationFlows().fromCache)
        assertEquals("f1", client.getAutomationFlows().data.first().id)
        assertEquals("c1", client.getCronJobs().data.first().id)
        assertEquals("automation.lights", client.getHaAutomations().data.first().entityId)
        assertEquals("w1", client.getWindowsAutomations().data.rules.first().id)

        assertFalse(client.cronJobAction("c1", "pause"))
        assertFalse(client.haAutomationAction("automation.lights", "trigger"))
        assertFalse(client.windowsAutomationAction("w1", "toggle", enabled = false))
        assertEquals(3, hub.pendingOfflineCount())
    }

    @Test
    fun `4 tabs, 11 opt-in presets, and Automation XML round-trip behave cleanly`() {
        assertEquals(4, AutomationsTab.entries.size)
        val presets = SmartAutomationPresets.all("Home*")
        assertEquals(33, presets.size)
        assertTrue(presets.none { it.enabled })

        val xml = AutomationXmlCodec.exportXml(presets.take(1))
        val parsed = AutomationXmlCodec.importXml(xml).getOrThrow()
        assertEquals(1, parsed.size)
        assertEquals(presets.first().name, parsed.first().name)
    }
}
