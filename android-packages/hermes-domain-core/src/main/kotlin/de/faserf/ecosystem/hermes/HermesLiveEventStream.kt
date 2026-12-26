// SPDX-License-Identifier: MIT
package de.faserf.ecosystem.hermes

import de.faserf.network.FaserfHttpPool
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

data class HermesLiveEvent(
    val eventType: String,
    val payload: JSONObject,
    val id: String = "",
)

/**
 * Pure-JVM SSE client streaming live events from `/api/v1/events/stream`
 * (Chat tokens, Action Receipts, Fleet alerts, Coding updates, Notification Autopilot).
 */
class HermesLiveEventStream(
    private val baseUrlProvider: () -> String,
    private val tokenProvider: () -> String,
    private val http: OkHttpClient = FaserfHttpPool.client(connectTimeoutMs = 6_000, readTimeoutMs = 0),
    private val reconnectDelayMs: Long = 3_000L,
) {
    fun events(surface: String = "launcher"): Flow<HermesLiveEvent> = flow {
        var lastEventId = ""
        while (currentCoroutineContext().isActive) {
            val base = baseUrlProvider().trim().trimEnd('/')
            if (base.isBlank()) {
                delay(reconnectDelayMs)
                continue
            }
            val reqBuilder = Request.Builder()
                .url("$base${HermesEndpoints.EVENTS_STREAM}?surface=$surface")
                .header("Accept", "text/event-stream")
            val token = tokenProvider().trim()
            if (token.isNotBlank()) reqBuilder.header("Authorization", "Bearer $token")
            if (lastEventId.isNotBlank()) reqBuilder.header("Last-Event-ID", lastEventId)

            runCatching {
                http.newCall(reqBuilder.build()).execute().use { resp ->
                    if (!resp.isSuccessful) return@use
                    val source = resp.body?.source() ?: return@use
                    var curEvent = "message"
                    var curId = ""
                    val dataBuf = StringBuilder()
                    while (currentCoroutineContext().isActive) {
                        val line = source.readUtf8Line() ?: break
                        when {
                            line.startsWith(":") -> Unit
                            line.startsWith("event:") -> curEvent = line.removePrefix("event:").trim()
                            line.startsWith("id:") -> curId = line.removePrefix("id:").trim()
                            line.startsWith("data:") -> {
                                if (dataBuf.isNotEmpty()) dataBuf.append('\n')
                                dataBuf.append(line.removePrefix("data:").trim())
                            }
                            line.isEmpty() -> {
                                if (dataBuf.isNotEmpty()) {
                                    val json = runCatching { JSONObject(dataBuf.toString()) }.getOrElse {
                                        JSONObject().put("raw", dataBuf.toString())
                                    }
                                    if (curId.isNotBlank()) lastEventId = curId
                                    emit(HermesLiveEvent(eventType = curEvent, payload = json, id = curId))
                                    dataBuf.setLength(0)
                                    curEvent = "message"
                                }
                            }
                        }
                    }
                }
            }
            delay(reconnectDelayMs)
        }
    }.flowOn(Dispatchers.IO)
}
