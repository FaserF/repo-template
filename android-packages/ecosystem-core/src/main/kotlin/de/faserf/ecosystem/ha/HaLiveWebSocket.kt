// SPDX-License-Identifier: MIT
package de.faserf.ecosystem.ha

import kotlinx.coroutines.CompletableDeferred
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicInteger

internal data class HaWsRequestIds(
    val states: Int,
    val registry: Int,
    val areas: Int,
    val subState: Int,
    val subRegistry: Int,
)

internal fun createHaWebSocketListener(
    token: String,
    reqIds: HaWsRequestIds,
    msgId: AtomicInteger,
    ended: CompletableDeferred<Unit>,
    onAuthOk: () -> Unit,
    onAuthInvalid: () -> Unit,
    onAreaRegistry: (JSONArray) -> Unit,
    onEntityRegistry: (JSONArray) -> Unit,
    onStates: (JSONArray) -> Unit,
    onStateDelta: (String, JSONObject?) -> Unit,
): WebSocketListener = object : WebSocketListener() {
    override fun onMessage(webSocket: WebSocket, text: String) {
        val msg = runCatching { JSONObject(text) }.getOrNull() ?: return
        when (msg.optString("type")) {
            "auth_required" -> webSocket.send(
                JSONObject().put("type", "auth").put("access_token", token).toString(),
            )
            "auth_ok" -> {
                onAuthOk()
                webSocket.send(JSONObject().put("id", reqIds.areas).put("type", "config/area_registry/list").toString())
                webSocket.send(JSONObject().put("id", reqIds.registry).put("type", "config/entity_registry/list").toString())
                webSocket.send(JSONObject().put("id", reqIds.states).put("type", "get_states").toString())
                webSocket.send(JSONObject().put("id", reqIds.subState).put("type", "subscribe_events").put("event_type", "state_changed").toString())
                webSocket.send(JSONObject().put("id", reqIds.subRegistry).put("type", "subscribe_events").put("event_type", "entity_registry_updated").toString())
            }
            "auth_invalid" -> {
                onAuthInvalid()
                ended.complete(Unit)
            }
            "result" -> {
                if (msg.optBoolean("success")) {
                    val resArr = msg.optJSONArray("result") ?: return
                    when (msg.optInt("id")) {
                        reqIds.areas -> onAreaRegistry(resArr)
                        reqIds.registry -> onEntityRegistry(resArr)
                        else -> onStates(resArr)
                    }
                }
            }
            "event" -> {
                val ev = msg.optJSONObject("event") ?: return
                val data = ev.optJSONObject("data") ?: return
                when (ev.optString("event_type")) {
                    "state_changed" -> onStateDelta(data.optString("entity_id"), data.optJSONObject("new_state"))
                    "entity_registry_updated" -> {
                        val eid = data.optString("entity_id")
                        if (eid.isNotBlank()) {
                            webSocket.send(JSONObject().put("id", msgId.incrementAndGet()).put("type", "config/entity_registry/list").toString())
                        }
                    }
                }
            }
        }
    }

    override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
        if (!ended.isCompleted) ended.complete(Unit)
    }

    override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
        webSocket.close(1000, null)
    }

    override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
        if (!ended.isCompleted) ended.complete(Unit)
    }
}
