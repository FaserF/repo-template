package de.faserf.cast.transport

import de.faserf.cast.crypto.CastCrypto
import de.faserf.cast.crypto.CastPairedPeer
import de.faserf.cast.crypto.CastPairedPeerStore
import de.faserf.cast.crypto.CastSessionKeys
import de.faserf.cast.discovery.CastServiceAnnouncement
import de.faserf.cast.model.CastCommand
import de.faserf.cast.model.CastEvent
import de.faserf.cast.model.CastMessageCodec
import de.faserf.cast.model.CastPlaybackSnapshot
import de.faserf.cast.protocol.CastDirection
import de.faserf.cast.protocol.CastHandshakeCodec
import de.faserf.cast.protocol.CastHandshakeMessage
import de.faserf.cast.protocol.CastPairingResult
import de.faserf.cast.protocol.CastProtocol
import de.faserf.cast.protocol.SenderPairingHandshake
import java.io.Closeable
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.min
import kotlin.random.Random
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString

/** Connection and pairing state published by [CastSenderClient]. */
sealed interface CastSessionState {
    data object Disconnected : CastSessionState
    data class Connecting(val url: String, val attempt: Int = 1) : CastSessionState
    data class Handshaking(val receiverId: String? = null) : CastSessionState
    data class PairingRequired(
        val receiverId: String,
        val receiverName: String,
        val verificationCode: String,
    ) : CastSessionState
    data class Connected(
        val receiverId: String,
        val receiverName: String,
        val protocolVersion: Int,
        val capabilities: Set<String>,
    ) : CastSessionState
    data class Refused(val reason: String) : CastSessionState
    data class Error(val message: String) : CastSessionState
}

/** Exponential backoff configuration for automatic Cast sender reconnection. */
data class CastReconnectPolicy(
    val enabled: Boolean = true,
    val initialDelayMs: Long = 1_000L,
    val maxDelayMs: Long = 30_000L,
    val multiplier: Double = 2.0,
    val jitterRatio: Double = 0.2,
    val maxAttempts: Int = Int.MAX_VALUE,
) {
    fun delayForAttempt(attempt: Int, random: Random = Random.Default): Long {
        var base = initialDelayMs.toDouble()
        repeat((attempt - 1).coerceAtLeast(0)) {
            base = min(base * multiplier, maxDelayMs.toDouble())
        }
        val capped = min(base, maxDelayMs.toDouble())
        val jitter = if (jitterRatio > 0.0) (random.nextDouble(-jitterRatio, jitterRatio) * capped) else 0.0
        return (capped + jitter).toLong().coerceAtLeast(100L)
    }
}

/**
 * OkHttp WebSocket Cast sender client compatible with Android Phone/TV and JVM Windows Desktop.
 *
 * Manages mutual returning-peer authentication, ECDH commitment pairing with visual 6-digit code
 * confirmation, AES-256-GCM encrypted command/event framing, and exponential backoff reconnect.
 */
