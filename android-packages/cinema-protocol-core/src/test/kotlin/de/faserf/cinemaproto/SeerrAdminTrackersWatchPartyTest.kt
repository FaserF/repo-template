// SPDX-License-Identifier: MIT
package de.faserf.cinemaproto

import de.faserf.cinemaproto.api.MediaItem
import de.faserf.cinemaproto.requests.DuplicateGuardDecision
import de.faserf.cinemaproto.requests.EmbyJellyfinDuplicateScore
import de.faserf.cinemaproto.requests.EmbyJellyfinScorer
import de.faserf.cinemaproto.requests.SeerrAdminAndIssuesClient
import de.faserf.cinemaproto.requests.SeerrDuplicateGuard
import de.faserf.cinemaproto.requests.SeerrIssueStatus
import de.faserf.cinemaproto.requests.SeerrIssueType
import de.faserf.cinemaproto.requests.SeerrMediaType
import de.faserf.cinemaproto.requests.SeerrRequestPayload
import de.faserf.cinemaproto.requests.SeerrUserQuotaUpdate
import de.faserf.cinemaproto.sync.RelayProtocolV2
import de.faserf.cinemaproto.sync.RelayServerFrame
import de.faserf.cinemaproto.sync.WatchPartyRelayConfig
import de.faserf.cinemaproto.sync.WatchPartyRelayV2Client
import de.faserf.cinemaproto.trackers.ExternalIdMapper
import de.faserf.cinemaproto.trackers.ExternalTrackersClient
import de.faserf.cinemaproto.trackers.ScrobbleAction
import de.faserf.cinemaproto.trackers.ScrobbleEvent
import de.faserf.cinemaproto.trackers.TrackerAuthConfig
import de.faserf.cinemaproto.trackers.TrackerExternalIds
import de.faserf.cinemaproto.trackers.TrackerMediaKind
import de.faserf.cinemaproto.trackers.TrackerProvider
import de.faserf.cinemaproto.vault.MediaServerKind
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SeerrAdminTrackersWatchPartyTest {
    @Test
    fun `seerr admin issues quotas and duplicate scoring guard work`() = runTest {
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.method == "POST" && request.path == "/api/v1/issue" -> MockResponse().setBody(
                    """{"id":55,"issueType":1,"status":1,"media":{"tmdbId":438631,"mediaType":"movie"},"comments":[{"id":1,"message":"Flickering"}]}""",
                )
                request.method == "POST" && request.path == "/api/v1/issue/55/resolved" -> MockResponse().setBody(
                    """{"id":55,"issueType":1,"status":2,"media":{"tmdbId":438631,"mediaType":"movie"}}""",
                )
                request.method == "GET" && request.path?.startsWith("/api/v1/user/7") == true -> MockResponse().setBody(
                    """{"id":7,"displayName":"Alice","permissions":32,"movieQuotaLimit":5,"movieQuotaDays":7,"tvQuotaLimit":2,"tvQuotaDays":7}""",
                )
                request.method == "POST" && request.path == "/api/v1/user/7/settings/main" -> MockResponse().setBody(
                    """{"id":7,"displayName":"Alice","permissions":32,"movieQuotaLimit":10,"movieQuotaDays":7,"tvQuotaLimit":2,"tvQuotaDays":7}""",
                )
                else -> MockResponse().setResponseCode(404)
            }
        }
        server.start()
        try {
            val base = server.url("/").toString().trimEnd('/')
            val scorer = EmbyJellyfinScorer { mediaType, tmdbId, _, _, _ ->
                if (tmdbId == 999) {
                    EmbyJellyfinDuplicateScore(tmdbId, mediaType, score = 91.0, existingCopies = 2, bestQualityLabel = "4K", matchedServerIds = listOf("s1"), reason = "Exact match")
                } else {
                    null
                }
            }
            val guard = SeerrDuplicateGuard(warnThreshold = 60.0, blockThreshold = 85.0, scorer = scorer)
            val client = SeerrAdminAndIssuesClient(base, apiKey = "k", httpClient = OkHttpClient(), duplicateGuard = guard)

            val blocked = client.evaluateDuplicate(SeerrRequestPayload(SeerrMediaType.MOVIE, 999))
            assertEquals(DuplicateGuardDecision.BLOCK_DUPLICATE, blocked.decision)
            assertEquals(91.0, blocked.score, 0.001)

            val allowed = client.evaluateDuplicate(SeerrRequestPayload(SeerrMediaType.MOVIE, 111))
            assertEquals(DuplicateGuardDecision.ALLOW, allowed.decision)

            val localLib = listOf(
                MediaItem(
                    id = "m1",
                    serverId = "s1",
                    serverKind = MediaServerKind.JELLYFIN,
                    name = "Dune",
                    type = "Movie",
                    externalIds = de.faserf.cinemaproto.api.ExternalIds(tmdbId = "438631"),
                ),
            )
            val localDup = client.evaluateDuplicate(SeerrRequestPayload(SeerrMediaType.MOVIE, 438631), libraryItems = localLib)
            assertEquals(DuplicateGuardDecision.BLOCK_DUPLICATE, localDup.decision)

            val issue = client.createIssue(438631, SeerrIssueType.VIDEO, "Flickering")
            assertEquals(SeerrIssueType.VIDEO, issue.issueType)
            val resolved = client.updateIssueStatus(issue.id, SeerrIssueStatus.RESOLVED)
            assertEquals(SeerrIssueStatus.RESOLVED, resolved.status)

            val user = client.getUser(7)
            assertEquals(5, user.movieQuotaLimit)
            val updated = client.updateUserQuotas(7, SeerrUserQuotaUpdate(movieQuotaLimit = 10))
            assertEquals(10, updated.movieQuotaLimit)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `external trackers cross-map ids, flush scrobble queue with retry, and sync watchlists`() = runTest {
        val mapper = ExternalIdMapper()
        mapper.register(TrackerExternalIds(tmdbId = "100", imdbId = "tt000100", anilistId = 200))
        mapper.register(TrackerExternalIds(anilistId = 200, malId = 300))
        val resolved = mapper.resolve(tmdbId = "100")
        assertNotNull(resolved)
        assertEquals(300, resolved!!.malId)

        val server = MockWebServer()
        var traktCalls = 0
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.path == "/scrobble/start" -> {
                    traktCalls++
                    if (traktCalls == 1) MockResponse().setResponseCode(503) else MockResponse().setBody("{}")
                }
                request.path == "/sync/watchlist" -> MockResponse().setBody(
                    """[{"type":"movie","listed_at":"2026-01-01T00:00:00Z","movie":{"title":"Dune","year":2021,"ids":{"tmdb":438631,"imdb":"tt1160419"}}}]""",
                )
                request.path == "/graphql" -> MockResponse().setBody(
                    """{"data":{"MediaListCollection":{"lists":[{"entries":[{"status":"PLANNING","media":{"id":200,"idMal":300,"title":{"romaji":"Frieren"}}}]}]}}}""",
                )
                request.path?.startsWith("/users/@me/animelist") == true -> MockResponse().setBody(
                    """{"data":[{"node":{"id":300,"title":"Frieren"},"list_status":{"status":"plan_to_watch"}}]}""",
                )
                request.path?.startsWith("/sync/all-items/") == true -> MockResponse().setBody(
                    """{"shows":[{"status":"plantowatch","show":{"title":"Andor","ids":{"tmdb":83867,"tvdb":393189}}}]}""",
                )
                else -> MockResponse().setResponseCode(404)
            }
        }
        server.start()
        try {
            val base = server.url("/").toString().trimEnd('/')
            val client = ExternalTrackersClient(
                config = TrackerAuthConfig(
                    traktClientId = "cid",
                    traktAccessToken = "ttok",
                    traktBaseUrl = base,
                    anilistAccessToken = "atok",
                    anilistGraphqlUrl = "$base/graphql",
                    malAccessToken = "mtok",
                    malBaseUrl = base,
                    simklClientId = "scid",
                    simklAccessToken = "stok",
                    simklBaseUrl = base,
                ),
                idMapper = mapper,
                httpClient = OkHttpClient(),
                maxRetries = 3,
            )
            client.enqueueScrobble(
                ScrobbleEvent(
                    id = "e1",
                    action = ScrobbleAction.START,
                    mediaKind = TrackerMediaKind.MOVIE,
                    title = "Test Movie",
                    ids = TrackerExternalIds(tmdbId = "100"),
                    progressPercent = 12.0,
                ),
            )
            val first = client.flushScrobbleQueue(setOf(TrackerProvider.TRAKT))
            assertFalse(first.single().success)
            assertEquals(1, client.pendingScrobbles().size)

            val second = client.flushScrobbleQueue(setOf(TrackerProvider.TRAKT))
            assertTrue(second.single().success)
            assertEquals(0, client.pendingScrobbles().size)

            val watchlist = client.syncWatchlist(setOf(TrackerProvider.TRAKT, TrackerProvider.MYANIMELIST))
            assertTrue(watchlist.any { it.title == "Dune" })
            assertTrue(watchlist.any { it.title == "Frieren" })
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `watch party relay v2 builds self-hosted ws url, validates 6-char codes, and parses control events`() {
        val code = WatchPartyRelayV2Client.generateRoomCode()
        assertEquals(6, code.length)
        assertTrue(WatchPartyRelayV2Client.isValidRoomCode(code))
        assertFalse(WatchPartyRelayV2Client.isValidRoomCode("12"))

        val config = WatchPartyRelayConfig(
            relayBaseUrl = "https://relay.example.org",
            peerId = "peer-1",
            displayName = "Host",
            authToken = "resume-tok",
            maxPeers = 12, // clamped to MAX_PEERS=8
        )
        assertEquals(WatchPartyRelayV2Client.MAX_PEERS, config.effectiveMaxPeers)

        val client = WatchPartyRelayV2Client(config, OkHttpClient())
        val wsUrl = client.buildRelayWebSocketUrl()
        assertEquals("wss://relay.example.org/v2/relay", wsUrl)

        val changed = WatchPartyRelayV2Client.decodeServerFrame(
            """{"type":"hostChanged","sessionId":"ABC234","previousHostPeerId":"peer-1","hostPeerId":"peer-2","epoch":4}""",
        ) as RelayServerFrame.HostChanged
        assertEquals("peer-2", changed.hostPeerId)
        assertEquals(4L, changed.epoch)

        val eligible = WatchPartyRelayV2Client.decodeServerFrame(
            """{"type":"hostTransferEligibility","sessionId":"ABC234","eligible":true,"candidatePeerIds":["peer-2"]}""",
        ) as RelayServerFrame.HostTransferEligibility
        assertTrue(eligible.eligible)
        assertEquals(listOf("peer-2"), eligible.candidatePeerIds)
        assertEquals(2, RelayProtocolV2.PROTOCOL_VERSION)
    }
}
