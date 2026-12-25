// SPDX-License-Identifier: MIT
package de.faserf.cast.transport

import de.faserf.cast.crypto.CastCrypto
import de.faserf.cast.crypto.CastPairedPeerStore
import de.faserf.cast.crypto.CastSessionKeys
import de.faserf.cast.discovery.CastServiceAnnouncement
import de.faserf.cast.model.CastCommand
import de.faserf.cast.model.CastEvent
import de.faserf.cast.model.CastMessageCodec
import de.faserf.cast.model.CastPlaybackSnapshot
import de.faserf.cast.protocol.CastDirection
import de.faserf.cast.protocol.CastProtocol
import de.faserf.network.FaserfHttpPool
import java.io.Closeable
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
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
import okhttp3.WebSocket
import okio.ByteString.Companion.toByteString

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
    @Volatile private var lastRecvSequence: Long = 0L
    @Volatile private var activeSocket: WebSocket? = null
    @Volatile private var activeKeys: CastSessionKeys? = null
    @Volatile private var currentTarget: CastServiceAnnouncement? = null
    @Volatile private var reconnectJob: Job? = null
    @Volatile private var useTls: Boolean = false
    @Volatile private var attemptCounter: Int = 0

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
        } ?: return Result.failure(TimeoutException("Cast connect timed out after ${timeoutMs}ms"))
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
        val subscribed = async(start = CoroutineStart.UNDISPATCHED) {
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
            null -> Result.failure(TimeoutException("Timed out waiting for LoadAck after ${timeoutMs}ms"))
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
        val listener = CastSenderHandshakeListener(
            target = target,
            senderId = senderId,
            senderName = senderName,
            hubFingerprint = hubFingerprint,
            peerStore = peerStore,
            scope = scope,
            onPairingConfirm = onPairingConfirm,
            onState = { _sessionState.value = it },
            currentState = { _sessionState.value },
            onKeys = { activeKeys = it },
            currentKeys = { activeKeys },
            onEvent = { event ->
                if (event is CastEvent.Snapshot) _latestSnapshot.value = event.snapshot
                _events.tryEmit(event)
            },
            onLastRecvSequence = { lastRecvSequence = it },
            currentLastRecvSequence = { lastRecvSequence },
            onManualStop = { manualDisconnect.set(true) },
            onHandshakeComplete = { attemptCounter = 0 },
            onCleanup = ::cleanupSession,
            onScheduleReconnect = ::scheduleReconnectIfAllowed,
        )
        activeSocket = okHttpClient.newWebSocket(request, listener)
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
        if (_sessionState.value is CastSessionState.Refused) return
        val nextAttempt = ++attemptCounter
        if (nextAttempt > reconnectPolicy.maxAttempts) return
        val waitMs = reconnectPolicy.delayForAttempt(nextAttempt)
        reconnectJob?.cancel()
        reconnectJob = scope.launch {
            delay(waitMs)
            if (!manualDisconnect.get()) openConnection(target, nextAttempt)
        }
    }

    companion object {
        private fun defaultOkHttpClient(): OkHttpClient =
            FaserfHttpPool.websocketClient(pingIntervalMs = CastProtocol.HEARTBEAT_INTERVAL_MS)
    }
}
