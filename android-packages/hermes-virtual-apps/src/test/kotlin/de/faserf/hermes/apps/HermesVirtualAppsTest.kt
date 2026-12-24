// SPDX-License-Identifier: MIT
package de.faserf.hermes.apps

import de.faserf.ecosystem.hermes.HermesCapabilities
import de.faserf.ecosystem.hermes.HermesCommandItem
import de.faserf.ecosystem.hermes.HermesDomainClient
import de.faserf.ecosystem.hermes.HermesDomainParsers
import de.faserf.ecosystem.hermes.HermesEndpoints
import de.faserf.ecosystem.hermes.HermesEnergyPolicy
import de.faserf.ecosystem.hermes.HermesHubClient
import de.faserf.ecosystem.hermes.HermesMiniAppId
import de.faserf.ecosystem.hermes.HermesOfflineCache
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HermesVirtualAppsTest {

    @Test
    fun `all 14 domain endpoint paths are registered`() {
        val paths = listOf(
            HermesEndpoints.CAPABILITIES,
            HermesEndpoints.CHAT,
            HermesEndpoints.THREADS,
            HermesEndpoints.FLEET_STATUS,
            HermesEndpoints.AGY_OVERVIEW,
            HermesEndpoints.ROUTINES,
            HermesEndpoints.NEWS,
            HermesEndpoints.PASEO_SESSIONS,
            HermesEndpoints.AGORA_THREADS,
            HermesEndpoints.MEMORY_SEARCH,
            HermesEndpoints.FINANCE_SUMMARY,
            HermesEndpoints.GAMESEERR_DISCOVER,
            HermesEndpoints.SHOP_DRAFTS,
            HermesEndpoints.PWA_APPS,
        )
        assertEquals(14, paths.distinct().size)
        assertTrue(paths.all { it.startsWith("/api/") })
    }

    @Test
    fun `parsers decode all domain payloads including legacy Jarvis shapes`() {
        val caps = HermesDomainParsers.parseCapabilities(
            JSONObject("""{"capabilities":{"paseo":true,"gameseerr":false},"enabled_list":["shop_studio"],"mcphub_connected":true}"""),
        )
        assertTrue(caps.has("paseo"))
        assertTrue(caps.has("shop_studio"))
        assertFalse(caps.has("gameseerr"))
        assertTrue(caps.mcphubConnected)

        val threads = HermesDomainParsers.parseThreads(
            JSONObject("""{"threads":[{"thread_id":"infra","name":"Infra & Ops","badge":"🛡️ Infra","pinned_card":"All OK","role_level":100,"unread":2,"preview":"Ready"}]}"""),
        )
        assertEquals(1, threads.size)
        assertEquals("infra", threads.first().id)
        assertEquals(2, threads.first().unreadCount)
        assertEquals("🛡️ Infra", threads.first().badge)
        assertEquals("All OK", threads.first().pinnedCard)
        assertEquals(100, threads.first().roleLevel)

        val msgs = HermesDomainParsers.parseMessages(
            JSONObject("""{"messages":[{"id":"m1","role":"assistant","text":"Hello","expandable_details":"Trace","resolved_by":"admin","occurrence_count":3,"actions":[{"action_id":"restart","label":"Neustart","destructive":true}]}]}"""),
            threadId = "infra",
        )
        assertEquals("Hello", msgs.first().content)
        assertEquals("infra", msgs.first().threadId)
        assertEquals("Trace", msgs.first().expandableDetails)
        assertEquals("admin", msgs.first().resolvedBy)
        assertEquals(3, msgs.first().occurrenceCount)
        assertEquals("restart", msgs.first().actions.first().actionId)
        assertTrue(msgs.first().actions.first().destructive)

        assertEquals(10, HermesDomainClient.canonicalFallbackThreads().size)
        assertEquals("/api/v1/chats/threads", HermesEndpoints.CHAT_THREADS)
        assertEquals("/api/v1/chats/threads/%s/actions", HermesEndpoints.THREAD_ACTIONS)

        val fleet = HermesDomainParsers.parseFleetStatus(
            JSONObject("""{"services":[{"id":"komodo","name":"Komodo","group":"Komodo","status":"healthy","latency_ms":12}],"crons":[{"id":"c1","name":"Sync","schedule":"*/5 * * * *","status":"ok"}]}"""),
        )
        assertEquals(1, fleet.containersRunning)
        assertEquals(12, fleet.services.first().latencyMs)
        assertEquals(1, fleet.crons.size)

        val agy = HermesDomainParsers.parseAgyOverview(
            JSONObject("""{"cli_version":"1.2.3","nodes":{"primary":{"active_account":"ops","running":true,"gemini_weekly_rem":82,"gemini_5h_rem":64}},"tasks":[{"id":"t1","title":"Verify PR","status":"running"}]}"""),
        )
        assertEquals("1.2.3", agy.cliVersion)
        assertEquals(82, agy.nodes.first().geminiWeeklyRem)
        assertEquals(64, agy.nodes.first().gemini5hRem)
        assertEquals(1, agy.tasks.size)

        val (routines, timers) = HermesDomainParsers.parseRoutines(
            JSONObject("""{"routines":[{"playbook_id":"r1","title":"Night Mode","steps":[{"label":"Lights off","target":"ha"}]}],"timers":[{"timer_id":"tm1","label":"Tea","remaining_seconds":180}]}"""),
        )
        assertEquals("r1", routines.first().id)
        assertEquals(1, routines.first().steps.size)
        assertEquals(180, timers.first().remainingSeconds)

        val news = HermesDomainParsers.parseNews(
            JSONObject("""{"briefing":{"title":"Morning Brief","summary":"All clear","bullets":["Item A"]},"feed":[{"id":"a1","title":"Update","source":"Example","category":"Tech","saved":true}]}"""),
        )
        assertEquals("Morning Brief", news.briefing?.title)
        assertEquals(1, news.briefing?.bulletPoints?.size)
        assertTrue(news.articles.first().saved)

        val coding = HermesDomainParsers.parseCodingFleet(
            JSONObject("""{"agents":[{"agent_id":"s1","name":"Refactor","worker":"worker-a","state":"running"}],"prs":[{"number":"42","repo":"FaserF/example","title":"Feat","status":"passed"}]}"""),
        )
        assertEquals("s1", coding.sessions.first().id)
        assertEquals("passed", coding.pullRequests.first().checkStatus)

        val agora = HermesDomainParsers.parseAgora(
            JSONObject("""{"workers":[{"name":"Analyst","role":"research","status":"online"}],"projects":[{"name":"arch","summary":"Review","participants":["Analyst"]}],"kanban":[{"id":"k1","title":"Ship","status":"in_progress"}]}"""),
        )
        assertEquals(1, agora.specialists.size)
        assertEquals(1, agora.threads.size)
        assertEquals("in_progress", agora.tasks.first().column)

        val memory = HermesDomainParsers.parseMemory(
            JSONObject("""{"results":[{"id":"mem1","title":"Pin","snippet":"Keep clean","score":0.95,"pinned":true,"tags":["rule"]}],"receipts":[{"receipt_id":"rc1","action":"Restart","status":"done","reversible":true}]}"""),
        )
        assertTrue(memory.entries.first().pinned)
        assertTrue(memory.receipts.first().reversible)

        val finance = HermesDomainParsers.parseFinance(
            JSONObject("""{"net_worth_eur":12500.5,"monthly_cashflow_eur":900.0,"savings_rate_percent":32.5,"allocations":[{"category":"ETFs","value_eur":10000,"share_percent":80}],"accounts":[{"id":"a1","name":"Main","type":"bank","balance_eur":2500.5}]}"""),
        )
        assertEquals(12500.5, finance.netWorthEur, 0.01)
        assertEquals(80.0, finance.allocations.first().sharePercent, 0.01)

        val games = HermesDomainParsers.parseGames(
            JSONObject("""{"results":[{"id":"g1","title":"Demo Quest","platform":"Switch","release_year":2026,"rating":9.1,"status":"available"}]}"""),
        )
        assertEquals("switch", games.first().platform)

        val drafts = HermesDomainParsers.parseShopDrafts(
            JSONObject("""{"drafts":[{"id":"d1","title":"Starter Pack","language":"DE","price_eur":14.99,"status":"draft","qa_score":91}]}"""),
        )
        assertEquals(91, drafts.first().qaScore)

        val pwas = HermesDomainParsers.parsePwaApps(
            JSONObject("""{"apps":[{"id":"p1","title":"Docs","url":"https://wiki.example.com","category":"docs","pinned":true}]}"""),
        )
        assertTrue(pwas.first().pinned)
    }

    @Test
    fun `offline cache fallback and mutation outbox respect energy policy`() = runTest {
        val hub = HermesHubClient(baseUrlProvider = { "" }, tokenProvider = { "" })
        val cache = HermesOfflineCache()
        cache.put(
            HermesEndpoints.FLEET_STATUS,
            JSONObject("""{"services":[{"id":"ha","name":"Home Assistant","group":"HA","status":"healthy"}]}"""),
        )
        val client = HermesDomainClient(hub = hub, cache = cache, clockMs = { 1000L })

        val fleetRes = client.getFleetStatus()
        assertTrue(fleetRes.fromCache)
        assertEquals(1, fleetRes.data.services.size)
        assertEquals("ha", fleetRes.data.services.first().id)

        val sent = client.sendChatQueued("main", "Hello offline")
        assertFalse(sent)
        assertEquals(1, hub.pendingOfflineCount())

        assertFalse(HermesEnergyPolicy.shouldKeepLiveSyncConnected(false, true, false))
        assertEquals(0, client.flushOutboxIfAllowed(isForeground = false, isScreenOn = true, powerSave = false))
        assertEquals(1, hub.pendingOfflineCount())

        hub.enqueueOffline(HermesCommandItem("extra", HermesMiniAppId.AUTOMATIONS, "{}", 2000L))
        assertEquals(2, hub.pendingOfflineCount())
        val drained = hub.drainOffline()
        assertEquals(2, drained.size)
        assertEquals(0, hub.pendingOfflineCount())
    }

    @Test
    fun `router maps all 13 virtual apps and legacy aliases`() {
        assertEquals(13, HermesVirtualAppId.entries.size)
        HermesVirtualAppId.entries.forEach { app ->
            assertEquals(app, HermesVirtualAppId.fromId(app.id))
            assertEquals(app, HermesVirtualAppId.fromId(app.id.uppercase()))
            app.aliases.forEach { alias ->
                assertEquals(app, HermesVirtualAppId.fromId(alias))
            }
        }
        assertNull(HermesVirtualAppId.fromId("nonexistent_app"))
    }

    @Test
    fun `capability gating unlocks core apps and gates optional apps`() {
        val emptyCaps = HermesCapabilities()
        assertEquals(CapabilityGateState.AVAILABLE, HermesVirtualAppId.CHATS.evaluateCapability(emptyCaps))
        assertEquals(CapabilityGateState.AVAILABLE, HermesVirtualAppId.MONITOR.evaluateCapability(emptyCaps))
        assertEquals(CapabilityGateState.AVAILABLE, HermesVirtualAppId.FINANCE.evaluateCapability(emptyCaps))
        assertEquals(CapabilityGateState.AVAILABLE, HermesVirtualAppId.PWA_HOST.evaluateCapability(emptyCaps))

        val gated = listOf(
            HermesVirtualAppId.CODING_FLEET to "paseo",
            HermesVirtualAppId.GAMESEERR to "gameseerr",
            HermesVirtualAppId.SHOP_STUDIO to "shop_studio",
            HermesVirtualAppId.OMNIDESK to "omnidesk",
        )
        gated.forEach { (app, cap) ->
            assertEquals(CapabilityGateState.MISSING_CAPABILITY, app.evaluateCapability(emptyCaps))
            val unlocked = HermesCapabilities(enabled = setOf(cap))
            assertEquals(CapabilityGateState.AVAILABLE, app.evaluateCapability(unlocked))
            assertNotNull(app.requiredCapability)
        }
    }
}
