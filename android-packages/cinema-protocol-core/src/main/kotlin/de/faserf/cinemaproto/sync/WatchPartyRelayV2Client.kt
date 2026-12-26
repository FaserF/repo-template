// SPDX-License-Identifier: MIT
package de.faserf.cinemaproto.sync

import de.faserf.cinemaproto.common.normalizeBaseUrl
import de.faserf.cinemaproto.common.optBoolOrNull
import de.faserf.cinemaproto.common.optIntOrNull
import de.faserf.cinemaproto.common.optLongOrNull
import de.faserf.cinemaproto.common.optNonBlankString
import de.faserf.cinemaproto.common.toObjectList
import de.faserf.network.FaserfHttpPool
import de.faserf.network.PlaybackDriftAction
import de.faserf.network.PlaybackDriftCorrector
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
import java.util.Base64

/**
 * Exact wire protocol constants mirrored verbatim from `relay_protocol.json` (protocolVersion = 2).
 */
object RelayProtocolV2 {
    const val PROTOCOL_VERSION = 2
    const val LEGACY_PROTOCOL_VERSION = 0
    const val MAX_ROOM_SIZE = 8
    const val MAX_MESSAGE_SIZE = 65_536
    const val MAX_SESSION_ID_LENGTH = 64
    const val MAX_PEER_ID_LENGTH = 128
    const val RECONNECT_TOKEN_BYTES = 32
    val ID_PATTERN = Regex("^[A-Za-z0-9_-]+$")

    const val PUBLIC_RELAY_URL = "wss://relay.openwatch.party/v2/relay"
    const val DEFAULT_SELF_HOSTED_PATH = "/v2/relay"

    // clientMessageTypes
    const val C_CREATE = "create"
    const val C_JOIN = "join"
    const val C_RESUME = "resume"
    const val C_BROADCAST = "broadcast"
    const val C_SEND_TO = "sendTo"
    const val C_PING = "ping"
    const val C_LEAVE = "leave"
    const val C_END_SESSION = "endSession"
    const val C_TRANSFER_HOST = "transferHost"

    // serverMessageTypes
    const val S_CREATED = "created"
    const val S_JOINED = "joined"
    const val S_RESUMED = "resumed"
    const val S_PEER_JOINED = "peerJoined"
    const val S_PEER_LEFT = "peerLeft"
    const val S_MESSAGE = "message"
    const val S_ERROR = "error"
    const val S_PONG = "pong"
    const val S_LEFT = "left"
    const val S_ENDED = "ended"
    const val S_HOST_CHANGED = "hostChanged"
    const val S_HOST_TRANSFER_ELIGIBILITY = "hostTransferEligibility"

    // errorCodes
    const val ERR_RATE_LIMITED = "rate_limited"
    const val ERR_INVALID_MESSAGE = "invalid_message"
    const val ERR_ROOM_EXISTS = "room_exists"
    const val ERR_ROOM_NOT_FOUND = "room_not_found"
    const val ERR_ROOM_FULL = "room_full"
    const val ERR_NOT_IN_ROOM = "not_in_room"
    const val ERR_ALREADY_IN_ROOM = "already_in_room"
    const val ERR_PEER_ID_UNAVAILABLE = "peer_id_unavailable"
    const val ERR_PROTOCOL_MISMATCH = "protocol_mismatch"
    const val ERR_NOT_HOST = "not_host"
    const val ERR_PEER_NOT_FOUND = "peer_not_found"
    const val ERR_HOST_TRANSFER_UNAVAILABLE = "host_transfer_unavailable"

    // features / capabilities
    const val FEATURE_ATOMIC_HOST_TRANSFER = "atomicHostTransfer"
    const val FEATURE_AUTHENTICATED_RESUME = "authenticatedResume"
    const val CAP_HOST_TRANSFER = "hostTransfer"

    fun isValidId(id: String, maxLen: Int): Boolean =
        id.isNotEmpty() && id.length <= maxLen && ID_PATTERN.matches(id)

