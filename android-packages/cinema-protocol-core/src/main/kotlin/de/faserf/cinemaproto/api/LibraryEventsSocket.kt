// SPDX-License-Identifier: MIT
package de.faserf.cinemaproto.api

import de.faserf.cinemaproto.common.optNonBlankString
import de.faserf.cinemaproto.common.toStringList
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONException
import org.json.JSONObject

/**
 * Typed live events emitted by the Jellyfin/Emby `/socket` WebSocket endpoint.
 */
sealed class MediaSocketEvent {
    data class Connected(val serverId: String) : MediaSocketEvent()
    data class Disconnected(val serverId: String, val code: Int, val reason: String) : MediaSocketEvent()
    data class LibraryChanged(
        val serverId: String,
        val itemsAdded: List<String>,
        val itemsUpdated: List<String>,
        val itemsRemoved: List<String>,
    ) : MediaSocketEvent()
    data class UserDataChanged(val serverId: String, val userId: String?, val itemIds: List<String>) : MediaSocketEvent()
    data class PlaystateCommand(val serverId: String, val command: String, val seekPositionTicks: Long?) : MediaSocketEvent()
    data class SessionUpdated(val serverId: String) : MediaSocketEvent()
    data class Failure(val serverId: String, val error: String) : MediaSocketEvent()
    data class Raw(val serverId: String, val messageType: String, val payload: String) : MediaSocketEvent()
}

/**
 * OkHttp WebSocket client for Jellyfin/Emby `/socket` emitting typed library & playstate events.
 */
class LibraryEventsSocket(
    private val transport: MediaServerHttpTransport,
) {
    private val _events = MutableSharedFlow<MediaSocketEvent>(extraBufferCapacity = 64)
    val events: SharedFlow<MediaSocketEvent> = _events.asSharedFlow()

    @Volatile
    private var webSocket: WebSocket? = null

    fun connect() {
        disconnect()
        val req = Request.Builder().url(transport.buildWebSocketUrl()).build()
        webSocket = transport.httpClient.newWebSocket(req, Listener())
    }

    fun sendKeepAlive() {
        webSocket?.send("""{"MessageType":"KeepAlive"}""")
    }

    fun subscribeSessions(intervalMs: Long = 1500L) {
        val msg = JSONObject()
            .put("MessageType", "SessionsStart")
            .put("Data", "0,$intervalMs")
        webSocket?.send(msg.toString())
    }

    fun disconnect(code: Int = 1000, reason: String = "client_close") {
        webSocket?.close(code, reason)
        webSocket = null
    }

    private inner class Listener : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            _events.tryEmit(MediaSocketEvent.Connected(transport.config.id))
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            parseEvent(transport.config.id, text)?.let(_events::tryEmit)
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(code, reason)
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            _events.tryEmit(MediaSocketEvent.Disconnected(transport.config.id, code, reason))
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            _events.tryEmit(MediaSocketEvent.Failure(transport.config.id, t.message ?: t::class.simpleName.orEmpty()))
        }
    }

    companion object {
        fun parseEvent(serverId: String, rawJson: String): MediaSocketEvent? {
            val obj = try {
                JSONObject(rawJson)
            } catch (_: JSONException) {
                return null
            }
            val type = obj.optNonBlankString("MessageType") ?: return null
            val data = obj.optJSONObject("Data")
            return when (type) {
                "ForceKeepAlive", "KeepAlive" -> null
                "LibraryChanged" -> MediaSocketEvent.LibraryChanged(
                    serverId = serverId,
                    itemsAdded = data?.optJSONArray("ItemsAdded").toStringList(),
                    itemsUpdated = data?.optJSONArray("ItemsUpdated").toStringList(),
                    itemsRemoved = data?.optJSONArray("ItemsRemoved").toStringList(),
                )
                "UserDataChanged" -> {
                    val userDataList = data?.optJSONArray("UserDataList")
                    val ids = buildList {
                        if (userDataList != null) {
                            for (i in 0 until userDataList.length()) {
                                userDataList.optJSONObject(i)?.optNonBlankString("ItemId")?.let(::add)
                            }
                        }
                    }
                    MediaSocketEvent.UserDataChanged(
                        serverId = serverId,
                        userId = data?.optNonBlankString("UserId"),
                        itemIds = ids,
                    )
                }
                "Playstate" -> MediaSocketEvent.PlaystateCommand(
                    serverId = serverId,
                    command = data?.optNonBlankString("Command") ?: "Unknown",
                    seekPositionTicks = data?.takeIf { !it.isNull("SeekPositionTicks") }?.optLong("SeekPositionTicks"),
                )
                "Sessions" -> MediaSocketEvent.SessionUpdated(serverId)
                else -> MediaSocketEvent.Raw(serverId, type, rawJson)
            }
        }
    }
}
