// SPDX-License-Identifier: MIT
package de.faserf.mesh

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceMeshCoreTest {

    private class FakeTransport(
        var fleetResult: Result<MeshFleetSnapshot> = Result.success(MeshFleetSnapshot()),
        var commandResult: Result<MeshHandoffAck> = Result.success(MeshHandoffAck("cmd", "tv-1", true)),
        var handoffResult: Result<MeshHandoffAck> = Result.success(MeshHandoffAck("hf-1", "tv-1", true)),
    ) : DeviceMeshTransport {
        val events = MutableSharedFlow<MeshEvent>(extraBufferCapacity = 16)
        var handoffCalls = 0
        var commandCalls = 0
        override suspend fun fetchFleetState() = fleetResult
        override suspend fun reportActivity(activity: MeshActivityState) = Result.success(Unit)
        override suspend fun sendConnectCommand(command: MeshConnectCommand): Result<MeshHandoffAck> {
            commandCalls++
            return commandResult
        }
        override suspend fun dispatchHandoff(envelope: MeshHandoffEnvelope): Result<MeshHandoffAck> {
            handoffCalls++
            return handoffResult
        }
        override suspend fun pullFromDevice(sourceDeviceId: String) = Result.success<MeshHandoffEnvelope?>(null)
        override suspend fun pushClipboard(item: MeshClipboardItem) = Result.success(Unit)
        override suspend fun togetherAction(action: String, room: MeshTogetherRoom) = Result.success<MeshTogetherRoom?>(room)
        override fun observeEvents(): Flow<MeshEvent> = events
    }

    @Test
    fun `json roundtrip preserves device activity playback queue and envelope`() {
        val pb = MeshPlaybackState(
            trackId = "t-1",
            title = "Song",
            artist = "Artist",
            positionMs = 12345L,
            durationMs = 200000L,
            isPlaying = true,
            volume = 0.6f,
            shuffle = true,
            repeatMode = "all",
            queue = listOf(MeshQueueTrack(id = "t-1", title = "Song", artist = "Artist", durationMs = 200000L)),
            queueIndex = 0,
        )
        val dev = MeshDevice(
            deviceId = "tv-1",
            name = "Living TV",
            platform = MeshPlatform.ANDROID_TV,
            online = true,
            activeActivity = MeshActivityState("music_hub", MeshHandoffKind.MUSIC_AUDIO, "Song", playback = pb),
        )
        val parsed = MeshDevice.fromJson(dev.toJson())
        assertEquals("tv-1", parsed.deviceId)
        assertEquals(MeshPlatform.ANDROID_TV, parsed.platform)
        assertEquals(12345L, parsed.activeActivity?.playback?.positionMs)
        assertEquals(1, parsed.activeActivity?.playback?.queue?.size)

        val env = MeshHandoffEnvelope(
            handoffId = "hf-9",
            targetDeviceId = "pc-1",
            kind = MeshHandoffKind.CINEMA_VIDEO,
            title = "Movie",
            audioStreamIndex = 1,
            subtitleStreamIndex = 2,
            positionMs = 55000L,
        )
        val parsedEnv = MeshHandoffEnvelope.fromJson(env.toJson())
        assertEquals(MeshHandoffKind.CINEMA_VIDEO, parsedEnv.kind)
        assertEquals(1, parsedEnv.audioStreamIndex)
        assertEquals(2, parsedEnv.subtitleStreamIndex)
    }

    @Test
    fun `transfer pauses local source only after receiver ack ok`() = runTest {
        val scope = TestScope(UnconfinedTestDispatcher(testScheduler))
        val ws = FakeTransport()
        val mgr = DeviceMeshSessionManager("phone-1", "Phone", MeshPlatform.ANDROID_PHONE, ws, scope)
        val env = MeshHandoffEnvelope(handoffId = "hf-1", targetDeviceId = "tv-1", kind = MeshHandoffKind.MUSIC_AUDIO, title = "Track")

        var paused = false
        ws.handoffResult = Result.success(MeshHandoffAck("hf-1", "tv-1", ok = false, message = "Busy"))
        mgr.transferPlayback("tv-1", env) { paused = true }
        assertFalse(paused)

        ws.handoffResult = Result.success(MeshHandoffAck("hf-1", "tv-1", ok = true, message = "Playing"))
        mgr.transferPlayback("tv-1", env) { paused = true }
        assertTrue(paused)
    }

    @Test
    fun `optimistic connect command rolls back on failure`() = runTest {
        val scope = TestScope(UnconfinedTestDispatcher(testScheduler))
        val initialPb = MeshPlaybackState(trackId = "t-1", title = "Song", isPlaying = true, volume = 0.5f)
        val tv = MeshDevice(
            deviceId = "tv-1",
            name = "TV",
            platform = MeshPlatform.ANDROID_TV,
            online = true,
            activeActivity = MeshActivityState("music_hub", MeshHandoffKind.MUSIC_AUDIO, "Song", playback = initialPb),
        )
        val ws = FakeTransport(
            fleetResult = Result.success(MeshFleetSnapshot(devices = listOf(tv))),
            commandResult = Result.failure(IllegalStateException("Offline")),
        )
        val mgr = DeviceMeshSessionManager("phone-1", "Phone", MeshPlatform.ANDROID_PHONE, ws, scope)
        mgr.refreshFleet()
        mgr.selectConnectTarget("tv-1")

        val res = mgr.sendConnectCommand(MeshConnectCommand(targetDeviceId = "tv-1", action = MeshConnectAction.PAUSE))
        assertTrue(res.isFailure)
        assertTrue(mgr.activePlayback.value?.isPlaying == true)
    }

    @Test
    fun `hybrid transport uses companion direct first then falls back to ws`() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            server.enqueue(MockResponse().setResponseCode(200).setBody("""{"handoffId":"hf-1","targetDeviceId":"tv-1","ok":true,"message":"Direct"}"""))
            val ws = FakeTransport()
            val hybrid = HybridDeviceMeshTransport(
                primaryWs = ws,
                companionUrlLookup = { if (it == "tv-1") server.url("").toString().trimEnd('/') else null },
            )
            val env = MeshHandoffEnvelope(handoffId = "hf-1", targetDeviceId = "tv-1", kind = MeshHandoffKind.MUSIC_AUDIO, title = "Song")
            val direct = hybrid.dispatchHandoff(env)
            assertTrue(direct.getOrThrow().ok)
            assertEquals(CompanionDeviceMeshClient.TRANSPORT_COMPANION, direct.getOrThrow().transport)
            assertEquals(0, ws.handoffCalls)

            server.enqueue(MockResponse().setResponseCode(500))
            val fallback = hybrid.dispatchHandoff(env)
            assertTrue(fallback.getOrThrow().ok)
            assertEquals(1, ws.handoffCalls)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `clipboard deduplicates and caps at 20 and together drift detects snap`() = runTest {
        val scope = TestScope(UnconfinedTestDispatcher(testScheduler))
        val ws = FakeTransport()
        val mgr = DeviceMeshSessionManager("phone-1", "Phone", MeshPlatform.ANDROID_PHONE, ws, scope)
        repeat(25) { i -> mgr.pushClipboard("item-$i") }
        mgr.pushClipboard("item-24")
        assertEquals(20, mgr.clipboardHistory.value.size)
        assertEquals("item-24", mgr.clipboardHistory.value.first().text)

        val room = MeshTogetherRoom("R1", "phone-1", "music_audio", "t-1", "Song", positionMs = 10_000L, isPlaying = true, serverTimestampMs = 1_000L)
        val drift = DeviceMeshSessionManager.computeTogetherDriftMs(room, localPositionMs = 10_200L, nowEpochMs = 2_000L)
        assertEquals(800L, drift)
        assertTrue(DeviceMeshSessionManager.shouldSnapTogether(drift))
    }
}
