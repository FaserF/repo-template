// SPDX-License-Identifier: MIT
package de.faserf.plugin

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class SandboxedLauncherPluginAllFacetsTest {

    private val allFacetsJs = """
        function onSettingsChanged(ctx) { return { status: 'healthy', message: 'ready:' + (ctx.options && ctx.options.tag || 'none') }; }
        function onHomeShelves(ctx) { return { shelves: [{ id: 's1', title: 'Shelf', items: [{ id: 'i1', title: 'Item 1' }] }] }; }
        function onSearch(query, ctx) { return [{ id: 'h1', title: 'Hit ' + query, description: 'desc' }]; }
        function onAction(actionId, params, ctx) { return { ok: actionId === 'ping', message: 'pong:' + (params && params.v || '') }; }
        function onVirtualAppPage(route, params, ctx) { return { route: route, title: 'VApp ' + route }; }
        function onMediaBrowse(lib, page, ctx) { return { items: [{ id: 'm1', title: 'Movie ' + lib + ':' + page }] }; }
        function onMediaResolveStream(id, ctx) { return { url: 'https://cdn.example.com/' + id + '.m3u8' }; }
        function onAudioSearch(q, ctx) { return { items: [{ id: 'a1', title: 'Track ' + q, artist: 'Art' }] }; }
        function onAudioResolveStream(id, ctx) { return { url: 'https://cdn.example.com/' + id + '.mp3', bitrate_kbps: 320 }; }
        function onSmartHomeEntities(domain, ctx) { return { entities: [{ entity_id: 'light.desk', name: 'Desk', state: 'on' }] }; }
        function onSmartHomeCall(domain, service, entityId, data, ctx) { return { ok: true, message: domain + '.' + service + ':' + entityId }; }
        function onConnectorCards(ctx) { return [{ id: 'c1', title: 'Card', summary: 'Summary', status: 'configured' }]; }
        function onNotificationTriage(ctx) { return { action: 'extract_action_loop', confidence: 0.91, reason: 'deadline:' + (ctx.title || '') }; }
        function onAssistantJob(job, ctx) { return { ok: true, summary: 'ran:' + (job && job.kind || '') + ':' + (ctx.options && ctx.options.tag || '') }; }
        function onReflexFeedback(feedback, ctx) { return { ok: true, decision: feedback && feedback.decision }; }
        function onNotificationSourcePoll(ctx) { return { ok: true, items: [{ id: 'n1', title: 'Hello' }] }; }
        function onNotificationSourceAct(action, ctx) { return { ok: true, action_id: action && action.action_id }; }
        function onNotificationSourceDismiss(item, ctx) { return { ok: true, os_key: item && item.os_key }; }
        function onUpdateCheck(ctx) { return { items: [{ id: 'u1', version: '2.0.0' }] }; }
        function resolvePreview(ctx) { return { stream_url: 'https://cdn.example.com/p.mp4', is_trailer: true }; }
    """.trimIndent()

    @Test
    fun allElevenFacetsBindAndExecuteHooks() = runBlocking {
        val manifest = PluginManifest(
            slug = "omni-js-test",
            name = "Omni JS",
            version = "1.0.0",
            engine = "js:omni-js-test",
            facets = listOf(
                PluginFacetNames.VIRTUAL_APP,
                PluginFacetNames.MEDIA_CATALOG,
                PluginFacetNames.AUDIO_SOURCE,
                PluginFacetNames.SMART_HOME,
                "connector_interface",
                PluginFacetNames.AUTOMATION,
                PluginFacetNames.NOTIFICATION_ASSISTANT,
                PluginFacetNames.NOTIFICATION_SOURCE,
                PluginFacetNames.UPDATE_SOURCE,
                PluginFacetNames.INLINE_PREVIEW,
            ),
            capabilities = listOf(PluginCapability.SEARCH_PROVIDER),
            settingsPlacement = PluginSettingsPlacement(title = "Omni"),
        )
        val plugin = SandboxedLauncherPlugin(
            manifest = manifest,
            source = allFacetsJs,
            contextProvider = { JSONObject().put("options", JSONObject().put("tag", "v2")) },
        )
        val tmpDir = Files.createTempDirectory("omni-js-test").toFile()
        val configStore = PluginConfigStore(tmpDir)
        val registry = PluginRegistry().apply { register(plugin) }
        val caps = OsCapabilityRegistry(registry, configStore)

        assertEquals(PluginHealthStatus.HEALTHY, plugin.checkHealth().status)
        assertEquals("ready:v2", plugin.checkHealth().message)
        assertEquals(1, plugin.homeShelves().size)
        assertEquals(1, plugin.search("wiki").size)
        assertTrue(plugin.executeAction("ping", mapOf("v" to "42")).success)
        assertFalse(plugin.executeAction("bad").success)

        // All 11 facets resolved via OsCapabilityRegistry
        assertEquals(1, caps.virtualApps().size)
        assertEquals("VApp home", caps.virtualApps().first().second.renderPage("home")?.title)

        assertEquals(1, caps.mediaCatalogs().size)
        assertEquals("Movie films:1", caps.mediaCatalogs().first().second.browse("films", 1).first().title)
        assertNotNull(caps.mediaCatalogs().first().second.resolveStream("m1"))

        assertEquals(1, caps.audioSources().size)
        assertEquals("Track jazz", caps.audioSources().first().second.searchTracks("jazz").first().title)
        assertEquals(320, caps.audioSources().first().second.resolveAudioStream("a1")?.bitrateKbps)

        assertEquals(1, caps.smartHomeInterfaces().size)
        assertEquals("light.desk", caps.smartHomeInterfaces().first().second.listEntities("light").first().entityId)
        assertTrue(caps.smartHomeInterfaces().first().second.callService("light", "toggle", "light.desk").success)

        assertEquals(1, caps.connectorInterfaces().size)
        val card = caps.connectorInterfaces().first().second.summaryCards().first()
        assertEquals("Summary", card.subtitle)
        assertEquals("configured", card.value)
        assertEquals(1, caps.connectorInterfaces().first().second.connectorSearch("q").size)

        assertEquals(1, caps.automationProviders().size)
        assertTrue(caps.automationProviders().first().second.executeAutomationAction("ping").success)

        assertEquals(1, caps.notificationAssistants().size)
        val assistant = caps.notificationAssistants().first().second
        val triage = assistant.triageNotification("""{"title":"Due tomorrow"}""")
        assertEquals("extract_action_loop", triage?.recommendedAction)
        val jobRes = assistant.executeAssistantJob("run_safe_routine", """{"routine_id":"set_dnd_focus"}""")
        assertTrue(jobRes.ok)
        assertEquals("ran:run_safe_routine:v2", jobRes.summary)
        assistant.onReflexFeedback("set_dnd_focus", true)

        assertEquals(1, caps.notificationSources().size)
        val source = caps.notificationSources().first().second
        assertEquals(1, source.pollNotifications("{}").size)
        assertTrue(source.executeRemoteAction("n1", "open", "{}").ok)
        assertTrue(source.dismissRemote("n1", "os1").ok)

        assertEquals(1, caps.updateSources().size)
        assertEquals(1, caps.updateSources().first().second.checkUpdates("{}").size)

        assertEquals(1, caps.settingsProviders().size)
        assertEquals(1, caps.inlinePreviewProviders().size)
        assertNotNull(caps.inlinePreviewProviders().first().second.resolvePreview(InlinePreviewRequest(itemId = "p1")))
    }
}
