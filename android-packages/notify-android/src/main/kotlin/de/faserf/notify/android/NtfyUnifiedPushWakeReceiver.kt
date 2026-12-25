// SPDX-License-Identifier: MIT
package de.faserf.notify.android

import de.faserf.network.FaserfHttpPool

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import de.faserf.notify.NotificationEnvelope
import de.faserf.notify.TriageTier
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

/**
 * Zero-FCM UnifiedPush connector intent contract (`org.unifiedpush.android.connector.*`
 * & `org.unifiedpush.android.distributor.*`) plus payload decoder.
 */
object UnifiedPushContract {
    const val ACTION_MESSAGE: String = "org.unifiedpush.android.connector.MESSAGE"
    const val ACTION_NEW_ENDPOINT: String = "org.unifiedpush.android.connector.NEW_ENDPOINT"
    const val ACTION_UNREGISTERED: String = "org.unifiedpush.android.connector.UNREGISTERED"
    const val ACTION_REGISTRATION_FAILED: String = "org.unifiedpush.android.connector.REGISTRATION_FAILED"
    const val ACTION_REGISTER: String = "org.unifiedpush.android.distributor.REGISTER"
    const val ACTION_UNREGISTER: String = "org.unifiedpush.android.distributor.UNREGISTER"

    const val EXTRA_APPLICATION: String = "application"
    const val EXTRA_TOKEN: String = "token"
    const val EXTRA_VAPID: String = "vapid"
    const val EXTRA_BYTES_MESSAGE: String = "bytesMessage"
    const val EXTRA_MESSAGE: String = "message"
    const val EXTRA_ENDPOINT: String = "endpoint"
    const val EXTRA_MESSAGE_ID: String = "id"
    const val EXTRA_REASON: String = "reason"

    fun buildRegisterIntent(applicationPackage: String, distributorPackage: String, connectorToken: String, vapidPublicKey: String = ""): Intent =
        Intent(ACTION_REGISTER).apply {
            `package` = distributorPackage
            putExtra(EXTRA_APPLICATION, applicationPackage)
            putExtra(EXTRA_TOKEN, connectorToken)
            if (vapidPublicKey.isNotBlank()) putExtra(EXTRA_VAPID, vapidPublicKey.trim())
        }

    fun buildUnregisterIntent(distributorPackage: String, connectorToken: String): Intent =
        Intent(ACTION_UNREGISTER).apply { `package` = distributorPackage; putExtra(EXTRA_TOKEN, connectorToken) }

    fun decodePushPayload(bytesMessage: ByteArray?, fallbackText: String? = null): NotificationEnvelope? {
        val raw = when {
            bytesMessage != null && bytesMessage.isNotEmpty() -> String(bytesMessage, StandardCharsets.UTF_8)
            !fallbackText.isNullOrBlank() -> fallbackText
            else -> return null
        }.trim()
        if (raw.isEmpty()) return null
        return runCatching {
            val obj = JSONObject(raw)
            if (obj.optString("event") in setOf("open", "keepalive")) return null
            val innerMsg = obj.optString("message").trim()
            if (obj.has("event") && innerMsg.startsWith("{") && innerMsg.endsWith("}")) {
                return@runCatching NotificationEnvelope.fromJson(innerMsg)
            }
            if (obj.optString("event") == "message") {
                val tier = when (val prio = obj.optInt("priority", 3)) {
                    5 -> TriageTier.CRITICAL
                    4 -> TriageTier.URGENT
                    2 -> TriageTier.AMBIENT
                    else -> if (prio <= 1) TriageTier.SILENT else TriageTier.NORMAL
                }
                return@runCatching NotificationEnvelope(
                    id = obj.optString("id").ifBlank { "ntfy_${System.currentTimeMillis()}" },
                    topic = obj.optString("topic", "smarthome"),
                    title = obj.optString("title"),
                    message = innerMsg,
                    triageTier = tier,
                    silent = tier == TriageTier.SILENT,
                    timestampMs = obj.optLong("time", 0L) * 1000L,
                )
            }
            NotificationEnvelope.fromJson(obj)
        }.getOrElse { NotificationEnvelope(id = "raw_${raw.hashCode()}", title = "", message = raw) }
    }
}

data class NtfyWakeSpec(
    val baseUrl: String,
    val topic: String,
    val authToken: String = "",
    val sinceCursor: String = "latest",
    val pollTimeoutSeconds: Int = 45,
) {
    init {
        require(baseUrl.startsWith("http://") || baseUrl.startsWith("https://")) { "baseUrl must be http(s)" }
        require(topic.isNotBlank() && !topic.contains('/')) { "topic must be a single path segment" }
    }

    private val cleanBase: String get() = baseUrl.trimEnd('/')
    fun sseUrl(since: String = sinceCursor): String = "$cleanBase/$topic/sse?since=${since.ifBlank { "latest" }}"
    fun jsonStreamUrl(since: String = sinceCursor): String = "$cleanBase/$topic/json?since=${since.ifBlank { "latest" }}"
    fun pollOnceUrl(since: String = sinceCursor): String = "$cleanBase/$topic/json?poll=1&since=${since.ifBlank { "all" }}"
    fun unifiedPushEndpoint(): String = "$cleanBase/$topic?up=1"
}

data class NtfyWakeFrame(val cursorId: String, val event: String, val envelope: NotificationEnvelope)

