// SPDX-License-Identifier: MIT
package de.faserf.agy

import de.faserf.agy.android.AgyAndroidBootstrapPlanner
import de.faserf.agy.client.AgyHubBridgeClient
import de.faserf.agy.client.HaAgyServiceClient
import de.faserf.agy.client.HaAgyWsClient
import de.faserf.agy.mascot.AgyOnboardingState
import de.faserf.agy.mascot.AgyOnboardingTips
import de.faserf.agy.mascot.MascotHat
import de.faserf.agy.mascot.MascotMood
import de.faserf.agy.mascot.TamagotchiSoulEngine
import de.faserf.agy.mascot.TamagotchiSoulState
import de.faserf.agy.mascot.ZeroGGreetings
import de.faserf.agy.mascot.ZeroGSceneMath
import de.faserf.agy.mascot.ZeroGSeason
import de.faserf.agy.mascot.ZeroGTimeOfDay
import de.faserf.agy.mascot.ZeroGWeather
import de.faserf.agy.model.AgyAccountQuota
import de.faserf.agy.model.AgyAlertEvent
import de.faserf.agy.model.AgyExecutionMode
import de.faserf.agy.model.AgyNodeInstance
import de.faserf.agy.model.AgyRelayFallback
import de.faserf.agy.model.AgySnapshot
import de.faserf.agy.quota.AgyQuotaSmartRanker
import de.faserf.agy.smart.AgySmartAction
import de.faserf.agy.smart.AgySmartSuggestions
import kotlinx.coroutines.runBlocking
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class AgyCoreTest {
    @Test
    fun quotaRankerPrioritizesTierAndHealth() {
        val accounts = listOf(
            AgyAccountQuota("free@example.com", "free", "Free", 1, 90.0, 90.0, effectivePct = 90.0, status = "ok"),
            AgyAccountQuota("ultra-empty@example.com", "ultra", "Ultra", 5, 0.0, 0.0, effectivePct = 0.0, status = "quota_exhausted"),
            AgyAccountQuota("pro@example.com", "pro", "Pro", 4, 55.0, 40.0, effectivePct = 40.0, status = "ok", isActive = true),
            AgyAccountQuota("ultra-ok@example.com", "ultra", "Ultra", 5, 70.0, 60.0, effectivePct = 60.0, status = "ok"),
        )
        val ranked = AgyQuotaSmartRanker.rank(accounts)
        assertEquals("ultra-ok@example.com", ranked.first().email)
        assertEquals("ultra-ok@example.com", AgyQuotaSmartRanker.recommendBestSwitch(accounts, "pro@example.com")?.email)
        val eta = AgyQuotaSmartRanker.formatEtaCountdown(Instant.ofEpochMilli(1_000_000L + 7_500_000L).toString(), 1_000_000L)
        assertEquals("2h 5m", eta)
        assertEquals("Ready", AgyQuotaSmartRanker.formatEtaCountdown(Instant.ofEpochMilli(500L).toString(), 1_000L))
    }

    @Test
    fun bootstrapPlannerVerifiesSha256AndBuildsCommands() {
        val sample = "#!/bin/sh\necho ok\n".toByteArray()
        val digest = AgyAndroidBootstrapPlanner.sha256Hex(sample)
        assertTrue(AgyAndroidBootstrapPlanner.verifySha256(sample, "$digest  agy-headless-android.sh"))
        assertFalse(AgyAndroidBootstrapPlanner.verifySha256(sample, "0".repeat(64)))
        val env = AgyAndroidBootstrapPlanner.buildBootstrapEnv("https://ha.example", "tok", "pixel-1")
        assertTrue(env.contains("AGY_RUNTIME_TARGET=\"android17_debian\""))
        assertTrue(env.contains("AGY_HA_URL=\"https://ha.example\""))
        val cmds = AgyAndroidBootstrapPlanner.buildShizukuHostCommands(haUrl = "https://ha.example", clusterToken = "tok")
        assertTrue(cmds.any { it.contains("max_phantom_processes") })
        assertTrue(cmds.any { it.contains("com.android.virtualization.terminal") })
    }

    @Test
    fun wsClientParsesSnapshotAndSessions() = runBlocking {
        val server = MockWebServer()
        val serverError = java.util.concurrent.atomic.AtomicReference<Throwable?>(null)
        server.enqueue(
            MockResponse().withWebSocketUpgrade(
                object : WebSocketListener() {
                    override fun onOpen(webSocket: WebSocket, response: Response) {
                        webSocket.send(JSONObject().put("type", "auth_required").toString())
                    }

                    override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                        serverError.compareAndSet(null, t)
                    }

                    override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                        webSocket.close(code, reason)
                    }

                    override fun onMessage(webSocket: WebSocket, text: String) {
                        val msg = JSONObject(text)
                        when (msg.optString("type")) {
                            "auth" -> webSocket.send(JSONObject().put("type", "auth_ok").toString())
                            "agy_headless/snapshot" -> webSocket.send(
                                JSONObject()
                                    .put("id", msg.getInt("id"))
                                    .put("type", "result")
                                    .put("success", true)
                                    .put(
                                        "result",
                                        JSONObject().put(
                                            "instances",
                                            org.json.JSONArray().put(
                                                JSONObject()
                                                    .put("entry_id", "e1")
                                                    .put("remote_name", "Pixel Android")
                                                    .put("runtime", "android17_debian")
                                                    .put("online", true)
                                                    .put("running", true)
                                                    .put("gemini_5h_remaining_pct", 82.0)
                                                    .put("battery_pct", 78),
                                            ),
                                        ),
                                    ).toString(),
                            )
                            "agy_headless/sessions" -> webSocket.send(
                                JSONObject()
                                    .put("id", msg.getInt("id"))
                                    .put("type", "result")
                                    .put("success", true)
                                    .put(
                                        "result",
                                        JSONObject().put(
                                            "sessions",
                                            org.json.JSONArray().put(
                                                JSONObject().put("id", "s1").put("title", "Fix build").put("pinned", true),
                                            ),
                                        ),
                                    ).toString(),
                            )
                        }
                    }
                },
            ),
        )
        server.start()
        try {
            val baseUrl = server.url("/").toString().trimEnd('/')
            val client = HaAgyWsClient()
            val snap = client.fetchSnapshot(baseUrl, "secret").getOrThrow()
            assertEquals(1, snap.instances.size)
            assertTrue(snap.instances.first().isAndroidNode)
            assertEquals(78, snap.instances.first().batteryPct)
            val sessions = client.fetchSessions(baseUrl, "secret", "e1").getOrThrow()
            assertEquals("Fix build", sessions.first().title)
            assertTrue(sessions.first().pinned)
            assertEquals("$baseUrl/agy-headless?tab=chat&entry_id=e1&session_id=s1", HaAgyServiceClient.buildHaPanelUrl(baseUrl, "e1", "chat", "s1"))
            client.close()
        } finally {
            runCatching { server.shutdown() }
        }
    }

    @Test
    fun zeroGGreetingsOnboardingAndTamagotchiSoulWork() {
        val gDe = ZeroGGreetings.buildGreetings("Fabian", "de", ZeroGSeason.WINTER, ZeroGTimeOfDay.NIGHT, ZeroGWeather.SNOW)
        assertEquals("Nachtschicht aktiv, Fabian", gDe[0])
        assertTrue(ZeroGSceneMath.computePose(2.5f, MascotMood.VIBING_MUSIC).bobY != 0f)
        assertEquals(0.16f, ZeroGSceneMath.computePose(1f, MascotMood.SLEEPY_CINEMA, reducedMotion = true).eyeScaleY, 0.001f)

        var tipState = AgyOnboardingState()
        assertNotNull(AgyOnboardingTips.nextTip(tipState))
        tipState = AgyOnboardingTips.retireAll(tipState)
        assertNull(AgyOnboardingTips.nextTip(tipState))

        var soul = TamagotchiSoulState(lastInteractionMs = 1_000L, updatedAtMs = 1_000L)
        val sulkyMood = TamagotchiSoulEngine.evaluateMood(soul, nowMs = 1_000L + TamagotchiSoulEngine.NEGLECT_SULKY_MS + 10L)
        assertEquals(MascotMood.SULKY, sulkyMood)
        soul = TamagotchiSoulEngine.feedCodeCube(soul, 5_000L, "en")
        soul = TamagotchiSoulEngine.feedCodeCube(soul, 6_000L, "en")
        assertTrue(soul.level >= 2)
        assertTrue(MascotHat.PROPELLER_CAP in soul.unlockedHats)

        val remote = TamagotchiSoulState(totalXp = 120, equippedHat = MascotHat.CYBER_VISOR, updatedAtMs = 9_000L)
        val merged = TamagotchiSoulEngine.mergeSouls(soul, remote)
        assertEquals(120, merged.totalXp)
        assertEquals(MascotHat.CYBER_VISOR, merged.equippedHat)
        assertEquals(merged.totalXp, TamagotchiSoulState.fromJson(merged.toJson()).totalXp)

        val quipsDe = (1..4).map { TamagotchiSoulEngine.rotatedQuip("pet", it, "de") }.toSet()
        val quipsEn = (1..4).map { TamagotchiSoulEngine.rotatedQuip("feed", it, "en") }.toSet()
        assertTrue(quipsDe.size >= 4)
        assertTrue(quipsEn.size >= 4)

        val lv1 = TamagotchiSoulState(totalXp = 12, energy = 85)
        assertEquals(MascotHat.PROPELLER_CAP, TamagotchiSoulEngine.nextUnlockHat(lv1))
        assertEquals("38 XP to Propeller Cap", TamagotchiSoulEngine.careBonusHint(lv1, "en"))
        assertEquals("38 XP bis Propellermütze", TamagotchiSoulEngine.careBonusHint(lv1, "de"))

        val lv10 = TamagotchiSoulState(totalXp = 1700, unlockedHats = MascotHat.entries.toSet())
        assertNull(TamagotchiSoulEngine.nextUnlockHat(lv10))
        assertTrue(TamagotchiSoulEngine.careBonusHint(lv10, "en").contains("Max level"))
    }

    @Test
    fun smartSuggestionsPrioritizeApprovalsFailoverAndWake() {
        val idle = AgyNodeInstance("e1", "HA", online = true, running = false, activeAccount = "a@example.com", gemini5hPct = 80.0)
        val running = AgyNodeInstance("e2", "Dell", online = true, running = true, activeAccount = "a@example.com", gemini5hPct = 50.0, activeSessionId = "s2")
        val low = AgyNodeInstance("e3", "Oracle", online = true, running = false, activeAccount = "a@example.com", gemini5hPct = 8.0)
        val sleeping = AgyNodeInstance("e4", "Pixel", online = false, sleepingIdle = true)
        val accounts = listOf(
            AgyAccountQuota("a@example.com", "pro", "Pro", 4, 8.0, 8.0, effectivePct = 8.0, status = "ok", isActive = true),
            AgyAccountQuota("b@example.com", "ultra", "Ultra", 5, 92.0, 90.0, effectivePct = 90.0, status = "ok"),
        )
        val snap = AgySnapshot(instances = listOf(idle, running, low, sleeping), accounts = accounts, runningCount = 1)
        assertEquals("e2", AgySmartSuggestions.pickBestFocusNode(snap, null, null)?.entryId)
        val alert = AgyAlertEvent(entryId = "e3", nodeName = "Oracle", sessionId = "s3", title = "Confirm")
        assertEquals("e3", AgySmartSuggestions.pickBestFocusNode(snap, alert, "e2")?.entryId)
        assertEquals(AgySmartAction.Kind.APPROVE_PROMPT, AgySmartSuggestions.buildSmartActions(low, accounts, alert, "s3").first().kind)
        assertEquals(AgySmartAction.Kind.FAILOVER_AND_RESUME, AgySmartSuggestions.buildSmartActions(low, accounts, null, "s3").first().kind)
        assertEquals(AgySmartAction.Kind.WAKE_NODE, AgySmartSuggestions.buildSmartActions(sleeping, accounts, null, null).first().kind)
        assertEquals(AgySmartAction.Kind.COMPACT_AND_RESUME, AgySmartSuggestions.buildSmartActions(running, accounts, null, "s2").last().kind)
        assertEquals(AgySmartAction.Kind.QUICK_PROMPT, AgySmartSuggestions.buildSmartActions(idle, accounts, null, null).first().kind)
    }

    @Test
    fun hubBridgeClientParsesQuotasAndPaseoWorkers() {
        val quotasJson = """
            {
              "active_account": "pro@example.com",
              "nodes": {
                "oracle": {"online": true, "agents_running": 1, "gemini_5h_pct": 64.5, "cli_version": "1.2.3"},
                "dell": {"online": false, "state": "offline", "gemini_5h_pct": 90.0}
              },
              "accounts": [
                {"email": "pro@example.com", "plan_tier": "pro", "gemini_5h_pct": 64.5, "status": "ok"},
                {"email": "ultra@example.com", "plan_tier": "ultra", "gemini_5h_pct": 88.0, "status": "ok"}
              ]
            }
        """.trimIndent()
        val snap = AgyHubBridgeClient.parseHubQuotasToSnapshot(quotasJson, nowMs = 1234L)
        assertEquals(2, snap.instances.size)
        assertEquals(1, snap.runningCount)
        assertEquals(1, snap.attentionCount)
        assertEquals("ultra@example.com", snap.accounts.first().email)
        assertTrue(snap.accounts.first { it.email == "pro@example.com" }.isActive)

        val workersJson = """
            {"agents":[{"id":"p1","title":"Refactor UI","status":"running","node":"dell","repo":"smarthome-launcher"}]}
        """.trimIndent()
        val workers = AgyHubBridgeClient.parsePaseoWorkers(workersJson)
        assertEquals(1, workers.size)
        assertEquals("p1", workers.first().id)
        assertEquals("Refactor UI", workers.first().title)
        assertEquals("dell", workers.first().node)
    }

    @Test
    fun executionModesAndRelayFallbackFormatSafely() {
        val expectedIds = listOf(
            "standard", "plan", "suite-plan", "grill-me",
            "fswarm", "swarm-review", "ui-review", "deep-sharded",
            "bug-fix", "investigate", "boost", "teamwork",
            "goal", "relay-omniroute", "relay-agx", "relay-paseo",
        )
        assertEquals(16, AgyExecutionMode.entries.size)
        assertEquals(expectedIds, AgyExecutionMode.entries.map { it.id })
        expectedIds.forEach { id ->
            assertEquals(id, AgyExecutionMode.fromId(id).id)
        }

        // Underscore normalization & aliases
        assertEquals(AgyExecutionMode.SUITE_PLAN, AgyExecutionMode.fromId("suite_plan"))
        assertEquals(AgyExecutionMode.GRILL_ME, AgyExecutionMode.fromId("GRILL_ME"))
        assertEquals(AgyExecutionMode.SWARM_REVIEW, AgyExecutionMode.fromId("swarm_review"))
        assertEquals(AgyExecutionMode.UI_REVIEW, AgyExecutionMode.fromId("ui_review"))
        assertEquals(AgyExecutionMode.UI_REVIEW, AgyExecutionMode.fromId("ui-ux-review"))
        assertEquals(AgyExecutionMode.DEEP_SHARDED, AgyExecutionMode.fromId("deep-review"))
        assertEquals(AgyExecutionMode.DEEP_SHARDED, AgyExecutionMode.fromId("deep_review"))
        assertEquals(AgyExecutionMode.DEEP_SHARDED, AgyExecutionMode.fromId("deep_sharded"))
        assertEquals(AgyExecutionMode.BUG_FIX, AgyExecutionMode.fromId("bug_fix"))
        assertEquals(AgyExecutionMode.RELAY_OMNIROUTE, AgyExecutionMode.fromId("relay_omniroute"))
        assertEquals(AgyExecutionMode.RELAY_AGX, AgyExecutionMode.fromId("relay_agx"))
        assertEquals(AgyExecutionMode.RELAY_PASEO, AgyExecutionMode.fromId("relay_paseo"))
        assertEquals(AgyExecutionMode.STANDARD, AgyExecutionMode.fromId("unknown"))
        assertEquals(AgyExecutionMode.STANDARD, AgyExecutionMode.fromId(null))

        // Slash prefix formatting & guard against double-prefixing
        assertEquals("fix tests", AgyExecutionMode.STANDARD.formatPrompt("  fix tests "))
        assertEquals("/deep-review audit repo", AgyExecutionMode.DEEP_SHARDED.formatPrompt("audit repo"))
        assertEquals("/swarm-review ui check cards", AgyExecutionMode.UI_REVIEW.formatPrompt("check cards"))
        assertEquals("/plan already", AgyExecutionMode.DEEP_SHARDED.formatPrompt("/plan already"))
        assertEquals("/bug-fix crash", AgyExecutionMode.SUITE_PLAN.formatPrompt("  /bug-fix crash  "))
        assertEquals("/relay-agx", AgyExecutionMode.RELAY_AGX.formatPrompt(""))

        // Relay fallback normalization
        assertEquals(AgyRelayFallback.AGX, AgyRelayFallback.fromId("AGX"))
        assertEquals(AgyRelayFallback.OMNIROUTE, AgyRelayFallback.fromId("omniroute"))
        assertEquals(AgyRelayFallback.PASEO, AgyRelayFallback.fromId("Paseo"))
        assertEquals(AgyRelayFallback.OFF, AgyRelayFallback.fromId("auto"))
        assertEquals(AgyRelayFallback.OFF, AgyRelayFallback.fromId("AUTO"))
        assertEquals(AgyRelayFallback.OFF, AgyRelayFallback.fromId("none"))
        assertEquals(AgyRelayFallback.OFF, AgyRelayFallback.fromId(null))
        assertEquals(AgyRelayFallback.OFF, AgyRelayFallback.fromId("unknown"))
    }

    @Test
    fun hubBridgeClientParsesAndRoundTripsModes() = runBlocking {
        val parsed = AgyHubBridgeClient.parseModesConfig(
            """{"default_mode":"ui-ux-review","relay_fallback":"auto","swarm_review_modes":["autopilot","deep-sharded"]}""",
        )
        assertEquals(de.faserf.agy.model.AgyExecutionMode.UI_REVIEW, parsed.defaultMode)
        assertEquals(de.faserf.agy.model.AgyRelayFallback.OFF, parsed.relayFallback)
        assertEquals(listOf("autopilot", "deep-sharded"), parsed.swarmReviewModes)

        val aliasParsed = AgyHubBridgeClient.parseModesConfig(
            """{"defaultMode":"deep_review","relayMode":"agx"}""",
        )
        assertEquals(de.faserf.agy.model.AgyExecutionMode.DEEP_SHARDED, aliasParsed.defaultMode)
        assertEquals(de.faserf.agy.model.AgyRelayFallback.OFF, aliasParsed.relayFallback)

        val relayAliasParsed = AgyHubBridgeClient.parseModesConfig(
            """{"default_mode":"suite_plan","relay_mode":"omniroute"}""",
        )
        assertEquals(de.faserf.agy.model.AgyExecutionMode.SUITE_PLAN, relayAliasParsed.defaultMode)
        assertEquals(de.faserf.agy.model.AgyRelayFallback.OMNIROUTE, relayAliasParsed.relayFallback)

        val server = MockWebServer()
        server.enqueue(
            MockResponse().setBody("""{"default_mode":"deep-review","relay_fallback":"none","swarm_review_modes":["audit-only"]}"""),
        )
        server.enqueue(
            MockResponse().setBody("""{"default_mode":"grill_me","relay_fallback":"paseo"}"""),
        )
        server.start()
        try {
            val baseUrl = server.url("/").toString().trimEnd('/')
            val bridge = AgyHubBridgeClient()

            val fetched = bridge.fetchModes(baseUrl, "tok").getOrThrow()
            assertEquals(de.faserf.agy.model.AgyExecutionMode.DEEP_SHARDED, fetched.defaultMode)
            assertEquals(de.faserf.agy.model.AgyRelayFallback.OFF, fetched.relayFallback)
            assertEquals(listOf("audit-only"), fetched.swarmReviewModes)
            val getReq = server.takeRequest()
            assertEquals("GET", getReq.method)
            assertEquals("/api/agy/modes", getReq.path)
            assertEquals("Bearer tok", getReq.getHeader("Authorization"))

            val saved = bridge.saveModes(baseUrl, "tok", "ui_review", "paseo").getOrThrow()
            assertEquals(de.faserf.agy.model.AgyExecutionMode.GRILL_ME, saved.defaultMode)
            assertEquals(de.faserf.agy.model.AgyRelayFallback.PASEO, saved.relayFallback)
            val postReq = server.takeRequest()
            assertEquals("POST", postReq.method)
            assertEquals("/api/agy/modes", postReq.path)
            val sentBody = JSONObject(postReq.body.readUtf8())
            assertEquals("ui-review", sentBody.getString("default_mode"))
            assertEquals("paseo", sentBody.getString("relay_fallback"))
        } finally {
            runCatching { server.shutdown() }
        }
    }
}
