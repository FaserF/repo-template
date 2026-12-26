// SPDX-License-Identifier: MIT
package de.faserf.cinemaproto

import de.faserf.cinemaproto.api.ExternalIds
import de.faserf.cinemaproto.api.LiveTvApi
import de.faserf.cinemaproto.api.MediaItem
import de.faserf.cinemaproto.api.MediaServerHttpTransport
import de.faserf.cinemaproto.api.MediaSource
import de.faserf.cinemaproto.offline.EpisodeSyncCandidate
import de.faserf.cinemaproto.offline.OfflineDownloadState
import de.faserf.cinemaproto.offline.OfflineMediaRecord
import de.faserf.cinemaproto.offline.OfflineSyncRule
import de.faserf.cinemaproto.offline.SyncRuleEvaluator
import de.faserf.cinemaproto.offline.SyncRuleScope
import de.faserf.cinemaproto.sync.MediaDescriptor
import de.faserf.cinemaproto.sync.RelayProtocolV2
import de.faserf.cinemaproto.sync.RelayServerFrame
import de.faserf.cinemaproto.sync.RoomTitleResolver
import de.faserf.cinemaproto.sync.WatchPartyRelayV2Client
import de.faserf.cinemaproto.vault.MediaServerConfig
import de.faserf.cinemaproto.vault.MediaServerKind
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class Wave3ProtocolParityTest {
    @Test
    fun `relay protocol v2 encodes all 9 client frames and decodes all 12 server frames`() {
        val token = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32) { it.toByte() })
        assertTrue(RelayProtocolV2.isValidReconnectToken(token))
        assertFalse(RelayProtocolV2.isValidReconnectToken("too-short"))

        assertEquals("create", WatchPartyRelayV2Client.encodeCreate("ABC234", "p1", "Host").getString("type"))
        assertEquals("join", WatchPartyRelayV2Client.encodeJoin("ABC234", "p2", "Guest").getString("type"))
        assertEquals("resume", WatchPartyRelayV2Client.encodeResume("ABC234", "p2", token).getString("type"))
        assertEquals("broadcast", WatchPartyRelayV2Client.encodeBroadcast("ABC234", JSONObject().put("k", 1)).getString("type"))
        assertEquals("sendTo", WatchPartyRelayV2Client.encodeSendTo("ABC234", "p2", JSONObject().put("k", 2)).getString("type"))
        assertEquals("ping", WatchPartyRelayV2Client.encodePing(7L).getString("type"))
        assertEquals("leave", WatchPartyRelayV2Client.encodeLeave("ABC234").getString("type"))
        assertEquals("endSession", WatchPartyRelayV2Client.encodeEndSession("ABC234").getString("type"))
        assertEquals("transferHost", WatchPartyRelayV2Client.encodeTransferHost("ABC234", "p2").getString("type"))

        assertTrue(WatchPartyRelayV2Client.decodeServerFrame("""{"type":"created","sessionId":"ABC234","peerId":"p1","hostPeerId":"p1","reconnectToken":"$token","peers":[]}""") is RelayServerFrame.Created)
        assertTrue(WatchPartyRelayV2Client.decodeServerFrame("""{"type":"joined","sessionId":"ABC234","peerId":"p2","hostPeerId":"p1","reconnectToken":"$token","peers":[]}""") is RelayServerFrame.Joined)
        assertTrue(WatchPartyRelayV2Client.decodeServerFrame("""{"type":"resumed","sessionId":"ABC234","peerId":"p2","hostPeerId":"p1","reconnectToken":"$token","peers":[]}""") is RelayServerFrame.Resumed)
        assertTrue(WatchPartyRelayV2Client.decodeServerFrame("""{"type":"peerJoined","sessionId":"ABC234","peer":{"peerId":"p3","displayName":"Lee"}}""") is RelayServerFrame.PeerJoined)
        assertTrue(WatchPartyRelayV2Client.decodeServerFrame("""{"type":"peerLeft","sessionId":"ABC234","peerId":"p3"}""") is RelayServerFrame.PeerLeft)
        assertTrue(WatchPartyRelayV2Client.decodeServerFrame("""{"type":"message","sessionId":"ABC234","fromPeerId":"p1","payload":{"action":"play"}}""") is RelayServerFrame.Message)
        assertTrue(WatchPartyRelayV2Client.decodeServerFrame("""{"type":"error","code":"room_full","message":"full"}""") is RelayServerFrame.Error)
        assertTrue(WatchPartyRelayV2Client.decodeServerFrame("""{"type":"pong","id":7,"serverTime":1234}""") is RelayServerFrame.Pong)
        assertTrue(WatchPartyRelayV2Client.decodeServerFrame("""{"type":"left","sessionId":"ABC234"}""") is RelayServerFrame.Left)
        assertTrue(WatchPartyRelayV2Client.decodeServerFrame("""{"type":"ended","sessionId":"ABC234"}""") is RelayServerFrame.Ended)
        assertTrue(WatchPartyRelayV2Client.decodeServerFrame("""{"type":"hostChanged","sessionId":"ABC234","hostPeerId":"p2"}""") is RelayServerFrame.HostChanged)
        assertTrue(WatchPartyRelayV2Client.decodeServerFrame("""{"type":"hostTransferEligibility","sessionId":"ABC234","eligible":true,"candidatePeerIds":["p2"]}""") is RelayServerFrame.HostTransferEligibility)
    }

    @Test
    fun `room title resolver ranks exact shortcut over imdb over file match over title`() {
        val desc = MediaDescriptor(
            imdb = "tt0078748",
            tmdb = "348",
            type = "movie",
            title = "Alien",
            durationMs = 7_020_000L,
            sourceServerId = "srv-a",
            sourceItemId = "item-1",
            sourceMediaSourceId = "ver-1",
            fileName = "Alien.mkv",
            sizeBytes = 5_000_000L,
        )
        val exact = MediaItem("item-1", "srv-a", MediaServerKind.JELLYFIN, "Alien", "Movie", runTimeMs = 7_020_000L, mediaSources = listOf(MediaSource("ver-1")))
        val byImdb = MediaItem("item-2", "srv-b", MediaServerKind.EMBY, "Alien (DC)", "Movie", runTimeMs = 7_020_000L, externalIds = ExternalIds(imdbId = "tt0078748"))
        val byFile = MediaItem("item-3", "srv-c", MediaServerKind.JELLYFIN, "Copy", "Movie", runTimeMs = 7_020_000L, mediaSources = listOf(MediaSource("s3", path = "/media/Alien.mkv", sizeBytes = 5_000_000L)))
        val byTitle = MediaItem("item-4", "srv-d", MediaServerKind.EMBY, "Alien", "Movie", runTimeMs = 7_020_000L)

        val ranked = RoomTitleResolver.resolve(desc, listOf(byTitle, byFile, byImdb, exact))
        assertEquals(listOf("item-1", "item-2", "item-3", "item-4"), ranked.map { it.item.id })
        assertEquals(listOf("exact_version", "imdb", "file_match", "title"), ranked.map { it.matchReason })
    }

    @Test
    fun `jellyfin and emby dialects use proper auth params, websocket paths, and capabilities`() = runTest {
        val server = MockWebServer()
        var lastCapBody = ""
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.path == "/Sessions/Capabilities/Full") {
                    lastCapBody = request.body.readUtf8()
                    return MockResponse().setResponseCode(204)
                }
                return MockResponse().setBody("{}")
            }
        }
        server.start()
        try {
            val base = server.url("/").toString().trimEnd('/')
            val jf = MediaServerHttpTransport(MediaServerConfig("jf", "JF", MediaServerKind.JELLYFIN, listOf(base), userId = "u1", token = "tok"), OkHttpClient())
            val emby = MediaServerHttpTransport(MediaServerConfig("em", "Emby", MediaServerKind.EMBY, listOf(base), userId = "u1", token = "tok"), OkHttpClient())

            assertTrue(jf.buildWebSocketUrl().contains("/socket?ApiKey=tok"))
            assertTrue(emby.buildWebSocketUrl().contains("/embywebsocket?api_key=tok"))
            emby.postCapabilitiesFull()
            assertTrue(lastCapBody.contains("SupportsMediaControl"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `sync rule evaluator supports show, season, collection, and playlist scopes`() {
        val candidates = listOf(
            EpisodeSyncCandidate("e1", "ser1", "s1", seasonNumber = 1, episodeNumber = 1, played = true, collectionIds = setOf("col1"), playlistIds = setOf("pl1"), sortOrder = 1),
            EpisodeSyncCandidate("e2", "ser1", "s1", seasonNumber = 1, episodeNumber = 2, played = false, collectionIds = setOf("col1"), playlistIds = setOf("pl1"), sortOrder = 2),
            EpisodeSyncCandidate("e3", "ser1", "s1", seasonNumber = 2, episodeNumber = 1, played = false, collectionIds = setOf("col2"), playlistIds = setOf("pl1"), sortOrder = 3),
            EpisodeSyncCandidate("e0", "ser1", "s1", seasonNumber = 0, episodeNumber = 1, played = false),
        )
        val existing = listOf(OfflineMediaRecord("e1", "ser1", "s1", OfflineDownloadState.COMPLETED))

        val showPlan = SyncRuleEvaluator.evaluateRule(OfflineSyncRule(SyncRuleScope.SHOW, "ser1", "s1", targetUnwatchedCount = 5, includeSpecials = false), candidates, existing)
        assertEquals(listOf("e2", "e3"), showPlan.toDownload.map { it.itemId })
        assertEquals(listOf("e1"), showPlan.toRemoveItemIds)

        val seasonPlan = SyncRuleEvaluator.evaluateRule(OfflineSyncRule(SyncRuleScope.SEASON, "ser1", "s1", targetUnwatchedCount = 5, seasonNumber = 2), candidates, existing)
        assertEquals(listOf("e3"), seasonPlan.toDownload.map { it.itemId })

        val colPlan = SyncRuleEvaluator.evaluateRule(OfflineSyncRule(SyncRuleScope.COLLECTION, "col1", "s1", targetUnwatchedCount = 5), candidates, existing)
        assertEquals(listOf("e2"), colPlan.toDownload.map { it.itemId })
        assertEquals(listOf("e1"), colPlan.toRemoveItemIds)

        val plPlan = SyncRuleEvaluator.evaluateRule(OfflineSyncRule(SyncRuleScope.PLAYLIST, "pl1", "s1", targetUnwatchedCount = 5), candidates, existing)
        assertEquals(listOf("e2", "e3"), plPlan.toDownload.map { it.itemId })
    }

    @Test
    fun `live tv api negotiates openLiveStream, heartbeat, and closeLiveStream`() = runTest {
        val server = MockWebServer()
        val seenPaths = mutableListOf<String>()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                seenPaths.add(request.path.orEmpty())
                return when {
                    request.path?.startsWith("/Items/ch1/PlaybackInfo") == true -> MockResponse().setBody(
                        """{"PlaySessionId":"ps-9","MediaSources":[{"Id":"ms-1","LiveStreamId":"ls-99","Container":"ts","TranscodingUrl":"/videos/ch1/live.m3u8?LiveStreamId=ls-99"}]}""",
                    )
                    request.path?.startsWith("/LiveStreams/Close") == true -> MockResponse().setResponseCode(204)
                    request.path == "/Sessions/Playing/Progress" -> MockResponse().setResponseCode(204)
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
        try {
            val base = server.url("/").toString().trimEnd('/')
            val transport = MediaServerHttpTransport(MediaServerConfig("jf", "JF", MediaServerKind.JELLYFIN, listOf(base), userId = "u1", token = "tok"), OkHttpClient())
            val liveTv = LiveTvApi(transport)

            val session = liveTv.openLiveStream("ch1")
            assertEquals("ls-99", session.liveStreamId)
            assertEquals("ps-9", session.playSessionId)
            assertTrue(session.streamUrl.contains("/videos/ch1/live.m3u8"))

            liveTv.sendLiveStreamHeartbeat("ch1", session.playSessionId, session.liveStreamId, session.mediaSourceId)
            assertTrue(liveTv.closeLiveStream("ls-99"))
            assertTrue(seenPaths.any { it.contains("AutoOpenLiveStream=true") })
            assertTrue(seenPaths.any { it.contains("/LiveStreams/Close?LiveStreamId=ls-99") })
            assertTrue(seenPaths.contains("/Sessions/Playing/Progress"))
        } finally {
            server.shutdown()
        }
    }
}
