// SPDX-License-Identifier: MIT
package de.faserf.cinemaproto.sync

import de.faserf.network.FaserfHttpPool
import de.faserf.network.PlaybackDriftAction
import de.faserf.network.PlaybackDriftCorrector

import de.faserf.cinemaproto.common.encodeQueryParam
import de.faserf.cinemaproto.common.normalizeBaseUrl
import de.faserf.cinemaproto.common.optBoolOrNull
import de.faserf.cinemaproto.common.optDoubleOrNull
import de.faserf.cinemaproto.common.optLongOrNull
import de.faserf.cinemaproto.common.optNonBlankString
import de.faserf.cinemaproto.common.toObjectList
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONException
import org.json.JSONObject
import java.net.URI
import java.security.SecureRandom

/**
 * Configuration for connecting to a self-hosted Open Watch Party v2 relay server.
 */
data class WatchPartyRelayConfig(
    val relayBaseUrl: String,
    val peerId: String,
    val displayName: String,
    val authToken: String? = null,
    val maxPeers: Int = WatchPartyRelayV2Client.MAX_PEERS,
) {
    val effectiveMaxPeers: Int
        get() = maxPeers.coerceIn(1, WatchPartyRelayV2Client.MAX_PEERS)
}

data class WatchPartyPeer(
    val peerId: String,
    val displayName: String,
    val isHost: Boolean,
    val isReady: Boolean = true,
    val positionMs: Long = 0L,
    val latencyMs: Long? = null,
)

data class WatchPartyPlaybackState(
    val itemId: String,
    val mediaSourceId: String? = null,
    val positionMs: Long,
    val isPaused: Boolean,
    val playbackRate: Double = 1.0,
    val hostTimestampMs: Long = System.currentTimeMillis(),
    val sequence: Long = 0L,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("itemId", itemId)
        mediaSourceId?.let { put("mediaSourceId", it) }
        put("positionMs", positionMs)
        put("isPaused", isPaused)
        put("playbackRate", playbackRate)
        put("hostTimestampMs", hostTimestampMs)
        put("sequence", sequence)
    }

    companion object {
        fun fromJson(obj: JSONObject?): WatchPartyPlaybackState? {
            if (obj == null) return null
            val itemId = obj.optNonBlankString("itemId") ?: return null
            return WatchPartyPlaybackState(
                itemId = itemId,
                mediaSourceId = obj.optNonBlankString("mediaSourceId"),
                positionMs = obj.optLongOrNull("positionMs") ?: 0L,
                isPaused = obj.optBoolOrNull("isPaused") ?: false,
                playbackRate = obj.optDoubleOrNull("playbackRate") ?: 1.0,
                hostTimestampMs = obj.optLongOrNull("hostTimestampMs") ?: 0L,
                sequence = obj.optLongOrNull("sequence") ?: 0L,
            )
        }
    }
}

data class WatchPartyRoomState(
    val roomCode: String,
    val hostPeerId: String,
    val isLocked: Boolean,
    val maxPeers: Int,
    val peers: List<WatchPartyPeer>,
    val playback: WatchPartyPlaybackState? = null,
    val resumeToken: String? = null,
    val hostEpoch: Long = 1L,
) {
    val isFull: Boolean get() = peers.size >= maxPeers.coerceAtMost(WatchPartyRelayV2Client.MAX_PEERS)
    fun isHost(peerId: String): Boolean = hostPeerId == peerId
}

sealed class WatchPartyEvent {
    data class Connected(val relayUrl: String) : WatchPartyEvent()
    data class RoomJoined(val state: WatchPartyRoomState) : WatchPartyEvent()
    data class PeerJoined(val peer: WatchPartyPeer, val peerCount: Int) : WatchPartyEvent()
    data class PeerLeft(val peerId: String, val peerCount: Int) : WatchPartyEvent()
    data class PlaybackSynced(val playback: WatchPartyPlaybackState, val senderPeerId: String) : WatchPartyEvent()
    data class HostTransferred(val previousHostId: String, val newHostId: String, val hostEpoch: Long) : WatchPartyEvent()
    data class RoomLockChanged(val isLocked: Boolean, val changedByPeerId: String) : WatchPartyEvent()
    data class SessionResumed(val state: WatchPartyRoomState) : WatchPartyEvent()
    data class ChatMessage(val peerId: String, val displayName: String, val text: String, val timestampMs: Long) : WatchPartyEvent()
    data class Error(val code: String, val message: String) : WatchPartyEvent()
    data class Disconnected(val code: Int, val reason: String) : WatchPartyEvent()
}

/**
 * Clean-room Open Watch Party v2 relay WebSocket client.
 *
 * Supports self-hosted relay URLs, 6-char room codes, up to 8 peers per room,
 * atomic epoch-guarded host transfer, room locking, and authenticated session resume.
 */
