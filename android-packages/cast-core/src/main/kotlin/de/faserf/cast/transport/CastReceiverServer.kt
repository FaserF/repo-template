package de.faserf.cast.transport

import de.faserf.cast.crypto.CastCrypto
import de.faserf.cast.crypto.CastPairedPeer
import de.faserf.cast.crypto.CastPairedPeerStore
import de.faserf.cast.crypto.CastSessionKeys
import de.faserf.cast.crypto.TrustZone
import de.faserf.cast.crypto.TrustZonePolicy
import de.faserf.cast.model.CastCommand
import de.faserf.cast.model.CastEvent
import de.faserf.cast.model.CastMessageCodec
import de.faserf.cast.protocol.CastDirection
import de.faserf.cast.protocol.CastHandshakeCodec
import de.faserf.cast.protocol.CastHandshakeMessage
import de.faserf.cast.protocol.CastProtocol
import de.faserf.cast.protocol.ReceiverPairingHandshake
import java.io.Closeable
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.runBlocking

/** Incoming pairing request presented to receiver UI with the 6-digit visual confirmation code. */
data class CastPairingRequest(
    val peerId: String,
    val peerName: String,
    val verificationCode: String,
    val trustZone: TrustZone = TrustZone.HOME_LAN,
    val remoteAddress: String = "",
)

/** Metadata for an authenticated sender session connected to [CastReceiverServer]. */
data class CastClientSessionInfo(
    val sessionId: String,
    val peerId: String,
    val peerName: String,
    val remoteAddress: String,
    val connectedAtMs: Long,
    val trustZone: TrustZone = TrustZonePolicy.classify(remoteAddress),
)

/** Callback contract wired by Android TV or JVM Desktop receivers into [CastReceiverServer]. */
interface CastReceiverHandler {
    /**
     * Prompts the user to approve or reject a new pairing request showing [request.verificationCode].
     * Return `true` only after visual confirmation matches on both devices.
     */
    suspend fun onPairingRequest(request: CastPairingRequest): Boolean

    /** Handles an authenticated, decrypted [CastCommand] received from [session]. */
    suspend fun onCommand(session: CastClientSessionInfo, command: CastCommand)

    /** Invoked when a session closes normally or due to error. */
    fun onSessionClosed(session: CastClientSessionInfo, reason: String) {}
}

/**
 * Lightweight RFC-6455 WebSocket Cast receiver server built solely on `java.net.ServerSocket`.
 *
 * - Binds to [port] (default `48640`) with optional free-port fallback when [allowPortFallback] is true.
 * - Handles ECDH commitment pairing, mutual returning-peer authentication, AES-256-GCM framing,
 *   heartbeat pings, and multi-sender safe event broadcasting.
 * - Never persists `CastServerAccess` tokens to disk.
 */
