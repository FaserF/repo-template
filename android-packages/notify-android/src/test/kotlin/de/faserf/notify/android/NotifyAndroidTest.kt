// SPDX-License-Identifier: MIT
package de.faserf.notify.android

import android.content.Context
import de.faserf.notify.LiveCardSpec
import de.faserf.notify.NotificationEnvelope
import de.faserf.notify.NotifyAction
import de.faserf.notify.TriageTier
import java.nio.charset.StandardCharsets
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NotifyAndroidTest {
    @Test
    fun unifiedOverlayRendererConsolidatesBadgeCountProgressDetailsActionsAndSilentPill() {
        val interactiveEnv = NotificationEnvelope(
            id = "n-1",
            replaceTag = "dryer_job",
            title = "Dryer Cycle",
            message = "Drying towels",
            badge = "laundry",
            occurrenceCount = 5,
            triageTier = TriageTier.URGENT,
            expandableDetails = "Temp: 62C\nHumidity: 18%",
            position = "bottom_start",
            durationSeconds = 12,
            actions = listOf(
                NotifyAction("ok", "OK"),
                NotifyAction("snooze", "2h"),
                NotifyAction("mute", "Mute"),
                NotifyAction("extra_ignored", "Extra"),
            ),
            liveCard = LiveCardSpec(progress = 84, statusText = "Drying", etaText = "9m left"),
        )

        val model = UnifiedOverlayRenderer.buildModel(interactiveEnv)
        assertEquals("dryer_job", model.id)
        assertEquals("LAUNDRY", model.badgeLabel)
        assertEquals("×5", model.occurrencePill)
        assertEquals(84, model.progressPercent)
        assertEquals("Drying • 9m left", model.etaLabel)
        assertEquals("Temp: 62C\nHumidity: 18%", model.expandableDetails)
        assertEquals(3, model.actions.size)
        assertTrue(model.interactive)
        assertFalse(model.silentHudPill)
        assertEquals("#F97316", model.accentHex)
        assertEquals(OverlayAnchor.BOTTOM_START, model.anchor)
        assertEquals(12_000L, model.durationMs)

        val silentEnv = interactiveEnv.copy(triageTier = TriageTier.SILENT, silent = true, accentHex = "not-a-color")
        val silentModel = UnifiedOverlayRenderer.buildModel(silentEnv)
        assertTrue(silentModel.silentHudPill)
        assertFalse(silentModel.interactive)
        assertTrue(silentModel.actions.isEmpty())
        assertEquals("", silentModel.expandableDetails)
        assertEquals("#38BDF8", silentModel.accentHex)
    }

    @Test
    fun unifiedOverlayRendererWindowFlagsNeverStealFocusOnPhoneOrWhenSuppressed() {
        val notFocusable = android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        val notTouchable = android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE

        // Phone: never focusable even when interactive
        val phoneFlags = UnifiedOverlayRenderer.resolveWindowFlags(
            isTv = false,
            interactive = true,
            anchor = OverlayAnchor.TOP_END,
            suppressFocusSteal = false,
        )
        assertTrue((phoneFlags and notFocusable) != 0)
        assertEquals(0, phoneFlags and notTouchable)

        // TV interactive without focus suppression: keeps D-Pad focusability
        val tvInteractiveFlags = UnifiedOverlayRenderer.resolveWindowFlags(
            isTv = true,
            interactive = true,
            anchor = OverlayAnchor.TOP_END,
            suppressFocusSteal = false,
        )
        assertEquals(0, tvInteractiveFlags and notFocusable)
        assertEquals(0, tvInteractiveFlags and notTouchable)

        // TV interactive with active IME / non-urgent suppression: non-focusable, still touchable
        val tvSuppressedFlags = UnifiedOverlayRenderer.resolveWindowFlags(
            isTv = true,
            interactive = true,
            anchor = OverlayAnchor.TOP_END,
            suppressFocusSteal = true,
        )
        assertTrue((tvSuppressedFlags and notFocusable) != 0)
        assertEquals(0, tvSuppressedFlags and notTouchable)

        // TV non-interactive: non-focusable + non-touchable
        val tvPassiveFlags = UnifiedOverlayRenderer.resolveWindowFlags(
            isTv = true,
            interactive = false,
            anchor = OverlayAnchor.TOP_END,
        )
        assertTrue((tvPassiveFlags and notFocusable) != 0)
        assertTrue((tvPassiveFlags and notTouchable) != 0)
    }

    @Test
    fun unifiedPushContractAndWakeReceiverHandleMessageNewEndpointAndTokenFiltering() {
        val received = mutableListOf<NotificationEnvelope>()
        val endpoints = mutableListOf<String>()
        val unregistered = mutableListOf<String>()
        val failures = mutableListOf<String>()

        val receiver = NtfyUnifiedPushWakeReceiver(
            expectedToken = "tok-tv-1",
            listener = object : NtfyUnifiedPushWakeReceiver.Listener {
                override fun onEnvelopeReceived(context: Context?, token: String, envelope: NotificationEnvelope) {
                    received.add(envelope)
                }

                override fun onNewEndpoint(context: Context?, token: String, endpoint: String) {
                    endpoints.add(endpoint)
                }

                override fun onUnregistered(context: Context?, token: String) {
                    unregistered.add(token)
                }

                override fun onRegistrationFailed(context: Context?, token: String, reason: String) {
                    failures.add(reason)
                }
            },
        )

        // Wrong token is rejected
        assertFalse(
            receiver.dispatchIntentData(
                context = null,
                action = UnifiedPushContract.ACTION_MESSAGE,
                token = "wrong-token",
                bytesMessage = """{"id":"x","title":"Ignored"}""".toByteArray(StandardCharsets.UTF_8),
            ),
        )
        assertTrue(received.isEmpty())

        // Direct NotificationEnvelope bytes over org.unifiedpush.android.connector.MESSAGE
        val directBytes = """{"id":"door-1","title":"Front Door","message":"Person detected","badge":"Camera","occurrence_count":2}"""
            .toByteArray(StandardCharsets.UTF_8)
        assertTrue(
            receiver.dispatchIntentData(
                context = null,
                action = UnifiedPushContract.ACTION_MESSAGE,
                token = "tok-tv-1",
                bytesMessage = directBytes,
            ),
        )
        assertEquals(1, received.size)
        assertEquals("Front Door", received.single().title)
        assertEquals(2, received.single().occurrenceCount)

        // Endpoint registration, failure, and unregister callbacks
        assertTrue(
            receiver.dispatchIntentData(
                context = null,
                action = UnifiedPushContract.ACTION_NEW_ENDPOINT,
                token = "tok-tv-1",
                endpoint = "https://ntfy.example.invalid/up_topic?up=1",
            ),
        )
        assertTrue(
            receiver.dispatchIntentData(
                context = null,
                action = UnifiedPushContract.ACTION_REGISTRATION_FAILED,
                token = "tok-tv-1",
                reason = "NETWORK_ERROR",
            ),
        )
        assertTrue(
            receiver.dispatchIntentData(
                context = null,
                action = UnifiedPushContract.ACTION_UNREGISTERED,
                token = "tok-tv-1",
            ),
        )
        assertEquals(listOf("https://ntfy.example.invalid/up_topic?up=1"), endpoints)
        assertEquals(listOf("NETWORK_ERROR"), failures)
        assertEquals(listOf("tok-tv-1"), unregistered)
    }

    @Test
    fun ntfyWakeClientPollsNdjsonAndStreamsSseWithBearerAuth() {
        val server = MockWebServer()
        server.start()
        try {
            val baseUrl = server.url("/").toString().trimEnd('/')
            val spec = NtfyWakeSpec(baseUrl = baseUrl, topic = "hermes_wake", authToken = "test-bearer")
            assertEquals("$baseUrl/hermes_wake/sse?since=latest", spec.sseUrl())
            assertEquals("$baseUrl/hermes_wake?up=1", spec.unifiedPushEndpoint())

            val ndjson = listOf(
                """{"id":"open1","time":1700000000,"event":"open","topic":"hermes_wake"}""",
                """{"id":"m1","time":1700000001,"event":"message","topic":"hermes_wake","title":"Garage","message":"Door left open","priority":4}""",
                """{"id":"m2","time":1700000002,"event":"message","topic":"hermes_wake","message":"{\"id\":\"env-embedded\",\"title\":\"Autopilot\",\"message\":\"Backup done\",\"badge\":\"Hub\"}"}""",
            ).joinToString("\n")
            server.enqueue(MockResponse().setResponseCode(200).setBody(ndjson))

            val client = NtfyWakeClient(spec)
            val frames = client.pollOnce(since = "all")
            val pollReq = server.takeRequest()
            assertEquals("Bearer test-bearer", pollReq.getHeader("Authorization"))
            assertEquals("/hermes_wake/json?poll=1&since=all", pollReq.path)
            assertEquals(2, frames.size)
            assertEquals(TriageTier.URGENT, frames[0].envelope.triageTier)
            assertEquals("Garage", frames[0].envelope.title)
            assertEquals("env-embedded", frames[1].envelope.id)
            assertEquals("Hub", frames[1].envelope.badge)

            val sseBody = """
                event: open
                data: {"id":"o1","event":"open"}

                event: keepalive
                data: {"id":"k1","event":"keepalive"}

                data: {"id":"s1","time":1700000010,"event":"message","topic":"hermes_wake","title":"Washer","message":"Done","priority":3}
            """.trimIndent() + "\n"
            server.enqueue(MockResponse().setResponseCode(200).setBody(sseBody))

            val streamed = mutableListOf<NtfyWakeFrame>()
            client.streamSse(since = "m2") { frame -> streamed.add(frame) }
            val sseReq = server.takeRequest()
            assertEquals("/hermes_wake/sse?since=m2", sseReq.path)
            assertNotNull(streamed.singleOrNull())
            assertEquals("s1", streamed.single().cursorId)
            assertEquals("Washer", streamed.single().envelope.title)
        } finally {
            server.shutdown()
        }
    }
}
