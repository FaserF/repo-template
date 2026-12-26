// SPDX-License-Identifier: MIT
package de.faserf.updater

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Lightweight OkHttp WebSocket client for Home Assistant `/api/websocket`.
 * Streams `state_changed` events for `update.*` entities and executes
 * `update/release_notes` RPC requests.
 */
class HaUpdateWebSocketClient(
    private val http: OkHttpClient,
    private val baseUrlProvider: () -> String,
    private val tokenProvider: () -> String,
    private val onStateChanged: (JSONObject) -> Unit = {},
) {
    private val msgId = AtomicInteger(1)
    private val pending = ConcurrentHashMap<Int, CompletableDeferred<JSONObject?>>()
    private val authReady = ConcurrentHashMap<WebSocket, CompletableDeferred<Boolean>>()
    private val _events = MutableSharedFlow<JSONObject>(extraBufferCapacity = 64)
    val events: Flow<JSONObject> = _events.asSharedFlow()

    @Volatile
    private var socket: WebSocket? = null

    @Volatile
    private var authenticated = false

    fun connect(): Boolean {
        val base = baseUrlProvider().trim().trimEnd('/')
        val token = tokenProvider().trim()
        if (base.isEmpty() || token.isEmpty()) return false
        if (socket != null && authenticated) return true
        disconnect()

        val wsUrl = toWebSocketUrl(base)
        val req = Request.Builder().url(wsUrl).build()
        val deferred = CompletableDeferred<Boolean>()
        lateinit var ws: WebSocket
        ws = http.newWebSocket(req, object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                val obj = runCatching { JSONObject(text) }.getOrNull() ?: return
                when (obj.optString("type")) {
                    "auth_required" -> {
                        webSocket.send(JSONObject().put("type", "auth").put("access_token", token).toString())
                    }
                    "auth_ok" -> {
                        authenticated = true
                        authReady[webSocket]?.complete(true)
                        val subId = msgId.getAndIncrement()
                        webSocket.send(
                            JSONObject()
                                .put("id", subId)
                                .put("type", "subscribe_events")
                                .put("event_type", "state_changed")
                                .toString(),
                        )
                    }
                    "auth_invalid" -> {
                        authenticated = false
                        authReady[webSocket]?.complete(false)
                    }
                    "event" -> {
                        val event = obj.optJSONObject("event") ?: return
                        val data = event.optJSONObject("data") ?: return
                        val entityId = data.optString("entity_id")
                        if (!entityId.startsWith("update.")) return
                        val newState = data.optJSONObject("new_state") ?: return
                        _events.tryEmit(newState)
                        onStateChanged(newState)
                    }
                    "result" -> {
                        val id = obj.optInt("id", -1)
                        val target = pending.remove(id) ?: return
                        if (obj.optBoolean("success", false)) {
                            target.complete(obj.optJSONObject("result") ?: JSONObject().put("raw", obj.opt("result")))
                        } else {
                            target.complete(null)
                        }
                    }
                }
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                authenticated = false
                authReady.remove(webSocket)?.complete(false)
                failAllPending()
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                authenticated = false
                authReady.remove(webSocket)?.complete(false)
                failAllPending()
            }
        })
        authReady[ws] = deferred
        socket = ws
        return true
    }

    suspend fun awaitReady(timeoutMs: Long = 5_000L): Boolean {
        val ws = socket ?: return false
        if (authenticated) return true
        val def = authReady[ws] ?: return false
        return withTimeoutOrNull(timeoutMs) { def.await() } ?: false
    }

    suspend fun fetchReleaseNotes(entityId: String, timeoutMs: Long = 8_000L): String? {
        if (!authenticated && !connect()) return null
        if (!awaitReady(timeoutMs = 5_000L)) return null
        val ws = socket ?: return null
        val id = msgId.getAndIncrement()
        val deferred = CompletableDeferred<JSONObject?>()
        pending[id] = deferred
        val sent = ws.send(
            JSONObject()
                .put("id", id)
                .put("type", "update/release_notes")
                .put("entity_id", entityId)
                .toString(),
        )
        if (!sent) {
            pending.remove(id)
            return null
        }
        val res = withTimeoutOrNull(timeoutMs) { deferred.await() } ?: run {
            pending.remove(id)
            return null
        }
        return when {
            res.has("raw") && !res.isNull("raw") -> res.optString("raw").takeIf { it.isNotBlank() }
            res.has("release_notes") -> res.optString("release_notes").takeIf { it.isNotBlank() }
            else -> null
        }
    }

    fun disconnect() {
        authenticated = false
        socket?.close(1000, "closed")
        socket = null
        authReady.clear()
        failAllPending()
    }

    private fun failAllPending() {
        pending.values.forEach { it.complete(null) }
        pending.clear()
    }

    companion object {
        fun toWebSocketUrl(baseHttpUrl: String): String {
            val clean = baseHttpUrl.trim().trimEnd('/')
            return when {
                clean.startsWith("https://", ignoreCase = true) -> "wss://${clean.substring(8)}/api/websocket"
                clean.startsWith("http://", ignoreCase = true) -> "ws://${clean.substring(7)}/api/websocket"
                else -> "wss://$clean/api/websocket"
            }
        }
    }
}