class CastSenderClient(
    private val senderId: String,
    private val senderName: String,
    private val peerStore: CastPairedPeerStore,
    private val onPairingConfirm: suspend (CastSessionState.PairingRequired) -> Boolean = { true },
    private val reconnectPolicy: CastReconnectPolicy = CastReconnectPolicy(),
    private val okHttpClient: OkHttpClient = defaultOkHttpClient(),
    private val hubFingerprint: String? = null,
) : Closeable {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _sessionState = MutableStateFlow<CastSessionState>(CastSessionState.Disconnected)
    val sessionState: StateFlow<CastSessionState> = _sessionState.asStateFlow()

    private val _events = MutableSharedFlow<CastEvent>(extraBufferCapacity = 64)
    val events: SharedFlow<CastEvent> = _events.asSharedFlow()

    private val _latestSnapshot = MutableStateFlow<CastPlaybackSnapshot?>(null)
    val latestSnapshot: StateFlow<CastPlaybackSnapshot?> = _latestSnapshot.asStateFlow()

    private val manualDisconnect = AtomicBoolean(false)
    private val sendSequence = AtomicLong(1L)
    @Volatile
    private var lastRecvSequence: Long = 0L
    @Volatile
    private var activeSocket: WebSocket? = null
    @Volatile
    private var activeKeys: CastSessionKeys? = null
    @Volatile
    private var currentTarget: CastServiceAnnouncement? = null
    @Volatile
    private var reconnectJob: Job? = null
    @Volatile
    private var useTls: Boolean = false
    @Volatile
    private var attemptCounter: Int = 0

    fun connect(target: CastServiceAnnouncement, useTls: Boolean = false) {
        this.currentTarget = target
        this.useTls = useTls
        this.manualDisconnect.set(false)
        this.attemptCounter = 0
        reconnectJob?.cancel()
        openConnection(target, attempt = 1)
    }

    /**
     * Connects to [target] and suspends until the encrypted handshake completes, is refused,
     * errors, or exceeds [timeoutMs].
     */
    suspend fun connectAndAwaitReady(
        target: CastServiceAnnouncement,
        useTls: Boolean = false,
        timeoutMs: Long = 8_000L,
    ): Result<CastSessionState.Connected> {
        val current = _sessionState.value
        if (current is CastSessionState.Connected && currentTarget?.id == target.id) {
            return Result.success(current)
        }
        connect(target, useTls)
        val terminal = withTimeoutOrNull(timeoutMs) {
            _sessionState.first {
                it is CastSessionState.Connected ||
                    it is CastSessionState.Refused ||
                    it is CastSessionState.Error
            }
        } ?: return Result.failure(java.util.concurrent.TimeoutException("Cast connect timed out after ${timeoutMs}ms"))
        return when (terminal) {
            is CastSessionState.Connected -> Result.success(terminal)
            is CastSessionState.Refused -> Result.failure(SecurityException("Cast refused: ${terminal.reason}"))
            is CastSessionState.Error -> Result.failure(IllegalStateException(terminal.message))
            else -> Result.failure(IllegalStateException("Unexpected Cast state: $terminal"))
        }
    }

    /**
     * Sends [command] and awaits a matching [CastEvent.LoadAck] (or [CastEvent.Error]) within [timeoutMs].
     */
    suspend fun sendLoadAndAwaitAck(
        command: CastCommand.Load,
        timeoutMs: Long = 8_000L,
    ): Result<CastEvent.LoadAck> = coroutineScope {
        val subscribed = async(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
            withTimeoutOrNull(timeoutMs) {
                _events.first { evt ->
                    (evt is CastEvent.LoadAck && (evt.itemType.isEmpty() || evt.itemType == command.item.typeName)) ||
                        evt is CastEvent.Error
                }
            }
        }
        val sendResult = sendCommand(command)
        if (sendResult.isFailure) {
            subscribed.cancel()
            return@coroutineScope Result.failure(sendResult.exceptionOrNull() ?: IllegalStateException("Send failed"))
        }
        when (val evt = subscribed.await()) {
            is CastEvent.LoadAck -> Result.success(evt)
            is CastEvent.Error -> Result.failure(IllegalStateException("${evt.code}: ${evt.message}"))
            null -> Result.failure(java.util.concurrent.TimeoutException("Timed out waiting for LoadAck after ${timeoutMs}ms"))
            else -> Result.failure(IllegalStateException("Unexpected event while awaiting LoadAck: $evt"))
        }
    }

    fun sendCommand(command: CastCommand): Result<Unit> = runCatching {
        val socket = activeSocket ?: throw IllegalStateException("Cast sender is not connected")
        val keys = activeKeys ?: throw IllegalStateException("Cast session encryption is not established")
        val plaintext = CastMessageCodec.encodeCommand(command)
        val encrypted = CastCrypto.encryptFrame(
            key = keys.senderToReceiverKey,
            plaintext = plaintext,
            direction = CastDirection.SENDER_TO_RECEIVER.wire,
            sequence = sendSequence.getAndIncrement(),
        )
        check(socket.send(encrypted.toByteString())) { "Failed to enqueue encrypted Cast command" }
    }

    fun disconnect(reason: String = "client_disconnect") {
        manualDisconnect.set(true)
        reconnectJob?.cancel()
        if (activeKeys != null) {
            sendCommand(CastCommand.Disconnect(reason))
        }
        activeSocket?.close(1000, reason)
        cleanupSession()
        _sessionState.value = CastSessionState.Disconnected
    }

    override fun close() {
        disconnect("client_closed")
        scope.cancel()
    }

    private fun openConnection(target: CastServiceAnnouncement, attempt: Int) {
        cleanupSession()
        val url = target.webSocketUrl(useTls)
        _sessionState.value = CastSessionState.Connecting(url, attempt)
        val request = Request.Builder().url(url).build()
        activeSocket = okHttpClient.newWebSocket(request, ClientListener(target))
    }

    private fun cleanupSession() {
        activeSocket = null
        activeKeys?.wipe()
        activeKeys = null
        sendSequence.set(1L)
        lastRecvSequence = 0L
    }

    private fun scheduleReconnectIfAllowed() {
        if (manualDisconnect.get() || !reconnectPolicy.enabled) return
        val target = currentTarget ?: return
        val state = _sessionState.value
        if (state is CastSessionState.Refused) return
        val nextAttempt = ++attemptCounter
        if (nextAttempt > reconnectPolicy.maxAttempts) return
        val waitMs = reconnectPolicy.delayForAttempt(nextAttempt)
        reconnectJob?.cancel()
        reconnectJob = scope.launch {
            delay(waitMs)
            if (!manualDisconnect.get()) {
                openConnection(target, nextAttempt)
            }
        }
    }

    private inner class ClientListener(
        private val target: CastServiceAnnouncement,
    ) : WebSocketListener() {
        private val clientNonce = CastCrypto.randomBytes(CastProtocol.NONCE_BYTES)
        private var handshakeDone = false
        private var activePairing: SenderPairingHandshake? = null
        private var pendingPairingResult: CastPairingResult? = null
        private var pendingAuthSecret: ByteArray? = null
        private var pendingReceiverId: String? = null
        private var pendingReceiverName: String? = null

        override fun onOpen(webSocket: WebSocket, response: Response) {
            _sessionState.value = CastSessionState.Handshaking(target.id)
            val hello = CastHandshakeMessage.Hello(
                peerId = senderId,
                peerName = senderName,
                protocolVersion = CastProtocol.PROTOCOL_VERSION,
                curve = CastCrypto.CURVE_SECP256R1,
                clientNonce = CastCrypto.encodeBase64(clientNonce),
                hubFingerprint = hubFingerprint,
            )
            webSocket.send(CastHandshakeCodec.encode(hello))
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            if (handshakeDone) {
                webSocket.close(1008, "Unexpected plaintext frame")
                _sessionState.value = CastSessionState.Error("Unexpected plaintext frame after handshake")
                return
            }
            try {
                handleHandshakeMessage(webSocket, CastHandshakeCodec.decode(text))
            } catch (e: Exception) {
                pendingPairingResult?.let {
                    CastCrypto.secureWipe(it.sharedSecret)
                    it.sessionKeys.wipe()
                }
                pendingAuthSecret?.let { CastCrypto.secureWipe(it) }
                _sessionState.value = CastSessionState.Error(e.message ?: "Handshake failure")
                webSocket.close(1008, "Handshake error")
            }
        }

        override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
            val keys = activeKeys ?: return
            try {
                val decrypted = CastCrypto.decryptFrame(
                    key = keys.receiverToSenderKey,
                    frame = bytes.toByteArray(),
                    expectedDirection = CastDirection.RECEIVER_TO_SENDER.wire,
                    minExclusiveSequence = lastRecvSequence,
                )
                lastRecvSequence = decrypted.sequence
                val event = CastMessageCodec.decodeEvent(decrypted.payload)
                if (event is CastEvent.Snapshot) {
                    _latestSnapshot.value = event.snapshot
                }
                if (event is CastEvent.Unpaired) {
                    manualDisconnect.set(true)
                    pendingReceiverId?.let { peerStore.remove(it) }
                    peerStore.remove(target.id)
                    _sessionState.value = CastSessionState.Refused(event.reason)
                }
                _events.tryEmit(event)
            } catch (e: Exception) {
                _sessionState.value = CastSessionState.Error(e.message ?: "Frame decryption error")
                webSocket.close(1008, "Decryption failure")
            }
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(code, reason)
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            cleanupSession()
            if (_sessionState.value !is CastSessionState.Refused &&
                _sessionState.value !is CastSessionState.Error
            ) {
                _sessionState.value = CastSessionState.Disconnected
            }
            scheduleReconnectIfAllowed()
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            cleanupSession()
            if (_sessionState.value !is CastSessionState.Refused) {
                _sessionState.value = CastSessionState.Error(t.message ?: "WebSocket connection failed")
            }
            scheduleReconnectIfAllowed()
        }

        private fun handleHandshakeMessage(webSocket: WebSocket, message: CastHandshakeMessage) {
            when (message) {
                is CastHandshakeMessage.Auth -> handleAuthChallenge(webSocket, message)
                is CastHandshakeMessage.Unknown -> {
                    pendingReceiverId = message.receiverId
                    pendingReceiverName = message.receiverName
                    startPairing(webSocket)
                }
                is CastHandshakeMessage.PairKey -> handlePairKey(webSocket, message)
                is CastHandshakeMessage.Welcome -> completeWelcome(message)
                is CastHandshakeMessage.Refused -> {
                    manualDisconnect.set(true)
                    pendingPairingResult?.let {
                        CastCrypto.secureWipe(it.sharedSecret)
                        it.sessionKeys.wipe()
                    }
                    _sessionState.value = CastSessionState.Refused(message.reason)
                    webSocket.close(1008, message.reason)
                }
                else -> throw SecurityException("Unexpected handshake message: $message")
            }
        }

        private fun handleAuthChallenge(webSocket: WebSocket, auth: CastHandshakeMessage.Auth) {
            pendingReceiverId = auth.peerId
            val knownPeer = peerStore.get(auth.peerId)?.takeUnless { it.revoked }
            if (knownPeer == null) {
                startPairing(webSocket)
                return
            }
            val storedSecret = knownPeer.decodedSecret()
            val serverNonce = CastCrypto.decodeBase64(auth.nonce)
            val expectedReceiverProof = CastCrypto.computeAuthProof(
                storedSecret = storedSecret,
                roleLabel = CastProtocol.AUTH_ROLE_RECEIVER,
                localNonce = serverNonce,
                remoteNonce = clientNonce,
                localPeerId = auth.peerId,
                remotePeerId = senderId,
            )
            if (!CastCrypto.verifyAuthProof(expectedReceiverProof, CastCrypto.decodeBase64(auth.proof))) {
                CastCrypto.secureWipe(storedSecret)
                startPairing(webSocket)
                return
            }

            val ephemeralKeyPair = CastCrypto.generateEphemeralKeyPair(CastCrypto.CURVE_SECP256R1)
            val serverPub = CastCrypto.decodePublicKey(auth.ephemeralPublicKey, CastCrypto.CURVE_SECP256R1)
            val ecdhSecret = CastCrypto.deriveSharedSecret(ephemeralKeyPair.private, serverPub, CastCrypto.CURVE_SECP256R1)
            activeKeys = CastCrypto.deriveSessionKeys(storedSecret + ecdhSecret, clientNonce + serverNonce)
            CastCrypto.secureWipe(ecdhSecret)
            val senderProof = CastCrypto.computeAuthProof(
                storedSecret = storedSecret,
                roleLabel = CastProtocol.AUTH_ROLE_SENDER,
                localNonce = clientNonce,
                remoteNonce = serverNonce,
                localPeerId = senderId,
                remotePeerId = auth.peerId,
            )
            pendingAuthSecret = storedSecret
            webSocket.send(
                CastHandshakeCodec.encode(
                    CastHandshakeMessage.Auth(
                        peerId = senderId,
                        nonce = CastCrypto.encodeBase64(clientNonce),
                        proof = CastCrypto.encodeBase64(senderProof),
                        ephemeralPublicKey = CastCrypto.encodePublicKey(ephemeralKeyPair.public),
                    ),
                ),
            )
        }

        private fun startPairing(webSocket: WebSocket) {
            val pairing = SenderPairingHandshake(senderId, senderName)
            activePairing = pairing
            webSocket.send(CastHandshakeCodec.encode(pairing.createPairMessage()))
        }

        private fun handlePairKey(webSocket: WebSocket, pairKey: CastHandshakeMessage.PairKey) {
            val pairing = activePairing ?: throw SecurityException("Received PairKey without active pairing")
            val (reveal, result) = pairing.processPairKey(pairKey)
            pendingReceiverId = result.peerId
            pendingReceiverName = result.peerName
            val prompt = CastSessionState.PairingRequired(
                receiverId = result.peerId,
                receiverName = result.peerName,
                verificationCode = result.verificationCode,
            )
            _sessionState.value = prompt
            scope.launch {
                val approved = onPairingConfirm(prompt)
                if (!approved) {
                    manualDisconnect.set(true)
                    CastCrypto.secureWipe(result.sharedSecret)
                    result.sessionKeys.wipe()
                    _sessionState.value = CastSessionState.Refused("sender_rejected_code")
                    webSocket.close(1008, "sender_rejected_code")
                    return@launch
                }
                pendingPairingResult = result
                activeKeys = result.sessionKeys
                webSocket.send(CastHandshakeCodec.encode(reveal))
            }
        }

        private fun completeWelcome(welcome: CastHandshakeMessage.Welcome) {
            pendingPairingResult?.let { result ->
                val now = System.currentTimeMillis()
                peerStore.upsert(
                    CastPairedPeer(
                        peerId = welcome.receiverId,
                        peerName = welcome.receiverName,
                        sharedSecretBase64 = CastCrypto.encodeBase64(result.sharedSecret),
                        pairedAtMs = now,
                        lastSeenMs = now,
                    ),
                )
                CastCrypto.secureWipe(result.sharedSecret)
                pendingPairingResult = null
            } ?: peerStore.touch(welcome.receiverId)
            pendingAuthSecret?.let { CastCrypto.secureWipe(it) }
            pendingAuthSecret = null
            handshakeDone = true
            attemptCounter = 0
            _sessionState.value = CastSessionState.Connected(
                receiverId = welcome.receiverId,
                receiverName = welcome.receiverName,
                protocolVersion = welcome.protocolVersion,
                capabilities = welcome.capabilities,
            )
        }
    }

    companion object {
        private fun defaultOkHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .pingInterval(CastProtocol.HEARTBEAT_INTERVAL_MS, TimeUnit.MILLISECONDS)
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .build()
    }
}
