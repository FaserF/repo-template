// SPDX-License-Identifier: MIT
package de.faserf.notify

import java.nio.file.Files
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NotifyCoreTest {
    @Test
    fun notificationEnvelopeAndScreensaverPayloadRoundTripCleanly() {
        val raw = """
            {
              "id": "env-1",
              "replace_tag": "washer_cycle",
              "thread_id": "sp_laundry",
              "title": "Washer Active",
              "message": "Cotton 40C",
              "source_label": "Laundry",
              "occurrence_count": 3,
              "triage_tier": "urgent",
              "badge_count": 2,
              "expandable_details": "420W draw",
              "actions": [{"id": "snooze", "label": "Snooze 1h", "undo": true}],
              "live_card": {
                "progress": 68,
                "eta_text": "18m left",
                "checklist": [{"id": "detergent", "label": "Refill tray", "checked": true}]
              }
            }
        """.trimIndent()

        val parsed = NotificationEnvelope.fromJson(raw)
        assertEquals("washer_cycle", parsed.effectiveId)
        assertEquals("Laundry", parsed.badge)
        assertEquals(3, parsed.occurrenceCount)
        assertEquals(TriageTier.URGENT, parsed.triageTier)
        assertFalse(parsed.isSilentHud)
        assertEquals("#F97316", parsed.resolvedAccentHex)
        assertEquals(68, parsed.liveCard?.progress)
        assertEquals(true, parsed.liveCard?.checklist?.first()?.checked)

        val payload = ScreensaverLivePayload(
            timestampMs = 1700000000000L,
            scenarioLabel = "Cinema Evening",
            haOnline = true,
            autopilot = AutopilotStatusBadge(mode = "guardian", label = "Autopilot Active", active = true, pendingApprovals = 1),
            appliances = listOf(ScreensaverApplianceCard(id = "washer", name = "Washer", stateLabel = "Spinning", progressPercent = 68, etaMinutes = 18)),
            activeNotices = listOf(parsed),
            kpiPills = listOf("21.5°C Living Room", "Solar 1.8 kW"),
            weatherWarning = "Frost tonight",
        )
        val decoded = ScreensaverLivePayload.fromJson(payload.toJsonString())
        assertEquals("Cinema Evening", decoded.scenarioLabel)
        assertEquals(1, decoded.autopilot?.pendingApprovals)
        assertEquals(68, decoded.appliances.single().progressPercent)
        assertEquals("washer_cycle", decoded.activeNotices.single().replaceTag)
        assertEquals(listOf("21.5°C Living Room", "Solar 1.8 kW"), decoded.kpiPills)
    }

    @Test
    fun speechSanitizerStripsThoughtsHtmlMarkdownAndChunksTo320Chars() {
        val noisy = """
            <think>Internal chain-of-thought reasoning here</think>
            <thought>Second hidden thought</thought>
            <p>Hallo! Wie geht's?&nbsp;Die **Waschmaschine** ist fertig &amp; bereit.</p>
            Siehe [Waschkeller Status](https://ha.example.invalid/laundry) oder `sensor.washer_state`
            ```json
            {"ignored": true}
            ```
            Anführungszeichen Test Quote Ende!
        """.trimIndent()

        val clean = SpeechSanitizer.sanitize(noisy)
        assertFalse(clean.contains("chain-of-thought"))
        assertFalse(clean.contains("<p>"))
        assertFalse(clean.contains("https://"))
        assertFalse(clean.contains("ignored"))
        assertFalse(clean.lowercase().contains("anführungszeichen"))
        assertFalse(clean.lowercase().contains("quote"))
        assertFalse(clean.contains("'"))
        assertTrue(clean.contains("gehts"))
        assertTrue(clean.contains("Waschmaschine ist fertig & bereit"))
        assertTrue(clean.contains("Waschkeller Status"))
        assertTrue(clean.contains("sensor.washer state") || clean.contains("sensor.washer_state"))

        val longText = (1..14).joinToString(" ") { idx ->
            "Satz Nummer $idx berichtet über den aktuellen Energieverbrauch im Smart Home System."
        }
        val chunks = SpeechSanitizer.chunkClauses(longText, maxChars = 320)
        assertTrue(chunks.size >= 3)
        assertTrue(chunks.all { it.length <= 320 })

        val budgeted = SpeechSanitizer.fitSpeechBudget(longText, alreadySpoken = 120, maxChars = 320)
        assertTrue(budgeted.length <= 201)
        assertTrue(budgeted.isNotBlank())

        val stream = "Erster kurzer Teilsatz, und danach folgt ein zweiter vollständiger Satz! ```unclosed code"
        val first = SpeechSanitizer.nextSpeakableChunk(stream, 0, isFirst = true)
        assertNotNull(first)
        assertEquals("Erster kurzer Teilsatz,", first!!.first)
        val second = SpeechSanitizer.nextSpeakableChunk(stream, first.second, isFirst = false)
        assertNotNull(second)
        assertTrue(second!!.first.contains("zweiter vollständiger Satz"))
        assertNull(SpeechSanitizer.nextSpeakableChunk(stream, second.second, isFirst = false))
    }

    @Test
    fun offlineRetryQueueAndMultiEndpointFallbackResolverPersistAndRecover() = runTest {
        val dir = Files.createTempDirectory("notify-core-test").toFile()
        try {
            var now = 10_000L
            val queueFile = dir.resolve("retry-queue.json")
            val queue = OfflineRetryQueue(storageFile = queueFile, maxEntries = 2, baseBackoffMs = 1_000L, clock = { now })

            queue.enqueue("/api/a", """{"n":1}""", dedupeKey = "dup")
            queue.enqueue("/api/a", """{"n":2}""", dedupeKey = "dup")
            assertEquals(1, queue.size())
            assertEquals("""{"n":2}""", queue.peekAll().single().payloadJson)

            queue.enqueue("/api/b", """{"n":3}""")
            queue.enqueue("/api/c", """{"n":4}""")
            assertEquals(2, queue.size())
            assertEquals(listOf("/api/b", "/api/c"), queue.peekAll().map { it.endpointPath })

            // Reload from disk in fresh instance
            val reloaded = OfflineRetryQueue(storageFile = queueFile, maxEntries = 2, baseBackoffMs = 1_000L, clock = { now })
            assertEquals(2, reloaded.size())

            val firstFlush = reloaded.flushDue(nowMs = now) { DeliveryOutcome.RETRYABLE_FAILURE }
            assertEquals(1, firstFlush.deferred)
            assertEquals(11_000L, reloaded.peekAll().first().nextAttemptAtMs)

            now = 12_000L
            val secondFlush = reloaded.flushDue(nowMs = now) { entry ->
                if (entry.endpointPath == "/api/b") DeliveryOutcome.DELIVERED else DeliveryOutcome.PERMANENT_FAILURE
            }
            assertEquals(1, secondFlush.delivered)
            assertEquals(1, secondFlush.droppedPermanent)
            assertEquals(0, reloaded.size())

            // Multi-endpoint fallback: Primary Hub -> HA Direct -> Cached Snapshot
            val snapFile = dir.resolve("screensaver-snap.json")
            val resolver = MultiEndpointFallbackResolver.forScreensaverPayload(snapFile, clock = { now })

            val fromHub = resolver.resolve(
                fetchPrimaryHub = { ScreensaverLivePayload(scenarioLabel = "Hub Live") },
                fetchHaDirect = { ScreensaverLivePayload(scenarioLabel = "HA Direct") },
            )
            assertEquals(ResolvedSource.PRIMARY_HUB, fromHub?.source)
            assertFalse(fromHub!!.stale)

            val fromHa = resolver.resolve(
                fetchPrimaryHub = { error("Hub unreachable") },
                fetchHaDirect = { ScreensaverLivePayload(scenarioLabel = "HA Direct") },
            )
            assertEquals(ResolvedSource.HA_DIRECT, fromHa?.source)
            assertEquals("HA Direct", fromHa?.value?.scenarioLabel)

            val fromCache = resolver.resolve(
                fetchPrimaryHub = { null },
                fetchHaDirect = { error("HA offline") },
            )
            assertEquals(ResolvedSource.CACHED_SNAPSHOT, fromCache?.source)
            assertTrue(fromCache!!.stale)
            assertEquals("HA Direct", fromCache.value.scenarioLabel)
        } finally {
            dir.deleteRecursively()
        }
    }
}
