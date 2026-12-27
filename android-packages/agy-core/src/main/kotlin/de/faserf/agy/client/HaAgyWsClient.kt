// SPDX-License-Identifier: MIT
package de.faserf.agy.client

import de.faserf.network.FaserfHttpPool

import de.faserf.agy.model.AgyAlertEvent
import de.faserf.agy.model.AgyChatMessage
import de.faserf.agy.model.AgyChatSession
import de.faserf.agy.model.AgyFleetSessionsSnapshot
import de.faserf.agy.model.AgySessionsPayload
import de.faserf.agy.model.AgySnapshot
import org.json.JSONArray
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Multiplexed Home Assistant WebSocket RPC client for `ha-agy-headless`
 * (`agy_headless/snapshot`, `sessions`, `session_history`, `send_prompt`, `session_action`,
 * `switch_account`, `node_force_quota`) plus real-time approval & soul state events.
 */
class HaAgyWsClient(
    private val httpClient: OkHttpClient = defaultClient(),
    private val rpcTimeoutMs: Long = 12_000L,
) {
    private val connectMutex = Mutex()
    private val nextId = AtomicInteger(1)
    private val pending = ConcurrentHashMap<Int, CompletableDeferred<JSONObject>>()
    @Volatile private var activeSocket: WebSocket? = null
    @Volatile private var activeEndpoint: String = ""
    @Volatile private var activeToken: String = ""
    @Volatile private var authDeferred: CompletableDeferred<Unit>? = null

    private val _alerts = MutableSharedFlow<AgyAlertEvent>(extraBufferCapacity = 16)
    val alerts: SharedFlow<AgyAlertEvent> = _alerts.asSharedFlow()

    private val _remoteSoulJson = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val remoteSoulJson: SharedFlow<String> = _remoteSoulJson.asSharedFlow()

    private val _fleetStateChanged = MutableSharedFlow<Unit>(extraBufferCapacity = 8)
    val fleetStateChanged: SharedFlow<Unit> = _fleetStateChanged.asSharedFlow()

    private val _fleetDeltas = MutableSharedFlow<AgyChatSession>(extraBufferCapacity = 32)
    val fleetDeltas: SharedFlow<AgyChatSession> = _fleetDeltas.asSharedFlow()

    private val _resolvedSessionIds = MutableSharedFlow<String>(extraBufferCapacity = 32)
    val resolvedSessionIds: SharedFlow<String> = _resolvedSessionIds.asSharedFlow()

    suspend fun fetchSnapshot(haUrl: String, haToken: String): Result<AgySnapshot> =
        sendRpc(haUrl, haToken, JSONObject().put("type", "agy_headless/snapshot"))
            .map { HaAgyJsonParsers.parseSnapshot(it) }

    suspend fun fetchSessions(
        haUrl: String,
        haToken: String,
        entryId: String? = null,
        query: String = "",
        project: String = "",
        limit: Int = 100,
    ): Result<List<AgyChatSession>> =
        fetchSessionsWithProjects(haUrl, haToken, entryId, query, project, limit).map { it.sessions }

    suspend fun fetchSessionsWithProjects(
        haUrl: String,
        haToken: String,
        entryId: String? = null,
        query: String = "",
        project: String = "",
        limit: Int = 100,
    ): Result<AgySessionsPayload> {
        val cmd = JSONObject().put("type", "agy_headless/sessions").put("limit", limit)
        if (!entryId.isNullOrBlank()) cmd.put("entry_id", entryId)
        if (query.isNotBlank()) cmd.put("q", query.trim())
        if (project.isNotBlank()) cmd.put("project", project.trim())
        return sendRpc(haUrl, haToken, cmd).map { HaAgyJsonParsers.parseSessionsPayload(it, entryId.orEmpty()) }
    }

    suspend fun fetchSessionHistory(
        haUrl: String,
        haToken: String,
        sessionId: String,
        entryId: String? = null,
        limit: Int = 120,
    ): Result<List<AgyChatMessage>> {
        val cmd = JSONObject()
            .put("type", "agy_headless/session_history")
            .put("session_id", sessionId)
            .put("limit", limit)
        if (!entryId.isNullOrBlank()) cmd.put("entry_id", entryId)
        return sendRpc(haUrl, haToken, cmd).map { HaAgyJsonParsers.parseMessages(it) }
    }

    suspend fun sendPrompt(
        haUrl: String,
        haToken: String,
        prompt: String,
        entryId: String? = null,
        sessionId: String? = null,
        model: String? = null,
    ): Result<String> {
        val cmd = JSONObject().put("type", "agy_headless/send_prompt").put("prompt", prompt)
        if (!entryId.isNullOrBlank()) cmd.put("entry_id", entryId)
        if (!sessionId.isNullOrBlank()) cmd.put("session_id", sessionId)
        if (!model.isNullOrBlank()) cmd.put("model", model)
        return sendRpc(haUrl, haToken, cmd).map {
            it.optString("output", it.optString("response", it.optString("session_id", "Dispatched")))
        }
    }

    suspend fun sessionAction(
        haUrl: String,
        haToken: String,
        action: String,
        sessionId: String,
        entryId: String? = null,
        pinned: Boolean? = null,
        title: String? = null,
    ): Result<Boolean> {
        val cmd = JSONObject()
            .put("type", "agy_headless/session_action")
            .put("action", action)
            .put("session_id", sessionId)
        if (!entryId.isNullOrBlank()) cmd.put("entry_id", entryId)
        if (pinned != null) cmd.put("pinned", pinned)
        if (title != null) cmd.put("title", title)
        return sendRpc(haUrl, haToken, cmd).map { it.optBoolean("ok", true) }
    }

    suspend fun switchAccount(
        haUrl: String,
        haToken: String,
        email: String,
        entryId: String? = null,
    ): Result<Boolean> {
        val cmd = JSONObject().put("type", "agy_headless/switch_account").put("email", email)
        if (!entryId.isNullOrBlank()) cmd.put("entry_id", entryId)
        return sendRpc(haUrl, haToken, cmd).map { it.optBoolean("ok", true) }
    }

    suspend fun forceQuotaProbe(
        haUrl: String,
        haToken: String,
        entryId: String? = null,
    ): Result<Boolean> {
        val cmd = JSONObject().put("type", "agy_headless/node_force_quota")
        if (!entryId.isNullOrBlank()) cmd.put("entry_id", entryId)
        return sendRpc(haUrl, haToken, cmd).map { it.optBoolean("ok", true) }
    }

    suspend fun fetchFleetSessions(
        haUrl: String,
        haToken: String,
        includeArchived: Boolean = false,
        query: String = "",
        project: String = "",
        source: String = "",
        limit: Int = 200,
    ): Result<AgyFleetSessionsSnapshot> {
        val cmd = JSONObject()
            .put("type", "agy_headless/fleet_sessions")
            .put("include_archived", includeArchived)
            .put("limit", limit)
        if (query.isNotBlank()) cmd.put("q", query.trim())
        if (project.isNotBlank()) cmd.put("project", project.trim())
        if (source.isNotBlank()) cmd.put("source", source.trim())
        val primary = sendRpc(haUrl, haToken, cmd).map { HaAgyJsonParsers.parseFleetSessions(it) }
        if (primary.isSuccess) return primary
        val errMsg = primary.exceptionOrNull()?.message.orEmpty()
        if (!errMsg.contains("unknown", ignoreCase = true) && !errMsg.contains("not found", ignoreCase = true)) {
            return primary
        }
        return fetchSessionsWithProjects(haUrl, haToken, query = query, project = project, limit = limit)
            .map { legacy ->
                HaAgyJsonParsers.parseFleetSessions(JSONObject().put("projects", JSONArray(legacy.projects)))
                    .copy(sessions = legacy.sessions)
            }
    }

    suspend fun subscribeFleetUpdates(haUrl: String, haToken: String): Result<Boolean> = runCatching {
        val socket = ensureConnected(haUrl, haToken)
        socket.send(JSONObject().put("id", nextId.getAndIncrement()).put("type", "agy_headless/subscribe_fleet").toString())
        for (ev in FLEET_EVENT_TYPES) {
            socket.send(JSONObject().put("id", nextId.getAndIncrement()).put("type", "subscribe_events").put("event_type", ev).toString())
        }
        true
    }

    suspend fun answerSession(
        haUrl: String,
        haToken: String,
        sessionId: String,
        entryId: String? = null,
        source: String? = null,
        text: String? = null,
        optionIndices: List<Int>? = null,
        approve: Boolean? = null,
        mode: String? = null,
        model: String? = null,
    ): Result<Boolean> {
        val cmd = JSONObject().put("type", "agy_headless/answer_session").put("session_id", sessionId)
        if (!entryId.isNullOrBlank()) cmd.put("entry_id", entryId)
        if (!source.isNullOrBlank()) cmd.put("source", source)
        if (text != null) cmd.put("text", text)
        if (optionIndices != null) cmd.put("option_indices", JSONArray(optionIndices))
        if (approve != null) cmd.put("approve", approve)
        if (!mode.isNullOrBlank()) cmd.put("mode", mode)
        if (!model.isNullOrBlank()) cmd.put("model", model)
        return sendRpc(haUrl, haToken, cmd).map { it.optBoolean("ok", true) }
    }

    suspend fun sessionLifecycle(
        haUrl: String,
        haToken: String,
        sessionId: String,
        action: String,
        entryId: String? = null,
        source: String? = null,
        target: String? = null,
        title: String? = null,
    ): Result<Boolean> {
        val cmd = JSONObject().put("type", "agy_headless/session_lifecycle").put("session_id", sessionId).put("action", action)
        if (!entryId.isNullOrBlank()) cmd.put("entry_id", entryId)
        if (!source.isNullOrBlank()) cmd.put("source", source)
        if (!target.isNullOrBlank()) cmd.put("target", target)
        if (!title.isNullOrBlank()) cmd.put("title", title)
        return sendRpc(haUrl, haToken, cmd).map { it.optBoolean("ok", true) }
    }

    suspend fun sendRpc(haUrl: String, haToken: String, payload: JSONObject): Result<JSONObject> = runCatching {
        val socket = ensureConnected(haUrl, haToken)
        val id = nextId.getAndIncrement()
        val deferred = CompletableDeferred<JSONObject>()
        pending[id] = deferred
        try {
            val message = JSONObject(payload.toString()).put("id", id).toString()
            if (!socket.send(message)) throw IOException("Home Assistant WebSocket send failed")
            withTimeout(rpcTimeoutMs) { deferred.await() }
        } finally {
            pending.remove(id)
        }
    }

    fun close() {
        activeSocket?.close(1000, "closed")
        activeSocket = null
        activeEndpoint = ""
        activeToken = ""
        failAll(IOException("WebSocket closed"))
    }

    private suspend fun ensureConnected(haUrl: String, haToken: String): WebSocket = connectMutex.withLock {
        val wsUrl = toWsUrl(haUrl)
        val existing = activeSocket
        if (existing != null && wsUrl == activeEndpoint && haToken == activeToken && authDeferred?.isCompleted == true) {
            return@withLock existing
        }
        close()
        val authReady = CompletableDeferred<Unit>()
        authDeferred = authReady
        activeEndpoint = wsUrl
        activeToken = haToken

        val socket = httpClient.newWebSocket(
            Request.Builder().url(wsUrl).build(),
            object : WebSocketListener() {
                override fun onMessage(webSocket: WebSocket, text: String) = handleMessage(webSocket, text, haToken, authReady)
                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    authReady.completeExceptionally(t)
                    if (activeSocket === webSocket) activeSocket = null
                    failAll(t)
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    if (activeSocket === webSocket) activeSocket = null
                    failAll(IOException("WebSocket closed ($code)"))
                }
            },
        )
        activeSocket = socket
        withTimeout(10_000L) { authReady.await() }
        // Subscribe lazily to approval & soul state updates after authentication succeeds.
        socket.send(JSONObject().put("id", nextId.getAndIncrement()).put("type", "subscribe_events")
            .put("event_type", "agy_headless_approval_required").toString())
        socket.send(JSONObject().put("id", nextId.getAndIncrement()).put("type", "subscribe_events")
            .put("event_type", "state_changed").toString())
        socket
    }

    private fun handleMessage(ws: WebSocket, text: String, token: String, authReady: CompletableDeferred<Unit>) {
        val msg = runCatching { JSONObject(text) }.getOrNull() ?: return
        when (msg.optString("type")) {
            "auth_required" -> ws.send(JSONObject().put("type", "auth").put("access_token", token).toString())
            "auth_ok" -> authReady.complete(Unit)
            "auth_invalid" -> {
                val err = SecurityException("Home Assistant rejected authentication")
                authReady.completeExceptionally(err)
                ws.close(1008, "auth_invalid")
            }
            "result" -> {
                val id = msg.optInt("id", -1)
                val waiter = pending.remove(id) ?: return
                if (msg.optBoolean("success", false)) {
                    waiter.complete(msg.optJSONObject("result") ?: JSONObject().put("ok", true))
                } else {
                    val errMsg = msg.optJSONObject("error")?.optString("message").orEmpty().ifBlank { "HA RPC failed" }
                    waiter.completeExceptionally(IllegalStateException(errMsg))
                }
            }
            "event" -> handleEvent(msg.optJSONObject("event") ?: return)
        }
    }

    private fun handleEvent(event: JSONObject) {
        if (event.optString("type") == "fleet_sessions_delta") {
            HaAgyJsonParsers.parseFleetDeltaEvent(event)?.first?.let { _fleetDeltas.tryEmit(it) }
            return
        }
        val data = event.optJSONObject("data") ?: return
        when (event.optString("event_type")) {
            "agy_headless_approval_required" -> _alerts.tryEmit(HaAgyJsonParsers.parseApprovalEvent(data))
            "agy_headless_session_needs_input",
            "agy_headless_session_completed",
            "agy_headless_session_error",
            -> HaAgyJsonParsers.parseFleetDeltaEvent(data)?.first?.let { _fleetDeltas.tryEmit(it) }
            "agy_headless_session_resolved" -> {
                val sid = data.optString("session_id", data.optJSONObject("session")?.optString("session_id").orEmpty()).trim()
                if (sid.isNotEmpty()) _resolvedSessionIds.tryEmit(sid)
                HaAgyJsonParsers.parseFleetDeltaEvent(data)?.first?.let { _fleetDeltas.tryEmit(it) }
            }
            "state_changed" -> {
                val entityId = data.optString("entity_id", "")
                if (entityId == COMPANION_SOUL_ENTITY_ID) {
                    val soul = data.optJSONObject("new_state")?.optJSONObject("attributes")?.optString("soul_json").orEmpty()
                    if (soul.isNotBlank()) _remoteSoulJson.tryEmit(soul)
                } else if (entityId.contains("agy_headless")) {
                    _fleetStateChanged.tryEmit(Unit)
                }
            }
        }
    }

    private fun failAll(t: Throwable) {
        val iter = pending.values.iterator()
        while (iter.hasNext()) {
            iter.next().completeExceptionally(t)
            iter.remove()
        }
    }

    companion object {
        const val COMPANION_SOUL_ENTITY_ID = "sensor.faserf_agy_companion_soul"
        private val FLEET_EVENT_TYPES = listOf(
            "agy_headless_session_needs_input",
            "agy_headless_session_completed",
            "agy_headless_session_error",
            "agy_headless_session_resolved",
        )

        fun toWsUrl(haUrl: String): String {
            val base = haUrl.trim().trimEnd('/')
            val wsBase = when {
                base.startsWith("https://", true) -> "wss://${base.removePrefix("https://").removePrefix("HTTPS://")}"
                base.startsWith("http://", true) -> "ws://${base.removePrefix("http://").removePrefix("HTTP://")}"
                else -> "ws://$base"
            }
            return "$wsBase/api/websocket"
        }

        fun defaultClient(): OkHttpClient = FaserfHttpPool.client(connectTimeoutMs = 8_000L, readTimeoutMs = 0L, pingIntervalMs = 25_000L)
    }
}
