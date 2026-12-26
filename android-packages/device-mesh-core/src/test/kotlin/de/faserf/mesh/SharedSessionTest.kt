// SPDX-License-Identifier: MIT
package de.faserf.mesh

import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SharedSessionTest {

    private fun sampleStateJson(
        sessionId: String = "sess-1",
        shareToken: String = "tok-1",
        active: Boolean = true,
        guestSkipOverride: Boolean? = null,
    ): JSONObject {
        val perms = SharedSessionPermissions(queueAdd = true, playbackSkip = false)
        val overrides = guestSkipOverride?.let { SharedSessionPermissionOverrides(playbackSkip = it) }
        return SharedSessionState(
            sessionId = sessionId,
            shareToken = shareToken,
            title = "Lounge Session",
            hostDeviceId = "pc-1",
            hostName = "Desktop",
            active = active,
            config = SharedSessionConfig(
                appKind = SharedSessionAppKind.MUSIC_HUB,
                playbackMode = SharedPlaybackMode.HOST_SPEAKER,
                queueMode = SharedQueueMode.ROUND_ROBIN,
                maxParticipants = 16,
                passwordRequired = true,
                knockToJoin = true,
                voteToSkipThreshold = 0.6,
                guestRateLimitPerMin = 12,
                idleTtlMinutes = 90,
                permissions = perms,
            ),
            participants = listOf(
                SharedSessionParticipant("host-1", "Desktop", SharedParticipantStatus.ACTIVE, isHost = true, joinedAtEpochMs = 1_000L),
                SharedSessionParticipant("g-1", "Alex", SharedParticipantStatus.ACTIVE, permissionOverrides = overrides, joinedAtEpochMs = 2_000L),
            ),
            queue = listOf(
                SharedSessionQueueItem("q-1", "Track One", "Artist", provider = "music_hub", durationMs = 180_000L, addedByGuestId = "g-1", addedByName = "Alex"),
            ),
            queueIndex = 0,
            isPlaying = true,
            positionMs = 12_000L,
            durationMs = 180_000L,
            voteToSkipCount = 1,
            voteToSkipNeeded = 2,
            serverTimestampMs = 5_000L,
            expiresAtEpochMs = 95_000L,
        ).toJson()
    }

    @Test
    fun `json roundtrip preserves config permissions overrides queue and event`() {
        val basePerms = SharedSessionPermissions(queueAdd = true, playbackSkip = false, volumeControl = false)
        val overrides = SharedSessionPermissionOverrides(playbackSkip = true)
        val effective = basePerms.applyOverrides(overrides)
        assertTrue(effective.playbackSkip)
        assertTrue(effective.queueAdd)
        assertFalse(effective.volumeControl)

        val parsed = SharedSessionState.fromJson(sampleStateJson(guestSkipOverride = true))
        assertEquals("sess-1", parsed.sessionId)
        assertEquals(SharedSessionAppKind.MUSIC_HUB, parsed.config.appKind)
        assertEquals(SharedQueueMode.ROUND_ROBIN, parsed.config.queueMode)
        assertEquals(16, parsed.config.maxParticipants)
        assertTrue(parsed.config.passwordRequired)
        assertEquals(0.6, parsed.config.voteToSkipThreshold, 0.001)
        assertEquals(true, parsed.participants[1].permissionOverrides?.playbackSkip)
        assertEquals("Track One", parsed.queue.first().title)

        val event = SharedSessionEvent(
            type = SharedSessionEventType.REACTION,
            sessionId = "sess-1",
            timestampMs = 7_000L,
            actorId = "g-1",
            emoji = "🔥",
        )
        val parsedEvent = SharedSessionEvent.fromJson(event.toJson())
        assertEquals(SharedSessionEventType.REACTION, parsedEvent.type)
        assertEquals("🔥", parsedEvent.emoji)
        assertNull(parsedEvent.state)
    }

    @Test
    fun `create join password permissions rotateLink and end hit expected endpoints`() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val baseUrl = server.url("").toString().trimEnd('/')
            val client = SharedSessionClient()

            // createSession
            server.enqueue(MockResponse().setResponseCode(201).setBody(JSONObject().put("session", sampleStateJson()).toString()))
            val created = client.createSession(
                baseUrl,
                bearerToken = "host-jwt",
                request = SharedSessionCreateRequest(
                    title = "Lounge Session",
                    hostDeviceId = "pc-1",
                    hostName = "Desktop",
                    config = SharedSessionConfig(passwordRequired = true, knockToJoin = true),
                    password = "secret",
                ),
            ).getOrThrow()
            assertEquals("sess-1", created.sessionId)
            val createReq = server.takeRequest()
            assertEquals("POST", createReq.method)
            assertEquals("/api/v1/sessions", createReq.path)
            assertEquals("Bearer host-jwt", createReq.getHeader("Authorization"))
            assertEquals("secret", JSONObject(createReq.body.readUtf8()).getString("password"))

            // joinSession with password failure then success
            server.enqueue(MockResponse().setResponseCode(403).setBody("""{"error":"invalid_password"}"""))
            val denied = client.joinSession(baseUrl, "tok-1", SharedSessionJoinRequest("Alex", password = "wrong"))
            assertTrue(denied.isFailure)
            val deniedReq = server.takeRequest()
            assertEquals("/api/v1/join/tok-1", deniedReq.path)
            assertEquals("wrong", JSONObject(deniedReq.body.readUtf8()).getString("password"))

            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    JSONObject()
                        .put("guestId", "g-1")
                        .put("guestToken", "guest-jwt")
                        .put("status", "active")
                        .put("state", sampleStateJson())
                        .toString(),
                ),
            )
            val joined = client.joinSession(baseUrl, "tok-1", SharedSessionJoinRequest("Alex", password = "secret")).getOrThrow()
            assertEquals("g-1", joined.guestId)
            assertEquals(SharedParticipantStatus.ACTIVE, joined.status)
            server.takeRequest()

            // updateGuestPermissions
            server.enqueue(MockResponse().setResponseCode(200).setBody(JSONObject().put("state", sampleStateJson(guestSkipOverride = true)).toString()))
            val updated = client.updateGuestPermissions(
                baseUrl,
                sessionId = "sess-1",
                guestId = "g-1",
                overrides = SharedSessionPermissionOverrides(playbackSkip = true),
                bearerToken = "host-jwt",
            ).getOrThrow()
            assertEquals(true, updated.participants[1].permissionOverrides?.playbackSkip)
            val permReq = server.takeRequest()
            assertEquals("PATCH", permReq.method)
            assertEquals("/api/v1/sessions/sess-1/participants/g-1/permissions", permReq.path)
            assertTrue(JSONObject(permReq.body.readUtf8()).getJSONObject("permissionOverrides").getBoolean("playbackSkip"))

            // rotateLink
            server.enqueue(MockResponse().setResponseCode(200).setBody(JSONObject().put("session", sampleStateJson(shareToken = "tok-2")).toString()))
            val rotated = client.rotateLink(baseUrl, "sess-1", bearerToken = "host-jwt").getOrThrow()
            assertEquals("tok-2", rotated.shareToken)
            val rotateReq = server.takeRequest()
            assertEquals("POST", rotateReq.method)
            assertEquals("/api/v1/sessions/sess-1/rotate-link", rotateReq.path)

            // endSession
            server.enqueue(MockResponse().setResponseCode(204))
            val ended = client.endSession(baseUrl, "sess-1", bearerToken = "host-jwt")
            assertTrue(ended.isSuccess)
            val endReq = server.takeRequest()
            assertEquals("DELETE", endReq.method)
            assertEquals("/api/v1/sessions/sess-1", endReq.path)
        } finally {
            server.shutdown()
        }
    }
}