class CastReceiverServer(
    val receiverId: String,
    val receiverName: String,
    private val peerStore: CastPairedPeerStore,
    private val handler: CastReceiverHandler,
    private val capabilities: Set<String> = setOf("video", "live_tv", "music_queue"),
    private val bindAddress: InetAddress? = null,
    private val port: Int = CastProtocol.DEFAULT_PORT,
    private val wsPath: String = CastProtocol.DEFAULT_WS_PATH,
    private val allowPortFallback: Boolean = true,
    private val heartbeatIntervalMs: Long = CastProtocol.HEARTBEAT_INTERVAL_MS,
    private val expectedHubFingerprint: String? = null,
) : Closeable {
    private val running = AtomicBoolean(false)
    private val sessions = ConcurrentHashMap<String, ActiveSession>()
    private val activeControllerId = AtomicReference<String?>(null)
    private var serverSocket: ServerSocket? = null
    private var acceptExecutor: ExecutorService? = null
    private var clientExecutor: ExecutorService? = null
    private var heartbeatExecutor: ScheduledExecutorService? = null
    private val heartbeatLock = Any()
    private var heartbeatFuture: java.util.concurrent.ScheduledFuture<*>? = null

    /** Actual TCP port the server is bound to (or `-1` if stopped). */
    val boundPort: Int
        get() = serverSocket?.localPort ?: -1

    val isRunning: Boolean
        get() = running.get()

    val activeSessions: List<CastClientSessionInfo>
        get() = sessions.values.map { it.info }

    fun start(): Int {
        if (!running.compareAndSet(false, true)) return boundPort
        val socket = bindSocket()
        serverSocket = socket
        acceptExecutor = Executors.newSingleThreadExecutor { r ->
            Thread(r, "cast-receiver-accept").apply { isDaemon = true }
        }
        clientExecutor = Executors.newCachedThreadPool { r ->
            Thread(r, "cast-receiver-client").apply { isDaemon = true }
        }
        heartbeatExecutor = Executors.newSingleThreadScheduledExecutor { r ->
            Thread(r, "cast-receiver-heartbeat").apply { isDaemon = true }
        }

        acceptExecutor?.execute { acceptLoop(socket) }
        return socket.localPort
    }

    private fun startHeartbeatIfNeeded() {
        if (heartbeatIntervalMs <= 0L || !running.get()) return
        synchronized(heartbeatLock) {
            if (heartbeatFuture != null || sessions.isEmpty()) return
            val exec = heartbeatExecutor ?: return
            heartbeatFuture = runCatching {
                exec.scheduleAtFixedRate(
                    { sendHeartbeats() },
                    heartbeatIntervalMs,
                    heartbeatIntervalMs,
                    TimeUnit.MILLISECONDS,
                )
            }.getOrNull()
        }
    }

    private fun stopHeartbeatIfIdle() {
        synchronized(heartbeatLock) {
            if (sessions.isNotEmpty()) return
            heartbeatFuture?.cancel(false)
            heartbeatFuture = null
        }
    }

    fun sendEvent(sessionId: String, event: CastEvent): Boolean {
        val session = sessions[sessionId] ?: return false
        return session.sendEvent(event)
    }

    fun broadcastEvent(event: CastEvent) {
        sessions.values.forEach { it.sendEvent(event) }
    }

    fun unpairPeer(peerId: String, reason: String = "unpaired") {
        peerStore.remove(peerId)
        sessions.values.filter { it.info.peerId == peerId }.forEach { session ->
            session.sendEvent(CastEvent.Unpaired(reason))
            session.close(reason)
        }
    }

    override fun close() {
        if (!running.compareAndSet(true, false)) return
        synchronized(heartbeatLock) {
            heartbeatFuture?.cancel(false)
            heartbeatFuture = null
        }
        heartbeatExecutor?.shutdownNow()
        acceptExecutor?.shutdownNow()
        sessions.values.forEach { it.close("server_shutdown") }
        sessions.clear()
        try {
            serverSocket?.close()
        } catch (ignored: IOException) {
            // ServerSocket already closed during shutdown.
        }
        clientExecutor?.shutdownNow()
        serverSocket = null
    }

    private fun bindSocket(): ServerSocket = try {
        ServerSocket(port, 32, bindAddress)
    } catch (e: IOException) {
        if (!allowPortFallback || port == 0) throw e
        ServerSocket(0, 32, bindAddress)
    }

    private fun acceptLoop(socket: ServerSocket) {
        while (running.get()) {
            val client = try {
                socket.accept()
            } catch (e: IOException) {
                if (!running.get()) return
                continue
            }
            if (!running.get()) {
                closeQuietly(client)
                return
            }
            client.soTimeout = CastProtocol.HEARTBEAT_TIMEOUT_MS.toInt()
            try {
                val exec = clientExecutor
                if (exec == null || exec.isShutdown) {
                    closeQuietly(client)
                    return
                }
                exec.execute { handleConnection(client) }
            } catch (ignored: java.util.concurrent.RejectedExecutionException) {
                closeQuietly(client)
                if (!running.get()) return
            }
        }
    }

    private fun handleConnection(socket: Socket) {
        val ws = try {
            Rfc6455WebSocket.upgrade(socket, wsPath, CastProtocol.MAX_FRAME_BYTES) ?: return
        } catch (e: IOException) {
            closeQuietly(socket)
            return
        }

        val sessionId = UUID.randomUUID().toString()
        val remoteAddress = socket.remoteSocketAddress?.toString().orEmpty()
        var active: ActiveSession? = null
        var closeReason = "closed"

        try {
            val established = performHandshake(ws, sessionId, remoteAddress) ?: return
            active = established
            sessions[sessionId] = established
            startHeartbeatIfNeeded()
            activeControllerId.compareAndSet(null, sessionId)
            established.sendEvent(
                CastEvent.Welcome(
                    receiverId = receiverId,
                    receiverName = receiverName,
                    protocolVersion = CastProtocol.PROTOCOL_VERSION,
                    capabilities = capabilities,
                ),
            )
            peerStore.touch(established.info.peerId)
            runEncryptedLoop(established)
        } catch (e: SocketTimeoutException) {
            closeReason = "timeout"
        } catch (e: SecurityException) {
            closeReason = "security_error"
            ws.sendClose(1008, e.message ?: "security_error")
        } catch (e: IOException) {
            closeReason = "io_error"
        } finally {
            if (active != null) {
                sessions.remove(sessionId)
                stopHeartbeatIfIdle()
                activeControllerId.compareAndSet(sessionId, sessions.keys.firstOrNull())
                active.wipe()
                handler.onSessionClosed(active.info, closeReason)
            }
            ws.close()
        }
    }

    private fun performHandshake(
        ws: Rfc6455WebSocket,
        sessionId: String,
        remoteAddress: String,
    ): ActiveSession? {
        val helloFrame = ws.readMessage() as? WsFrame.Text ?: return null
        val hello = CastHandshakeCodec.decode(helloFrame.text) as? CastHandshakeMessage.Hello ?: run {
            sendRefused(ws, "expected_hello")
            return null
        }
        if (hello.protocolVersion != CastProtocol.PROTOCOL_VERSION) {
            sendRefused(ws, "unsupported_protocol_version")
            return null
        }

        val clientNonce = CastCrypto.decodeBase64(hello.clientNonce)
        val serverNonce = CastCrypto.randomBytes(CastProtocol.NONCE_BYTES)
        val knownPeer = peerStore.get(hello.peerId)?.takeUnless { it.revoked }
        val hubMatches = hubFingerprintMatches(hello.hubFingerprint)
        val trustZone = TrustZonePolicy.classify(remoteAddress)
        if (knownPeer != null) {
            val serverKeyPair = CastCrypto.generateEphemeralKeyPair(hello.curve)
            val storedSecret = knownPeer.decodedSecret()
            val receiverProof = CastCrypto.computeAuthProof(
                storedSecret = storedSecret, roleLabel = CastProtocol.AUTH_ROLE_RECEIVER,
                localNonce = serverNonce, remoteNonce = clientNonce,
                localPeerId = receiverId, remotePeerId = hello.peerId,
            )
            ws.sendText(CastHandshakeCodec.encode(CastHandshakeMessage.Auth(
                receiverId, CastCrypto.encodeBase64(serverNonce),
                CastCrypto.encodeBase64(receiverProof), CastCrypto.encodePublicKey(serverKeyPair.public),
            )))
            val nextFrame = ws.readMessage() as? WsFrame.Text ?: return null
            when (val nextMsg = CastHandshakeCodec.decode(nextFrame.text)) {
                is CastHandshakeMessage.Auth -> {
                    val expectedSenderProof = CastCrypto.computeAuthProof(
                        storedSecret = storedSecret, roleLabel = CastProtocol.AUTH_ROLE_SENDER,
                        localNonce = clientNonce, remoteNonce = serverNonce,
                        localPeerId = hello.peerId, remotePeerId = receiverId,
                    )
                    if (!CastCrypto.verifyAuthProof(expectedSenderProof, CastCrypto.decodeBase64(nextMsg.proof))) {
                        sendRefused(ws, "auth_failed")
                        return null
                    }
                    val senderPub = CastCrypto.decodePublicKey(nextMsg.ephemeralPublicKey, hello.curve)
                    val ecdhSecret = CastCrypto.deriveSharedSecret(serverKeyPair.private, senderPub, hello.curve)
                    val keys = CastCrypto.deriveSessionKeys(storedSecret + ecdhSecret, clientNonce + serverNonce)
                    CastCrypto.secureWipe(storedSecret, ecdhSecret)
                    ws.sendText(CastHandshakeCodec.encode(CastHandshakeMessage.Welcome(receiverId, receiverName, CastProtocol.PROTOCOL_VERSION, capabilities)))
                    return ActiveSession(
                        info = CastClientSessionInfo(sessionId, hello.peerId, hello.peerName, remoteAddress, System.currentTimeMillis(), trustZone),
                        ws = ws, sessionKeys = keys,
                        approvedForLoad = trustZone == TrustZone.HOME_LAN,
                    )
                }
                is CastHandshakeMessage.Pair -> return completePairing(ws, nextMsg, sessionId, remoteAddress, hubMatches)
                else -> { sendRefused(ws, "unexpected_handshake_message"); return null }
            }
        }

        ws.sendText(CastHandshakeCodec.encode(CastHandshakeMessage.Unknown(receiverId, receiverName, CastCrypto.encodeBase64(serverNonce))))
        val pairFrame = ws.readMessage() as? WsFrame.Text ?: return null
        val pairMsg = CastHandshakeCodec.decode(pairFrame.text) as? CastHandshakeMessage.Pair ?: run {
            sendRefused(ws, "pairing_required")
            return null
        }
        return completePairing(ws, pairMsg, sessionId, remoteAddress, hubMatches)
    }

    private fun completePairing(
        ws: Rfc6455WebSocket,
        pairMsg: CastHandshakeMessage.Pair,
        sessionId: String,
        remoteAddress: String,
        hubFingerprintMatched: Boolean,
    ): ActiveSession? {
        val pairing = ReceiverPairingHandshake(receiverId, receiverName, pairMsg)
        ws.sendText(CastHandshakeCodec.encode(pairing.createPairKeyMessage()))
        val revealFrame = ws.readMessage() as? WsFrame.Text ?: return null
        val revealMsg = CastHandshakeCodec.decode(revealFrame.text) as? CastHandshakeMessage.PairReveal ?: run {
            sendRefused(ws, "expected_pair_reveal")
            return null
        }
        val result = pairing.verifyReveal(revealMsg)
        val trustZone = TrustZonePolicy.classify(remoteAddress)
        val needsApproval = TrustZonePolicy.requiresExplicitApproval(remoteAddress, hubFingerprintMatched)
        val approved = if (!needsApproval) true else runBlocking {
            handler.onPairingRequest(CastPairingRequest(result.peerId, result.peerName, result.verificationCode, trustZone, remoteAddress))
        }
        if (!approved) {
            CastCrypto.secureWipe(result.sharedSecret)
            result.sessionKeys.wipe()
            sendRefused(ws, "pairing_rejected")
            return null
        }
        val now = System.currentTimeMillis()
        peerStore.upsert(CastPairedPeer(result.peerId, result.peerName, CastCrypto.encodeBase64(result.sharedSecret), now, now))
        CastCrypto.secureWipe(result.sharedSecret)
        ws.sendText(CastHandshakeCodec.encode(CastHandshakeMessage.Welcome(receiverId, receiverName, CastProtocol.PROTOCOL_VERSION, capabilities)))
        return ActiveSession(
            info = CastClientSessionInfo(sessionId, result.peerId, result.peerName, remoteAddress, now, trustZone),
            ws = ws, sessionKeys = result.sessionKeys, approvedForLoad = true,
        )
    }

    private fun runEncryptedLoop(session: ActiveSession) {
        while (running.get() && !session.ws.isClosed) {
            val frame = session.ws.readMessage() ?: return
            when (frame) {
                is WsFrame.Binary -> {
                    val decrypted = CastCrypto.decryptFrame(
                        key = session.sessionKeys.senderToReceiverKey, frame = frame.bytes,
                        expectedDirection = CastDirection.SENDER_TO_RECEIVER.wire, minExclusiveSequence = session.lastRecvSequence,
                    )
                    session.lastRecvSequence = decrypted.sequence
                    val command = CastMessageCodec.decodeCommand(decrypted.payload)
                    if (command is CastCommand.Disconnect) {
                        session.close(command.reason ?: "sender_disconnect")
                        return
                    }
                    if (command is CastCommand.Load && !session.approvedForLoad.get()) {
                        val code = session.sessionKeys.hashCode().toUInt().toString().padStart(6, '0').takeLast(6)
                        val approved = runBlocking {
                            handler.onPairingRequest(CastPairingRequest(session.info.peerId, session.info.peerName, code, session.info.trustZone, session.info.remoteAddress))
                        }
                        if (!approved) {
                            session.sendEvent(CastEvent.LoadAck(false, "remote_approval_required", "Remote load rejected by receiver", command.item.typeName))
                            continue
                        }
                        session.approvedForLoad.set(true)
                    }
                    runBlocking { handler.onCommand(session.info, command) }
                }
                is WsFrame.Close -> return
                is WsFrame.Text -> throw SecurityException("Plaintext frame rejected after handshake")
            }
        }
    }

    private fun hubFingerprintMatches(presented: String?): Boolean {
        val expected = expectedHubFingerprint?.trim()?.takeIf { it.isNotEmpty() } ?: return false
        val actual = presented?.trim()?.takeIf { it.isNotEmpty() } ?: return false
        return java.security.MessageDigest.isEqual(
            expected.toByteArray(Charsets.UTF_8),
            actual.toByteArray(Charsets.UTF_8),
        )
    }

    private fun sendHeartbeats() {
        sessions.values.forEach { session ->
            try {
                if (!session.ws.isClosed) session.ws.sendPing()
            } catch (e: IOException) {
                session.close("heartbeat_failed")
            }
        }
    }

    private fun sendRefused(ws: Rfc6455WebSocket, reason: String) {
        try {
            ws.sendText(CastHandshakeCodec.encode(CastHandshakeMessage.Refused(reason)))
            ws.sendClose(1008, reason)
        } catch (ignored: IOException) {
            // Peer disconnected before refusal frame completed.
        }
    }

    private fun closeQuietly(socket: Socket) {
        try {
            socket.close()
        } catch (ignored: IOException) {
            // Socket already closed.
        }
    }

    private class ActiveSession(
        val info: CastClientSessionInfo,
        val ws: Rfc6455WebSocket,
        val sessionKeys: CastSessionKeys,
        approvedForLoad: Boolean,
    ) {
        val approvedForLoad = AtomicBoolean(approvedForLoad)
        private val sendSequence = AtomicLong(1L)
        @Volatile
        var lastRecvSequence: Long = 0L

        fun sendEvent(event: CastEvent): Boolean {
            if (ws.isClosed) return false
            return try {
                val payload = CastMessageCodec.encodeEvent(event)
                val encrypted = CastCrypto.encryptFrame(
                    key = sessionKeys.receiverToSenderKey,
                    plaintext = payload,
                    direction = CastDirection.RECEIVER_TO_SENDER.wire,
                    sequence = sendSequence.getAndIncrement(),
                )
                ws.sendBinary(encrypted)
                true
            } catch (e: IOException) {
                false
            }
        }

        fun close(reason: String) {
            ws.sendClose(1000, reason)
        }

        fun wipe() {
            sessionKeys.wipe()
        }
    }
}