    fun isValidReconnectToken(token: String): Boolean {
        val raw = token.trim()
        if (raw.isEmpty()) return false
        return try {
            Base64.getUrlDecoder().decode(raw).size == RECONNECT_TOKEN_BYTES
        } catch (_: IllegalArgumentException) {
            try {
                Base64.getDecoder().decode(raw).size == RECONNECT_TOKEN_BYTES
            } catch (_: IllegalArgumentException) {
                raw.length == RECONNECT_TOKEN_BYTES * 2 && raw.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }
            }
        }
    }
}

/**
 * Configuration for connecting to a self-hosted `media_hub` `/v2/relay` or `wss://relay.openwatch.party/v2/relay`.
 */
data class WatchPartyRelayConfig(
    val relayBaseUrl: String,
    val peerId: String,
    val displayName: String,
    val authToken: String? = null,
    val maxPeers: Int = RelayProtocolV2.MAX_ROOM_SIZE,
) {
    val effectiveMaxPeers: Int
        get() = maxPeers.coerceIn(1, RelayProtocolV2.MAX_ROOM_SIZE)
}

data class WatchPartyPeer(
    val peerId: String,
    val displayName: String,
    val isHost: Boolean = false,
    val positionMs: Long = 0L,
    val latencyMs: Long? = null,
)

data class WatchPartyRoomState(
    val sessionId: String,
    val hostPeerId: String,
    val isLocked: Boolean = false,
    val maxPeers: Int = RelayProtocolV2.MAX_ROOM_SIZE,
    val peers: List<WatchPartyPeer> = emptyList(),
    val reconnectToken: String? = null,
    val hostTransferEligible: Boolean = false,
    val eligibleHostPeerIds: List<String> = emptyList(),
    val lastSequence: Long = 0L,
) {
    val roomCode: String get() = sessionId
    val isFull: Boolean get() = peers.size >= maxPeers.coerceAtMost(RelayProtocolV2.MAX_ROOM_SIZE)
    fun isHost(peerId: String): Boolean = hostPeerId == peerId
}

/**
 * Typed inbound server frames matching `relay_protocol.json` v2 verbatim.
 */
sealed class RelayServerFrame {
    data class Connected(val relayUrl: String) : RelayServerFrame()
    data class Created(val sessionId: String, val peerId: String, val hostPeerId: String, val reconnectToken: String?, val peers: List<WatchPartyPeer>, val isLocked: Boolean) : RelayServerFrame()
    data class Joined(val sessionId: String, val peerId: String, val hostPeerId: String, val reconnectToken: String?, val peers: List<WatchPartyPeer>, val isLocked: Boolean) : RelayServerFrame()
    data class Resumed(val sessionId: String, val peerId: String, val hostPeerId: String, val reconnectToken: String?, val peers: List<WatchPartyPeer>, val isLocked: Boolean) : RelayServerFrame()
    data class PeerJoined(val sessionId: String, val peer: WatchPartyPeer) : RelayServerFrame()
    data class PeerLeft(val sessionId: String, val peerId: String, val reason: String?) : RelayServerFrame()
    data class Message(val sessionId: String, val fromPeerId: String, val toPeerId: String?, val payload: JSONObject) : RelayServerFrame()
    data class Error(val code: String, val message: String, val requestType: String? = null) : RelayServerFrame()
    data class Pong(val id: Long?, val serverTimeMs: Long?) : RelayServerFrame()
    data class Left(val sessionId: String, val reason: String?) : RelayServerFrame()
    data class Ended(val sessionId: String, val reason: String?) : RelayServerFrame()
    data class HostChanged(val sessionId: String, val previousHostPeerId: String?, val hostPeerId: String, val epoch: Long?) : RelayServerFrame()
    data class HostTransferEligibility(val sessionId: String, val eligible: Boolean, val candidatePeerIds: List<String>) : RelayServerFrame()
    data class Disconnected(val code: Int, val reason: String) : RelayServerFrame()
}

/**
 * Verbatim `relay_protocol.json` v2 WebSocket client for self-hosted `media_hub` and public Open Watch Party relays.
 */