class WatchPartyRelayV2Client(
    val config: WatchPartyRelayConfig,
    private val httpClient: OkHttpClient = FaserfHttpPool.baseClient,
) {
    private val _events = MutableSharedFlow<WatchPartyEvent>(extraBufferCapacity = 64)
    val events: SharedFlow<WatchPartyEvent> = _events.asSharedFlow()

    private val _roomState = MutableStateFlow<WatchPartyRoomState?>(null)
    val roomState: StateFlow<WatchPartyRoomState?> = _roomState.asStateFlow()

    @Volatile
    private var webSocket: WebSocket? = null

    @Volatile
    private var lastResumeToken: String? = config.authToken

    fun buildRelayWebSocketUrl(): String {
        val raw = normalizeBaseUrl(config.relayBaseUrl)
        val wsBase = when {
            raw.startsWith("https://", ignoreCase = true) -> "wss://${raw.substring(8)}"
            raw.startsWith("http://", ignoreCase = true) -> "ws://${raw.substring(7)}"
            raw.startsWith("wss://", ignoreCase = true) || raw.startsWith("ws://", ignoreCase = true) -> raw
            else -> "wss://$raw"
        }
        val uri = URI.create(wsBase)
        val withPath = if (uri.path.isNullOrBlank() || uri.path == "/") "$wsBase/v2/relay" else wsBase
        val sep = if (withPath.contains("?")) "&" else "?"
        val query = buildList {
            add("protocol=$PROTOCOL_VERSION")
            add("peerId=${encodeQueryParam(config.peerId)}")
            add("displayName=${encodeQueryParam(config.displayName)}")
        }.joinToString("&")
        return "$withPath$sep$query"
    }

    fun connect() {
        disconnect()
        val url = buildRelayWebSocketUrl()
        val builder = Request.Builder().url(url)
        config.authToken?.takeIf { it.isNotBlank() }?.let { token ->
            builder.header("Authorization", "Bearer $token")
        }
        webSocket = httpClient.newWebSocket(builder.build(), Listener(url))
    }

    fun disconnect(code: Int = 1000, reason: String = "client_close") {
        webSocket?.close(code, reason)
        webSocket = null
    }

    fun createRoom(
        roomCode: String = generateRoomCode(),
        initialPlayback: WatchPartyPlaybackState? = null,
        locked: Boolean = false,
    ): String {
        val normalized = normalizeRoomCode(roomCode)
        require(isValidRoomCode(normalized)) { "Watch Party room code must be $ROOM_CODE_LENGTH alphanumeric characters" }
        val payload = baseFrame("room.create", normalized).apply {
            put("maxPeers", config.effectiveMaxPeers)
            put("isLocked", locked)
            put("displayName", config.displayName)
            initialPlayback?.let { put("playback", it.toJson()) }
        }
        sendFrame(payload)
        return normalized
    }

    fun joinRoom(roomCode: String): Boolean {
        val normalized = normalizeRoomCode(roomCode)
        require(isValidRoomCode(normalized)) { "Invalid 6-char Watch Party room code: $roomCode" }
        val payload = baseFrame("room.join", normalized).apply {
            put("displayName", config.displayName)
        }
        return sendFrame(payload)
    }

    /**
     * Requests authenticated session resume after reconnect using the server-issued [resumeToken].
     */
    fun resumeSession(
        roomCode: String,
        resumeToken: String = lastResumeToken.orEmpty(),
    ): Boolean {
        val normalized = normalizeRoomCode(roomCode)
        require(isValidRoomCode(normalized)) { "Invalid 6-char Watch Party room code: $roomCode" }
        require(resumeToken.isNotBlank()) { "Authenticated resume requires a non-blank resumeToken" }
        val payload = baseFrame("session.resume", normalized).apply {
            put("resumeToken", resumeToken)
            put("displayName", config.displayName)
        }
        return sendFrame(payload)
    }

    fun sendPlaybackSync(playback: WatchPartyPlaybackState): Boolean {
        val state = _roomState.value ?: return false
        val payload = baseFrame("playback.sync", state.roomCode).apply {
            put("playback", playback.toJson())
        }
        return sendFrame(payload)
    }

    /**
     * Initiates an atomic host transfer guarded by the current monotonic [WatchPartyRoomState.hostEpoch].
     */
    fun transferHost(targetPeerId: String): Boolean {
        val state = _roomState.value ?: return false
        if (!state.isHost(config.peerId)) return false
        if (targetPeerId == config.peerId || state.peers.none { it.peerId == targetPeerId }) return false
        val payload = baseFrame("host.transfer", state.roomCode).apply {
            put("targetPeerId", targetPeerId)
            put("expectedEpoch", state.hostEpoch)
        }
        return sendFrame(payload)
    }

    /**
     * Locks or unlocks room admission (host-only command).
     */
    fun setRoomLocked(locked: Boolean): Boolean {
        val state = _roomState.value ?: return false
        if (!state.isHost(config.peerId)) return false
        val payload = baseFrame("room.lock", state.roomCode).apply {
            put("isLocked", locked)
        }
        return sendFrame(payload)
    }

    fun sendChat(text: String): Boolean {
        val state = _roomState.value ?: return false
        val clean = text.trim()
        if (clean.isEmpty()) return false
        val payload = baseFrame("chat.send", state.roomCode).apply {
            put("displayName", config.displayName)
            put("text", clean)
            put("timestampMs", System.currentTimeMillis())
        }
        return sendFrame(payload)
    }

    fun sendHeartbeat(positionMs: Long): Boolean {
        val state = _roomState.value ?: return false
        val payload = baseFrame("peer.heartbeat", state.roomCode).apply {
            put("positionMs", positionMs.coerceAtLeast(0L))
        }
        return sendFrame(payload)
    }

    /**
     * Applies an inbound relay JSON frame to local state and returns the typed event.
     */
    internal fun handleIncomingFrame(rawJson: String): WatchPartyEvent? {
        val event = parseMessage(rawJson) ?: return null
        when (event) {
            is WatchPartyEvent.RoomJoined -> {
                _roomState.value = event.state
                event.state.resumeToken?.let { lastResumeToken = it }
            }
            is WatchPartyEvent.SessionResumed -> {
                _roomState.value = event.state
                event.state.resumeToken?.let { lastResumeToken = it }
            }
            is WatchPartyEvent.PeerJoined -> {
                _roomState.value?.let { current ->
                    val deduplicated = current.peers.filterNot { it.peerId == event.peer.peerId }
                    if (deduplicated.size < current.maxPeers.coerceAtMost(MAX_PEERS)) {
                        _roomState.value = current.copy(peers = deduplicated + event.peer)
                    }
                }
            }
            is WatchPartyEvent.PeerLeft -> {
                _roomState.value?.let { current ->
                    _roomState.value = current.copy(peers = current.peers.filterNot { it.peerId == event.peerId })
                }
            }
            is WatchPartyEvent.PlaybackSynced -> {
                _roomState.value?.let { current ->
                    _roomState.value = current.copy(playback = event.playback)
                }
            }
            is WatchPartyEvent.HostTransferred -> {
                _roomState.value?.let { current ->
                    // Enforce monotonic epoch to guarantee atomic host handoff ordering.
                    if (event.hostEpoch > current.hostEpoch) {
                        val updatedPeers = current.peers.map { p ->
                            p.copy(isHost = p.peerId == event.newHostId)
                        }
                        _roomState.value = current.copy(
                            hostPeerId = event.newHostId,
                            hostEpoch = event.hostEpoch,
                            peers = updatedPeers,
                        )
                    }
                }
            }
            is WatchPartyEvent.RoomLockChanged -> {
                _roomState.value?.let { current ->
                    _roomState.value = current.copy(isLocked = event.isLocked)
                }
            }
            else -> Unit
        }
        return event
    }

    private fun baseFrame(type: String, roomCode: String): JSONObject = JSONObject().apply {
        put("v", PROTOCOL_VERSION)
        put("type", type)
        put("roomCode", roomCode)
        put("peerId", config.peerId)
    }

    private fun sendFrame(payload: JSONObject): Boolean = webSocket?.send(payload.toString()) == true

    private inner class Listener(private val url: String) : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            _events.tryEmit(WatchPartyEvent.Connected(url))
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            handleIncomingFrame(text)?.let(_events::tryEmit)
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(code, reason)
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            _events.tryEmit(WatchPartyEvent.Disconnected(code, reason))
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            _events.tryEmit(WatchPartyEvent.Error("transport_failure", t.message ?: t::class.simpleName.orEmpty()))
        }
    }

    companion object {
        const val PROTOCOL_VERSION = 2
        const val ROOM_CODE_LENGTH = 6
        const val MAX_PEERS = 8
        private const val ROOM_CODE_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        private val ROOM_CODE_REGEX = Regex("^[A-Z0-9]{$ROOM_CODE_LENGTH}$")
        private val secureRandom = SecureRandom()

        fun normalizeRoomCode(code: String): String = code.trim().uppercase()

        fun isValidRoomCode(code: String): Boolean = ROOM_CODE_REGEX.matches(normalizeRoomCode(code))

        fun generateRoomCode(): String = buildString(ROOM_CODE_LENGTH) {
            repeat(ROOM_CODE_LENGTH) {
                append(ROOM_CODE_ALPHABET[secureRandom.nextInt(ROOM_CODE_ALPHABET.length)])
            }
        }

        fun parseMessage(rawJson: String): WatchPartyEvent? {
            val obj = try {
                JSONObject(rawJson)
            } catch (_: JSONException) {
                return null
            }
            return when (obj.optNonBlankString("type")) {
                "room.state" -> parseRoomState(obj)?.let(WatchPartyEvent::RoomJoined)
                "session.resumed" -> parseRoomState(obj)?.let(WatchPartyEvent::SessionResumed)
                "peer.joined" -> {
                    val peer = parsePeer(obj.optJSONObject("peer")) ?: return null
                    WatchPartyEvent.PeerJoined(peer, obj.optInt("peerCount", 1))
                }
                "peer.left" -> {
                    val peerId = obj.optNonBlankString("peerId") ?: return null
                    WatchPartyEvent.PeerLeft(peerId, obj.optInt("peerCount", 0))
                }
                "playback.sync" -> {
                    val playback = WatchPartyPlaybackState.fromJson(obj.optJSONObject("playback")) ?: return null
                    WatchPartyEvent.PlaybackSynced(playback, obj.optNonBlankString("senderPeerId") ?: "")
                }
                "host.transferred" -> {
                    val prev = obj.optNonBlankString("previousHostId") ?: ""
                    val next = obj.optNonBlankString("newHostId") ?: return null
                    val epoch = obj.optLongOrNull("hostEpoch") ?: 1L
                    WatchPartyEvent.HostTransferred(prev, next, epoch)
                }
                "room.locked" -> WatchPartyEvent.RoomLockChanged(
                    isLocked = obj.optBoolOrNull("isLocked") ?: false,
                    changedByPeerId = obj.optNonBlankString("changedByPeerId") ?: "",
                )
                "chat.message" -> WatchPartyEvent.ChatMessage(
                    peerId = obj.optNonBlankString("peerId") ?: "",
                    displayName = obj.optNonBlankString("displayName") ?: "",
                    text = obj.optNonBlankString("text").orEmpty(),
                    timestampMs = obj.optLongOrNull("timestampMs") ?: 0L,
                )
                "error" -> WatchPartyEvent.Error(
                    code = obj.optNonBlankString("code") ?: "unknown_error",
                    message = obj.optNonBlankString("message") ?: "Relay error",
                )
                else -> null
            }
        }

        private fun parseRoomState(obj: JSONObject): WatchPartyRoomState? {
            val code = obj.optNonBlankString("roomCode")?.let(::normalizeRoomCode) ?: return null
            val hostId = obj.optNonBlankString("hostPeerId") ?: return null
            val maxPeers = obj.optInt("maxPeers", MAX_PEERS).coerceIn(1, MAX_PEERS)
            val peers = obj.optJSONArray("peers").toObjectList().mapNotNull(::parsePeer).take(MAX_PEERS)
            return WatchPartyRoomState(
                roomCode = code,
                hostPeerId = hostId,
                isLocked = obj.optBoolOrNull("isLocked") ?: false,
                maxPeers = maxPeers,
                peers = peers,
                playback = WatchPartyPlaybackState.fromJson(obj.optJSONObject("playback")),
                resumeToken = obj.optNonBlankString("resumeToken"),
                hostEpoch = obj.optLongOrNull("hostEpoch") ?: 1L,
            )
        }

        /**
         * Computes Watch Party playback drift correction using the shared pure-JVM [PlaybackDriftCorrector].
         */
        fun correctDrift(
            localPositionMs: Long,
            hostTargetPositionMs: Long,
            deadbandMs: Long = PlaybackDriftCorrector.DEFAULT_DEADBAND_MS,
            hardSeekMs: Long = PlaybackDriftCorrector.DEFAULT_HARD_SEEK_MS,
        ): PlaybackDriftAction = PlaybackDriftCorrector.correctDrift(
            localPositionMs = localPositionMs,
            targetPositionMs = hostTargetPositionMs,
            deadbandMs = deadbandMs,
            hardSeekMs = hardSeekMs,
        )

        private fun parsePeer(obj: JSONObject?): WatchPartyPeer? {
            if (obj == null) return null
            val id = obj.optNonBlankString("peerId") ?: return null
            return WatchPartyPeer(
                peerId = id,
                displayName = obj.optNonBlankString("displayName") ?: id,
                isHost = obj.optBoolOrNull("isHost") ?: false,
                isReady = obj.optBoolOrNull("isReady") ?: true,
                positionMs = obj.optLongOrNull("positionMs") ?: 0L,
                latencyMs = obj.optLongOrNull("latencyMs"),
            )
        }
    }
}