object NtfySseParser {
    fun parseJsonLine(line: String): NtfyWakeFrame? {
        val trimmed = line.trim().removePrefix("data:").trim()
        if (!trimmed.startsWith("{")) return null
        val obj = runCatching { JSONObject(trimmed) }.getOrNull() ?: return null
        val ev = obj.optString("event", "message")
        if (ev == "open" || ev == "keepalive") return null
        val env = UnifiedPushContract.decodePushPayload(null, trimmed) ?: return null
        return NtfyWakeFrame(cursorId = obj.optString("id").ifBlank { env.id }, event = ev, envelope = env)
    }
}

class NtfyWakeClient(
    private val spec: NtfyWakeSpec,
    private val httpClient: OkHttpClient = defaultClient(spec.pollTimeoutSeconds),
) {
    fun pollOnce(since: String = spec.sinceCursor): List<NtfyWakeFrame> {
        val req = authorizedRequest(spec.pollOnceUrl(since), "application/x-ndjson")
        var bodyText = ""
        httpClient.newCall(req).execute().use { r ->
            if (r.isSuccessful) bodyText = r.body?.string().orEmpty()
        }
        return if (bodyText.isBlank()) emptyList() else bodyText.lineSequence().mapNotNull(NtfySseParser::parseJsonLine).toList()
    }

    fun streamSse(since: String = spec.sinceCursor, isActive: () -> Boolean = { true }, onFrame: (NtfyWakeFrame) -> Unit) {
        val req = authorizedRequest(spec.sseUrl(since), "text/event-stream")
        httpClient.newCall(req).execute().use { r ->
            if (!r.isSuccessful) return
            val source = r.body?.source() ?: return
            var eventType = "message"
            while (isActive() && !source.exhausted()) {
                val line = source.readUtf8Line() ?: break
                when {
                    line.startsWith("event:") -> eventType = line.removePrefix("event:").trim()
                    line.startsWith("data:") -> {
                        if (eventType != "open" && eventType != "keepalive") NtfySseParser.parseJsonLine(line)?.let(onFrame)
                        eventType = "message"
                    }
                }
            }
        }
    }

    private fun authorizedRequest(url: String, accept: String): Request = Request.Builder().url(url).header("Accept", accept).apply {
        if (spec.authToken.isNotBlank()) header("Authorization", "Bearer ${spec.authToken.trim()}")
    }.build()

    companion object {
        fun defaultClient(readTimeoutSeconds: Int = 45): OkHttpClient = FaserfHttpPool.client(
            connectTimeoutMs = 10_000L,
            readTimeoutMs = readTimeoutSeconds.coerceAtLeast(5).toLong() * 1_000L,
        )
    }
}

open class NtfyUnifiedPushWakeReceiver(
    private val expectedToken: String = "",
    private val listener: Listener? = null,
) : BroadcastReceiver() {
    interface Listener {
        fun onEnvelopeReceived(context: Context?, token: String, envelope: NotificationEnvelope)
        fun onNewEndpoint(context: Context?, token: String, endpoint: String) {}
        fun onUnregistered(context: Context?, token: String) {}
        fun onRegistrationFailed(context: Context?, token: String, reason: String) {}
    }

    override fun onReceive(context: Context?, intent: Intent?) {
        val action = intent?.action ?: return
        dispatchIntentData(
            context = context,
            action = action,
            token = intent.getStringExtra(UnifiedPushContract.EXTRA_TOKEN).orEmpty(),
            bytesMessage = intent.getByteArrayExtra(UnifiedPushContract.EXTRA_BYTES_MESSAGE),
            textMessage = intent.getStringExtra(UnifiedPushContract.EXTRA_MESSAGE),
            endpoint = intent.getStringExtra(UnifiedPushContract.EXTRA_ENDPOINT).orEmpty(),
            reason = intent.getStringExtra(UnifiedPushContract.EXTRA_REASON).orEmpty(),
        )
    }

    fun dispatchIntentData(
        context: Context?,
        action: String,
        token: String,
        bytesMessage: ByteArray? = null,
        textMessage: String? = null,
        endpoint: String = "",
        reason: String = "",
    ): Boolean {
        if (expectedToken.isNotBlank() && token != expectedToken) return false
        return when (action) {
            UnifiedPushContract.ACTION_MESSAGE -> {
                val env = UnifiedPushContract.decodePushPayload(bytesMessage, textMessage) ?: return false
                onEnvelopeReceived(context, token, env); listener?.onEnvelopeReceived(context, token, env); true
            }
            UnifiedPushContract.ACTION_NEW_ENDPOINT -> {
                if (endpoint.isBlank()) return false
                onNewEndpoint(context, token, endpoint); listener?.onNewEndpoint(context, token, endpoint); true
            }
            UnifiedPushContract.ACTION_UNREGISTERED -> {
                onUnregistered(context, token); listener?.onUnregistered(context, token); true
            }
            UnifiedPushContract.ACTION_REGISTRATION_FAILED -> {
                onRegistrationFailed(context, token, reason); listener?.onRegistrationFailed(context, token, reason); true
            }
            else -> false
        }
    }

    protected open fun onEnvelopeReceived(context: Context?, token: String, envelope: NotificationEnvelope) {}
    protected open fun onNewEndpoint(context: Context?, token: String, endpoint: String) {}
    protected open fun onUnregistered(context: Context?, token: String) {}
    protected open fun onRegistrationFailed(context: Context?, token: String, reason: String) {}
}