class WatchPartyRelayV2Client(
    val config: WatchPartyRelayConfig,
    private val httpClient: OkHttpClient = FaserfHttpPool.baseClient,
) {
    private val _frames = MutableSharedFlow<RelayServerFrame>(extraBufferCapacity = 64)
    val frames: SharedFlow<RelayServerFrame> = _frames.asSharedFlow()

    private val _roomState = MutableStateFlow<WatchPartyRoomState?>(null)
    val roomState: StateFlow<WatchPartyRoomState?> = _roomState.asStateFlow()

    @Volatile
    private var webSocket: WebSocket? = null

    @Volatile
    var lastReconnectToken: String? = config.authToken
        private set

    fun buildRelayWebSocketUrl(): String {
        val raw = normalizeBaseUrl(config.relayBaseUrl.ifBlank { RelayProtocolV2.PUBLIC_RELAY_URL })
        val wsBase = when {
            raw.startsWith("https://", ignoreCase = true) -> "wss://${raw.substring(8)}"
            raw.startsWith("http://", ignoreCase = true) -> "ws://${raw.substring(7)}"
            raw.startsWith("wss://", ignoreCase = true) || raw.startsWith("ws://", ignoreCase = true) -> raw
            else -> "wss://$raw"
        }
        val uri = URI.create(wsBase)
        return if (uri.path.isNullOrBlank() || uri.path == "/") "$wsBase${RelayProtocolV2.DEFAULT_SELF_HOSTED_PATH}" else wsBase
    }

    fun connect() {
        disconnect()
        val url = buildRelayWebSocketUrl()
        val builder = Request.Builder().url(url)
        config.authToken?.takeIf { it.isNotBlank() }?.let { builder.header("Authorization", "Bearer $it") }
        webSocket = httpClient.newWebSocket(builder.build(), Listener(url))
    }

    fun disconnect(code: Int = 1000, reason: String = "client_close") {
        webSocket?.close(code, reason)
        webSocket = null
    }

    fun create(sessionId: String = generateRoomCode(), locked: Boolean = false, capabilities: List<String> = listOf(RelayProtocolV2.CAP_HOST_TRANSFER)): String {
        val normalized = normalizeRoomCode(sessionId)
        require(RelayProtocolV2.isValidId(normalized, RelayProtocolV2.MAX_SESSION_ID_LENGTH)) { "Invalid sessionId: $sessionId" }
        sendFrame(encodeCreate(normalized, config.peerId, config.displayName, config.effectiveMaxPeers, locked, capabilities))
        return normalized
    }

    fun join(sessionId: String, capabilities: List<String> = listOf(RelayProtocolV2.CAP_HOST_TRANSFER)): Boolean {
        val normalized = normalizeRoomCode(sessionId)
        require(RelayProtocolV2.isValidId(normalized, RelayProtocolV2.MAX_SESSION_ID_LENGTH)) { "Invalid sessionId: $sessionId" }
        return sendFrame(encodeJoin(normalized, config.peerId, config.displayName, capabilities))
    }

    fun resume(sessionId: String, reconnectToken: String = lastReconnectToken.orEmpty()): Boolean {
        val normalized = normalizeRoomCode(sessionId)
        require(RelayProtocolV2.isValidId(normalized, RelayProtocolV2.MAX_SESSION_ID_LENGTH)) { "Invalid sessionId: $sessionId" }
        require(reconnectToken.isNotBlank()) { "Authenticated resume requires a non-blank reconnectToken" }
        return sendFrame(encodeResume(normalized, config.peerId, reconnectToken))
    }

    fun broadcast(payload: JSONObject): Boolean {
        val state = _roomState.value ?: return false
        return sendFrame(encodeBroadcast(state.sessionId, payload))
    }

    fun sendTo(targetPeerId: String, payload: JSONObject): Boolean {
        val state = _roomState.value ?: return false
        require(RelayProtocolV2.isValidId(targetPeerId, RelayProtocolV2.MAX_PEER_ID_LENGTH)) { "Invalid targetPeerId" }
        return sendFrame(encodeSendTo(state.sessionId, targetPeerId, payload))
    }

    fun ping(id: Long = System.currentTimeMillis()): Boolean = sendFrame(encodePing(id))

    fun leave(): Boolean {
        val sid = _roomState.value?.sessionId ?: return false
        return sendFrame(encodeLeave(sid))
    }

    fun endSession(): Boolean {
        val state = _roomState.value ?: return false
        if (!state.isHost(config.peerId)) return false
        return sendFrame(encodeEndSession(state.sessionId))
    }

    fun transferHost(targetPeerId: String): Boolean {
        val state = _roomState.value ?: return false
        if (!state.isHost(config.peerId) || targetPeerId == config.peerId) return false
        return sendFrame(encodeTransferHost(state.sessionId, targetPeerId))
    }

    internal fun handleIncomingFrame(rawJson: String): RelayServerFrame? {
        val frame = decodeServerFrame(rawJson) ?: return null
        when (frame) {
            is RelayServerFrame.Created -> applyRoomEntry(frame.sessionId, frame.hostPeerId, frame.isLocked, frame.peers, frame.reconnectToken)
            is RelayServerFrame.Joined -> applyRoomEntry(frame.sessionId, frame.hostPeerId, frame.isLocked, frame.peers, frame.reconnectToken)
            is RelayServerFrame.Resumed -> applyRoomEntry(frame.sessionId, frame.hostPeerId, frame.isLocked, frame.peers, frame.reconnectToken)
            is RelayServerFrame.PeerJoined -> _roomState.value?.let { cur ->
                val dedup = cur.peers.filterNot { it.peerId == frame.peer.peerId }
                if (dedup.size < RelayProtocolV2.MAX_ROOM_SIZE) _roomState.value = cur.copy(peers = dedup + frame.peer)
            }
            is RelayServerFrame.PeerLeft -> _roomState.value?.let { cur ->
                _roomState.value = cur.copy(peers = cur.peers.filterNot { it.peerId == frame.peerId })
            }
            is RelayServerFrame.HostChanged -> _roomState.value?.let { cur ->
                _roomState.value = cur.copy(
                    hostPeerId = frame.hostPeerId,
                    peers = cur.peers.map { p -> p.copy(isHost = p.peerId == frame.hostPeerId) },
                )
            }
            is RelayServerFrame.HostTransferEligibility -> _roomState.value?.let { cur ->
                _roomState.value = cur.copy(
                    hostTransferEligible = frame.eligible,
                    eligibleHostPeerIds = frame.candidatePeerIds,
                )
            }
            is RelayServerFrame.Left, is RelayServerFrame.Ended -> _roomState.value = null
            else -> Unit
        }
        return frame
    }

    private fun applyRoomEntry(sessionId: String, hostPeerId: String, isLocked: Boolean, peers: List<WatchPartyPeer>, token: String?) {
        token?.takeIf { it.isNotBlank() }?.let { lastReconnectToken = it }
        _roomState.value = WatchPartyRoomState(
            sessionId = sessionId,
            hostPeerId = hostPeerId,
            isLocked = isLocked,
            maxPeers = config.effectiveMaxPeers,
            peers = peers.take(RelayProtocolV2.MAX_ROOM_SIZE),
            reconnectToken = token ?: lastReconnectToken,
        )
    }

    private fun sendFrame(frame: JSONObject): Boolean {
        val text = frame.toString()
        if (text.toByteArray(Charsets.UTF_8).size > RelayProtocolV2.MAX_MESSAGE_SIZE) return false
        return webSocket?.send(text) == true
    }

    private inner class Listener(private val url: String) : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) { _frames.tryEmit(RelayServerFrame.Connected(url)) }
        override fun onMessage(webSocket: WebSocket, text: String) { handleIncomingFrame(text)?.let(_frames::tryEmit) }
        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(code, reason) }
        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) { _frames.tryEmit(RelayServerFrame.Disconnected(code, reason)) }
        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            _frames.tryEmit(RelayServerFrame.Error(RelayProtocolV2.ERR_INVALID_MESSAGE, t.message ?: t::class.simpleName.orEmpty()))
        }
    }

    companion object {
        const val PROTOCOL_VERSION = RelayProtocolV2.PROTOCOL_VERSION
        const val ROOM_CODE_LENGTH = 6
        const val MAX_PEERS = RelayProtocolV2.MAX_ROOM_SIZE
        private const val ROOM_CODE_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        private val ROOM_CODE_REGEX = Regex("^[A-Z0-9]{$ROOM_CODE_LENGTH}$")
        private val secureRandom = SecureRandom()

        fun normalizeRoomCode(code: String): String = code.trim().uppercase().replace("-", "")
        fun isValidRoomCode(code: String): Boolean = ROOM_CODE_REGEX.matches(normalizeRoomCode(code))
        fun generateRoomCode(): String = buildString(ROOM_CODE_LENGTH) {
            repeat(ROOM_CODE_LENGTH) { append(ROOM_CODE_ALPHABET[secureRandom.nextInt(ROOM_CODE_ALPHABET.length)]) }
        }

        fun encodeCreate(sessionId: String, peerId: String, displayName: String, maxRoomSize: Int = MAX_PEERS, locked: Boolean = false, capabilities: List<String> = emptyList()): JSONObject =
            baseClient(RelayProtocolV2.C_CREATE).apply {
                put("sessionId", sessionId)
                put("peerId", peerId)
                put("displayName", displayName)
                put("maxRoomSize", maxRoomSize.coerceIn(1, MAX_PEERS))
                put("locked", locked)
                if (capabilities.isNotEmpty()) put("capabilities", org.json.JSONArray(capabilities))
            }

        fun encodeJoin(sessionId: String, peerId: String, displayName: String, capabilities: List<String> = emptyList()): JSONObject =
            baseClient(RelayProtocolV2.C_JOIN).apply {
                put("sessionId", sessionId)
                put("peerId", peerId)
                put("displayName", displayName)
                if (capabilities.isNotEmpty()) put("capabilities", org.json.JSONArray(capabilities))
            }

        fun encodeResume(sessionId: String, peerId: String, reconnectToken: String): JSONObject =
            baseClient(RelayProtocolV2.C_RESUME).apply {
                put("sessionId", sessionId)
                put("peerId", peerId)
                put("reconnectToken", reconnectToken)
            }

        fun encodeBroadcast(sessionId: String, payload: JSONObject): JSONObject =
            baseClient(RelayProtocolV2.C_BROADCAST).apply {
                put("sessionId", sessionId)
                put("payload", payload)
            }

        fun encodeSendTo(sessionId: String, targetPeerId: String, payload: JSONObject): JSONObject =
            baseClient(RelayProtocolV2.C_SEND_TO).apply {
                put("sessionId", sessionId)
                put("toPeerId", targetPeerId)
                put("payload", payload)
            }

        fun encodePing(id: Long = System.currentTimeMillis()): JSONObject =
            baseClient(RelayProtocolV2.C_PING).put("id", id)

        fun encodeLeave(sessionId: String): JSONObject =
            baseClient(RelayProtocolV2.C_LEAVE).put("sessionId", sessionId)

        fun encodeEndSession(sessionId: String): JSONObject =
            baseClient(RelayProtocolV2.C_END_SESSION).put("sessionId", sessionId)

        fun encodeTransferHost(sessionId: String, targetPeerId: String): JSONObject =
            baseClient(RelayProtocolV2.C_TRANSFER_HOST).put("sessionId", sessionId).put("targetPeerId", targetPeerId)

        private fun baseClient(type: String): JSONObject = JSONObject()
            .put("type", type)
            .put("protocolVersion", PROTOCOL_VERSION)

        fun decodeServerFrame(rawJson: String): RelayServerFrame? {
            val obj = try { JSONObject(rawJson) } catch (_: JSONException) { return null }
            val sessionId = obj.optNonBlankString("sessionId") ?: ""
            return when (obj.optNonBlankString("type")) {
                RelayProtocolV2.S_CREATED -> RelayServerFrame.Created(
                    sessionId = sessionId,
                    peerId = obj.optNonBlankString("peerId") ?: return null,
                    hostPeerId = obj.optNonBlankString("hostPeerId") ?: return null,
                    reconnectToken = obj.optNonBlankString("reconnectToken"),
                    peers = parsePeers(obj),
                    isLocked = obj.optBoolOrNull("locked") ?: false,
                )
                RelayProtocolV2.S_JOINED -> RelayServerFrame.Joined(
                    sessionId = sessionId,
                    peerId = obj.optNonBlankString("peerId") ?: return null,
                    hostPeerId = obj.optNonBlankString("hostPeerId") ?: return null,
                    reconnectToken = obj.optNonBlankString("reconnectToken"),
                    peers = parsePeers(obj),
                    isLocked = obj.optBoolOrNull("locked") ?: false,
                )
                RelayProtocolV2.S_RESUMED -> RelayServerFrame.Resumed(
                    sessionId = sessionId,
                    peerId = obj.optNonBlankString("peerId") ?: return null,
                    hostPeerId = obj.optNonBlankString("hostPeerId") ?: return null,
                    reconnectToken = obj.optNonBlankString("reconnectToken"),
                    peers = parsePeers(obj),
                    isLocked = obj.optBoolOrNull("locked") ?: false,
                )
                RelayProtocolV2.S_PEER_JOINED -> {
                    val peer = parsePeer(obj.optJSONObject("peer") ?: obj) ?: return null
                    RelayServerFrame.PeerJoined(sessionId, peer)
                }
                RelayProtocolV2.S_PEER_LEFT -> RelayServerFrame.PeerLeft(
                    sessionId = sessionId,
                    peerId = obj.optNonBlankString("peerId") ?: return null,
                    reason = obj.optNonBlankString("reason"),
                )
                RelayProtocolV2.S_MESSAGE -> RelayServerFrame.Message(
                    sessionId = sessionId,
                    fromPeerId = obj.optNonBlankString("fromPeerId") ?: return null,
                    toPeerId = obj.optNonBlankString("toPeerId"),
                    payload = obj.optJSONObject("payload") ?: JSONObject(),
                )
                RelayProtocolV2.S_ERROR -> RelayServerFrame.Error(
                    code = obj.optNonBlankString("code") ?: RelayProtocolV2.ERR_INVALID_MESSAGE,
                    message = obj.optNonBlankString("message") ?: "Relay error",
                    requestType = obj.optNonBlankString("requestType"),
                )
                RelayProtocolV2.S_PONG -> RelayServerFrame.Pong(
                    id = obj.optLongOrNull("id"),
                    serverTimeMs = obj.optLongOrNull("serverTime"),
                )
                RelayProtocolV2.S_LEFT -> RelayServerFrame.Left(sessionId, obj.optNonBlankString("reason"))
                RelayProtocolV2.S_ENDED -> RelayServerFrame.Ended(sessionId, obj.optNonBlankString("reason"))
                RelayProtocolV2.S_HOST_CHANGED -> RelayServerFrame.HostChanged(
                    sessionId = sessionId,
                    previousHostPeerId = obj.optNonBlankString("previousHostPeerId"),
                    hostPeerId = obj.optNonBlankString("hostPeerId") ?: obj.optNonBlankString("newHostPeerId") ?: return null,
                    epoch = obj.optLongOrNull("epoch"),
                )
                RelayProtocolV2.S_HOST_TRANSFER_ELIGIBILITY -> {
                    val ids = obj.optJSONArray("candidatePeerIds")?.let { arr ->
                        (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { s -> s.isNotBlank() } }
                    } ?: emptyList()
                    RelayServerFrame.HostTransferEligibility(
                        sessionId = sessionId,
                        eligible = obj.optBoolOrNull("eligible") ?: false,
                        candidatePeerIds = ids,
                    )
                }
                else -> null
            }
        }

        private fun parsePeers(obj: JSONObject): List<WatchPartyPeer> =
            obj.optJSONArray("peers").toObjectList().mapNotNull(::parsePeer)

        private fun parsePeer(obj: JSONObject): WatchPartyPeer? {
            val id = obj.optNonBlankString("peerId") ?: return null
            return WatchPartyPeer(
                peerId = id,
                displayName = obj.optNonBlankString("displayName") ?: id,
                isHost = obj.optBoolOrNull("isHost") ?: false,
                positionMs = obj.optLongOrNull("positionMs") ?: 0L,
                latencyMs = obj.optLongOrNull("latencyMs"),
            )
        }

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
    }
}
