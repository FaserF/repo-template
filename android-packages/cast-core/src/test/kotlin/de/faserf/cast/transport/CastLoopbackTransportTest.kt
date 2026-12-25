package de.faserf.cast.transport

import de.faserf.cast.crypto.InMemoryCastPairedPeerStore
import de.faserf.cast.crypto.JsonFileCastPairedPeerStore
import de.faserf.cast.discovery.CastDiscoverySource
import de.faserf.cast.discovery.CastServiceAnnouncement
import de.faserf.cast.model.CastCommand
import de.faserf.cast.model.CastEvent
import de.faserf.cast.model.CastItem
import de.faserf.cast.model.CastPlaybackSnapshot
import de.faserf.cast.model.CastPlaybackState
import de.faserf.cast.model.CastQueueEntry
import de.faserf.cast.model.CastServerAccess
import de.faserf.cast.model.CastServerKind
import java.io.File
import java.net.InetAddress
import java.nio.file.Files
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.random.Random
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CastLoopbackTransportTest {
    private val sampleAccess = CastServerAccess(
        kind = CastServerKind.JELLYFIN,
        serverId = "srv-loopback",
        name = "Loopback Media",
        baseUrls = listOf("http://127.0.0.1:8096"),
        token = "ephemeral-secret-token-should-never-persist",
        userId = "user-1",
        userName = "Tester",
        deviceId = "dev-1",
    )

    @Test
    fun fullLoopbackPairingCommandsSnapshotsAndReturningPeerAuth() = runBlocking {
        val tempDir = Files.createTempDirectory("cast-loopback-test").toFile()
        val receiverStoreFile = File(tempDir, "receiver-peers.json")
        val receiverStore = JsonFileCastPairedPeerStore(receiverStoreFile)
        val senderStore = InMemoryCastPairedPeerStore()

        val pairingPrompts = AtomicInteger(0)
        val receiverCode = AtomicReference<String?>(null)
        val senderCode = AtomicReference<String?>(null)
        val receivedCommands = Collections.synchronizedList(mutableListOf<CastCommand>())
        val expectedCommandCount = 7
        val commandsLatch = CountDownLatch(expectedCommandCount)

        lateinit var server: CastReceiverServer
        server = CastReceiverServer(
            receiverId = "tv-living-room",
            receiverName = "Living Room TV",
            peerStore = receiverStore,
            bindAddress = InetAddress.getLoopbackAddress(),
            port = 0,
            allowPortFallback = true,
            heartbeatIntervalMs = 0L,
            handler = object : CastReceiverHandler {
                override suspend fun onPairingRequest(request: CastPairingRequest): Boolean {
                    pairingPrompts.incrementAndGet()
                    receiverCode.set(request.verificationCode)
                    return true
                }

                override suspend fun onCommand(session: CastClientSessionInfo, command: CastCommand) {
                    receivedCommands.add(command)
                    when (command) {
                        is CastCommand.Load -> {
                            val title = when (val item = command.item) {
                                is CastItem.Video -> "Video:${item.itemId}"
                                is CastItem.LiveTv -> "Live:${item.channelId}"
                                is CastItem.MusicQueue -> item.title ?: "MusicQueue"
                                is CastItem.YouTubeVideo -> item.title ?: "YouTube:${item.videoId}"
                                is CastItem.CameraStream -> item.title ?: "Cam:${item.entityId}"
                                is CastItem.VirtualApp -> item.title ?: "App:${item.appId}"
                                is CastItem.WebUrl -> item.title ?: item.url
                                is CastItem.ClipboardFile -> item.fileName ?: item.kind
                                is CastItem.ScreenMirror -> "Mirror:${item.wsUrl}"
                                is CastItem.TogetherJoin -> "Together:${item.roomId}"
                                is CastItem.VoiceCallTransfer -> "Call:${item.callId}"
                            }
                            server.sendEvent(
                                session.sessionId,
                                CastEvent.Snapshot(
                                    CastPlaybackSnapshot(
                                        state = CastPlaybackState.PLAYING,
                                        title = title,
                                        isLive = command.item is CastItem.LiveTv,
                                        itemId = title,
                                    ),
                                ),
                            )
                        }
                        is CastCommand.QueueShuffle -> {
                            server.sendEvent(
                                session.sessionId,
                                CastEvent.QueueUpdated(
                                    queueItems = listOf(CastQueueEntry("t2", "Track 2"), CastQueueEntry("t1", "Track 1")),
                                    activeQueueIndex = 0,
                                    shuffled = command.enabled,
                                ),
                            )
                        }
                        else -> Unit
                    }
                    commandsLatch.countDown()
                }
            },
        )

        val port = server.start()
        val announcement = CastServiceAnnouncement(
            id = "tv-living-room",
            name = "Living Room TV",
            host = "127.0.0.1",
            port = port,
            source = CastDiscoverySource.LOOPBACK,
        )

        val client = CastSenderClient(
            senderId = "phone-controller",
            senderName = "Test Phone",
            peerStore = senderStore,
            onPairingConfirm = { prompt ->
                senderCode.set(prompt.verificationCode)
                true
            },
            reconnectPolicy = CastReconnectPolicy(enabled = false),
        )

        try {
            client.connect(announcement)
            val connected = withTimeout(15_000L) {
                client.sessionState.first { it is CastSessionState.Connected } as CastSessionState.Connected
            }
            assertEquals("tv-living-room", connected.receiverId)
            assertEquals(1, pairingPrompts.get())
            assertNotNull(senderCode.get())
            assertEquals(senderCode.get(), receiverCode.get())

            // Exercise Video, LiveTv, MusicQueue, playback, and queue control over AES-256-GCM.
            val commands = listOf(
                CastCommand.Load(sampleAccess, CastItem.Video("movie-42", startMs = 3_000L, mediaIndex = 0, strict = true)),
                CastCommand.Load(sampleAccess, CastItem.LiveTv("chan-101", channelNumber = "101", startFromBeginning = false)),
                CastCommand.Load(sampleAccess, CastItem.MusicQueue(listOf("t1", "t2"), startIndex = 0, title = "Roadtrip", shuffle = false)),
                CastCommand.Seek(9_500L),
                CastCommand.SetVolume(0.6f, muted = false),
                CastCommand.SelectSubtitleTrack(1, "sub-en"),
                CastCommand.QueueShuffle(true),
            )
            commands.forEach { cmd ->
                assertTrue("Failed sending $cmd", client.sendCommand(cmd).isSuccess)
            }
            assertTrue("Timed out waiting for receiver commands", commandsLatch.await(15, TimeUnit.SECONDS))
            assertEquals(commands, receivedCommands.toList())

            val latest = withTimeout(15_000L) {
                client.latestSnapshot.first { it?.title == "Roadtrip" }
            }
            assertEquals(CastPlaybackState.PLAYING, latest?.state)

            // Verify media server token is NEVER written to disk in receiver paired peer store.
            val persistedJson = receiverStoreFile.readText(Charsets.UTF_8)
            assertFalse(persistedJson.contains(sampleAccess.token))

            // Disconnect and reconnect: must authenticate mutually via Auth without re-prompting.
            client.disconnect("reconnect_test")
            withTimeout(15_000L) { client.sessionState.first { it is CastSessionState.Disconnected } }

            client.connect(announcement)
            withTimeout(15_000L) { client.sessionState.first { it is CastSessionState.Connected } }
            assertEquals("Returning peer must skip pairing prompt", 1, pairingPrompts.get())

            // Receiver unpair must notify sender and clear trust.
            server.unpairPeer("phone-controller", "owner_removed")
            val refused = withTimeout(15_000L) {
                client.sessionState.first { it is CastSessionState.Refused } as CastSessionState.Refused
            }
            assertEquals("owner_removed", refused.reason)
            assertNull(receiverStore.get("phone-controller"))
        } finally {
            client.close()
            server.close()
            receiverStoreFile.delete()
            tempDir.delete()
        }
    }

    @Test
    fun pairingRefusalDoesNotPersistPeerOnEitherSide() = runBlocking {
        val receiverStore = InMemoryCastPairedPeerStore()
        val senderStore = InMemoryCastPairedPeerStore()
        val server = CastReceiverServer(
            receiverId = "tv-strict",
            receiverName = "Strict TV",
            peerStore = receiverStore,
            bindAddress = InetAddress.getLoopbackAddress(),
            port = 0,
            heartbeatIntervalMs = 0L,
            handler = object : CastReceiverHandler {
                override suspend fun onPairingRequest(request: CastPairingRequest): Boolean = false
                override suspend fun onCommand(session: CastClientSessionInfo, command: CastCommand) = Unit
            },
        )
        val port = server.start()
        val client = CastSenderClient(
            senderId = "stranger",
            senderName = "Stranger",
            peerStore = senderStore,
            reconnectPolicy = CastReconnectPolicy(enabled = false),
        )
        try {
            client.connect(CastServiceAnnouncement("tv-strict", "Strict TV", "127.0.0.1", port, source = CastDiscoverySource.LOOPBACK))
            val refused = withTimeout(15_000L) {
                client.sessionState.first { it is CastSessionState.Refused } as CastSessionState.Refused
            }
            assertEquals("pairing_rejected", refused.reason)
            assertNull(receiverStore.get("stranger"))
            assertNull(senderStore.get("tv-strict"))
        } finally {
            client.close()
            server.close()
        }
    }

    @Test
    fun reconnectPolicyUsesBoundedExponentialBackoff() {
        val policy = CastReconnectPolicy(initialDelayMs = 1_000L, maxDelayMs = 5_000L, multiplier = 2.0, jitterRatio = 0.0)
        val rng = Random(42)
        assertEquals(1_000L, policy.delayForAttempt(1, rng))
        assertEquals(2_000L, policy.delayForAttempt(2, rng))
        assertEquals(4_000L, policy.delayForAttempt(3, rng))
        assertEquals(5_000L, policy.delayForAttempt(4, rng))
    }

    @Test
    fun connectAndAwaitReadyLoadAckAndHubFingerprintAutoTrust() = runBlocking {
        val receiverStore = InMemoryCastPairedPeerStore()
        val senderStore = InMemoryCastPairedPeerStore()
        val pairingPrompts = AtomicInteger(0)
        val transferOutReceived = AtomicReference<CastCommand.RequestTransferOut?>(null)
        lateinit var server: CastReceiverServer
        server = CastReceiverServer(
            receiverId = "tv-hub-trusted",
            receiverName = "Hub Trusted TV",
            peerStore = receiverStore,
            bindAddress = InetAddress.getLoopbackAddress(),
            port = 0,
            heartbeatIntervalMs = 0L,
            expectedHubFingerprint = "hub-fp-abc123",
            handler = object : CastReceiverHandler {
                override suspend fun onPairingRequest(request: CastPairingRequest): Boolean {
                    pairingPrompts.incrementAndGet()
                    return true
                }

                override suspend fun onCommand(session: CastClientSessionInfo, command: CastCommand) {
                    when (command) {
                        is CastCommand.Load -> {
                            server.sendEvent(
                                session.sessionId,
                                CastEvent.LoadAck(ok = true, code = "loaded", message = "ok", itemType = command.item.typeName),
                            )
                        }
                        is CastCommand.RequestTransferOut -> {
                            transferOutReceived.set(command)
                            server.sendEvent(
                                session.sessionId,
                                CastEvent.TransferState("""{"state":"ready","target":"${command.requesterDeviceId}"}"""),
                            )
                        }
                        else -> Unit
                    }
                }
            },
        )
        val port = server.start()
        val client = CastSenderClient(
            senderId = "phone-hub",
            senderName = "Hub Phone",
            peerStore = senderStore,
            reconnectPolicy = CastReconnectPolicy(enabled = false),
            hubFingerprint = "hub-fp-abc123",
        )
        try {
            val target = CastServiceAnnouncement("tv-hub-trusted", "Hub Trusted TV", "127.0.0.1", port, source = CastDiscoverySource.LOOPBACK)
            val ready = client.connectAndAwaitReady(target, timeoutMs = 15_000L)
            assertTrue("Expected connected: $ready", ready.isSuccess)
            assertEquals("HOME_LAN with matching hub fingerprint must auto-trust", 0, pairingPrompts.get())

            val ackResult = client.sendLoadAndAwaitAck(
                CastCommand.Load(sampleAccess, CastItem.Video("v-1", audioStreamIndex = 1, subtitleStreamIndex = 2, title = "Movie")),
                timeoutMs = 15_000L,
            )
            assertTrue("Expected LoadAck: $ackResult", ackResult.isSuccess)
            val ack = ackResult.getOrThrow()
            assertTrue(ack.ok)
            assertEquals(CastItem.TYPE_VIDEO, ack.itemType)

            val transferCmd = CastCommand.RequestTransferOut("phone-hub", "Hub Phone")
            val transferDeferred = async(start = CoroutineStart.UNDISPATCHED) {
                withTimeout(15_000L) {
                    client.events.first { it is CastEvent.TransferState } as CastEvent.TransferState
                }
            }
            assertTrue(client.sendCommand(transferCmd).isSuccess)
            val transferEvt = transferDeferred.await()
            assertEquals(transferCmd, transferOutReceived.get())
            assertTrue(transferEvt.payloadJson.contains("phone-hub"))
        } finally {
            client.close()
            server.close()
        }
    }
}
