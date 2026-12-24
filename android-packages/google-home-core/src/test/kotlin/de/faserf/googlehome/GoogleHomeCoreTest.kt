// SPDX-License-Identifier: MIT
package de.faserf.googlehome

import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GoogleHomeCoreTest {
    private val structure = GoogleHomeStructure(
        id = "home-1",
        name = "Main Home",
        rooms = listOf(
            GoogleHomeRoom(
                id = "living",
                name = "Wohnzimmer",
                structureId = "home-1",
                devices = listOf(
                    GoogleHomeDevice(
                        id = "light-living",
                        name = "Wohnzimmer Licht",
                        roomId = "living",
                        structureId = "home-1",
                        type = GoogleHomeDeviceType.LIGHT,
                        traits = listOf(GoogleHomeTrait.OnOff(true), GoogleHomeTrait.Brightness(80)),
                        isFavorite = true,
                    ),
                    GoogleHomeDevice(
                        id = "therm-living",
                        name = "Wohnzimmer Thermostat",
                        roomId = "living",
                        structureId = "home-1",
                        type = GoogleHomeDeviceType.THERMOSTAT,
                        traits = listOf(GoogleHomeTrait.Thermostat(20.5, 21.0)),
                    ),
                ),
            ),
            GoogleHomeRoom(
                id = "kitchen",
                name = "Küche",
                structureId = "home-1",
                devices = listOf(
                    GoogleHomeDevice(
                        id = "light-kitchen",
                        name = "Küche Licht",
                        roomId = "kitchen",
                        structureId = "home-1",
                        type = GoogleHomeDeviceType.LIGHT,
                        traits = listOf(GoogleHomeTrait.OnOff(true), GoogleHomeTrait.Brightness(100)),
                    ),
                ),
            ),
            GoogleHomeRoom(
                id = "entry",
                name = "Flur",
                structureId = "home-1",
                devices = listOf(
                    GoogleHomeDevice(
                        id = "lock-front",
                        name = "Haustür",
                        roomId = "entry",
                        structureId = "home-1",
                        type = GoogleHomeDeviceType.LOCK,
                        traits = listOf(GoogleHomeTrait.Lock(isLocked = false)),
                    ),
                ),
            ),
        ),
    )

    private val events = listOf(
        CameraEventEntry("ev-1", "cam-1", "Front Cam", "package", "Package delivered at porch", 2000L, listOf("package")),
        CameraEventEntry("ev-2", "cam-1", "Front Cam", "motion", "Motion detected in driveway", 1000L, listOf("motion")),
    )

    private val engine = GeminiForHomeEngine(clockMs = { 5000L })

    @Test
    fun askHomeLightsGermanAndEnglish() = runTest {
        val de = engine.process("Welche Lichter sind an?", listOf(structure), events) as GeminiHomeResponse.Answer
        assertEquals(2, de.matchedDevices.size)
        assertTrue(de.text.contains("Wohnzimmer Licht"))

        val en = engine.process("Which lights are on?", listOf(structure), events) as GeminiHomeResponse.Answer
        assertEquals(2, en.matchedDevices.size)
        assertTrue(en.text.contains("light(s) on"))
    }

    @Test
    fun commandWithExceptionClauseExcludesKitchen() {
        val resDe = engine.parseCommands("Alle Lichter außer Küche aus", listOf(structure))
        assertEquals(listOf("light-living"), resDe.commands.map { it.deviceId })
        assertEquals("turn_off", resDe.commands.first().command)
        assertEquals(listOf("Küche"), resDe.excludedRoomNames)

        val enStruct = structure.copy(
            rooms = structure.rooms.map { r -> if (r.id == "kitchen") r.copy(name = "Kitchen") else r },
        )
        val resEn = engine.parseCommands("Turn off all lights except kitchen", listOf(enStruct))
        assertEquals(listOf("light-living"), resEn.commands.map { it.deviceId })
        assertEquals("turn_off", resEn.commands.first().command)
    }

    @Test
    fun brightnessAndThermostatCommands() {
        val dim = engine.parseCommands("Wohnzimmer auf 30%", listOf(structure))
        assertEquals(1, dim.commands.size)
        assertEquals("brightness", dim.commands.first().traitName)
        assertEquals("30", dim.commands.first().params["percent"])

        val heat = engine.parseCommands("Wohnzimmer Thermostat auf 22 grad", listOf(structure))
        assertEquals("thermostat", heat.commands.first().traitName)
        assertEquals("22.0", heat.commands.first().params["celsius"])
    }

    @Test
    fun helpMeCreateAutomationDraftBuilder() = runTest {
        val res = engine.process(
            "Abends um 22 Uhr Wohnzimmer aus und Haustür verriegeln",
            listOf(structure),
            events,
        ) as GeminiHomeResponse.AutomationDraftResult
        assertTrue(res.draft.isValid)
        assertEquals("22:00", res.draft.trigger.cronOrTime)
        assertEquals(2, res.draft.actions.size)
        assertTrue(res.draft.actions.any { it.targetId == "light-living" && it.command == "turn_off" })
        assertTrue(res.draft.actions.any { it.targetId == "lock-front" && it.command == "lock" })
    }

    @Test
    fun homeBriefAndEventSearch() = runTest {
        val brief = engine.buildHomeBrief(listOf(structure), events, locale = "en")
        assertEquals(2, brief.activeLightsCount)
        assertEquals(1, brief.unlockedLocksCount)
        assertEquals(2, brief.recentEventsCount)

        val pkgDe = engine.process("Wurden heute Pakete geliefert?", listOf(structure), events) as GeminiHomeResponse.Answer
        assertEquals(listOf("ev-1"), pkgDe.matchedEvents.map { it.id })

        val pkgEn = engine.process("Were any packages delivered today?", listOf(structure), events) as GeminiHomeResponse.Answer
        assertEquals(listOf("ev-1"), pkgEn.matchedEvents.map { it.id })
    }

    @Test
    fun relayProtocolRoundTrip() {
        val snapshot = GoogleHomeSnapshot(
            structures = listOf(structure),
            automations = listOf(
                GoogleHomeAutomation(
                    id = "auto-1",
                    name = "Night Lock",
                    structureId = "home-1",
                    trigger = GoogleHomeTrigger("time", "Daily at 22:00", "22:00"),
                    actions = listOf(GoogleHomeActionSpec("lock-front", "Haustür", "lock", "lock")),
                ),
            ),
            cameraEvents = events,
            updatedAtMs = 9999L,
            sourceDeviceId = "pixel-9",
        )
        val decoded = GoogleHomeRelayProtocol.decodeSnapshot(GoogleHomeRelayProtocol.encodeSnapshot(snapshot)).getOrThrow()
        assertEquals("pixel-9", decoded.sourceDeviceId)
        assertEquals(4, decoded.structures.first().allDevices().size)
        assertEquals(1, decoded.automations.size)
        assertEquals(2, decoded.cameraEvents.size)

        val cmd = GoogleHomeCommand("light-living", "brightness", "set_brightness", mapOf("percent" to "30"), "req-1")
        val decodedCmd = GoogleHomeRelayProtocol.decodeCommand(GoogleHomeRelayProtocol.encodeCommand(cmd)).getOrThrow()
        assertEquals(cmd, decodedCmd)
    }

    @Test
    fun llmEscalationAndGracefulFallback() = runTest {
        val server = MockWebServer()
        server.enqueue(
            MockResponse().setBody(
                """{"choices":[{"message":{"content":"LLM says: porch camera saw a package."}}]}""",
            ),
        )
        server.start()
        try {
            val llmEngine = GeminiForHomeEngine(GeminiLlmClient())
            val ok = llmEngine.process(
                "Explain home energy status",
                listOf(structure),
                events,
                GeminiLlmConfig(server.url("/v1").toString(), "test-key", "auto/fast"),
            ) as GeminiHomeResponse.Answer
            assertTrue(ok.usedLlm)
            assertTrue(ok.text.contains("LLM says"))

            server.enqueue(MockResponse().setResponseCode(500))
            val fallback = llmEngine.process(
                "Explain home energy status",
                listOf(structure),
                events,
                GeminiLlmConfig(server.url("/v1").toString(), "test-key", "auto/fast"),
            ) as GeminiHomeResponse.Answer
            assertFalse(fallback.usedLlm)
            assertTrue(fallback.text.contains("devices online"))
        } finally {
            server.shutdown()
        }
    }
}
