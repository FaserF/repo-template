// SPDX-License-Identifier: MIT
package de.faserf.videobridge.cast

import de.faserf.network.FaserfHttpPool
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.UUID

/**
 * Validated 12-digit TV Lounge pairing code (`XXX-XXX-XXX-XXX`).
 */
@JvmInline
value class LoungePairingCode private constructor(val digits: String) {
    fun formatted(): String =
        "${digits.substring(0, 3)}-${digits.substring(3, 6)}-${digits.substring(6, 9)}-${digits.substring(9, 12)}"

    companion object {
        fun parseOrNull(raw: String): LoungePairingCode? {
            val digitsOnly = raw.filter { it.isDigit() }
            return if (digitsOnly.length == 12) LoungePairingCode(digitsOnly) else null
        }

        fun parse(raw: String): LoungePairingCode =
            parseOrNull(raw) ?: throw IllegalArgumentException("Pairing code must contain exactly 12 digits: '$raw'")
    }
}

enum class LoungeSessionState {
    DISCONNECTED,
    PAIRING,
    CONNECTED,
    ERROR,
}

/**
 * Paired TV screen descriptor returned by the Lounge pairing API.
 */
data class LoungeScreenInfo(
    val screenId: String,
    val loungeToken: String,
    val name: String,
    val clientName: String = "TVHTML5",
    val expirationMs: Long? = null,
)

/**
 * Active Lounge bind session tracking sequence counters (`ofs`, `rid`, `aid`).
 */
data class LoungeSession(
    val screen: LoungeScreenInfo,
    val remoteClientId: String,
    val remoteClientName: String,
    val sessionId: String,
    val gsessionId: String,
    val rid: Int = 1,
    val ofs: Int = 0,
    val aid: Int = 0,
    val state: LoungeSessionState = LoungeSessionState.CONNECTED,
)

/**
 * Remote control and queue handoff commands sent from phone/controller to a paired TV screen.
 */
sealed interface LoungeQueueCommand {
    val actionName: String
    fun toPayloadParams(): Map<String, String>

    data class SetPlaylist(
        val videoId: String,
        val currentTimeSec: Double = 0.0,
        val listId: String = "",
        val videoIds: List<String> = emptyList(),
        val currentIndex: Int = 0,
    ) : LoungeQueueCommand {
        override val actionName: String = "setPlaylist"
        override fun toPayloadParams(): Map<String, String> = linkedMapOf(
            "videoId" to videoId.trim(),
            "currentTime" to String.format(Locale.US, "%.1f", currentTimeSec.coerceAtLeast(0.0)),
            "listId" to listId.trim(),
            "currentIndex" to currentIndex.coerceAtLeast(0).toString(),
        ).apply {
            if (videoIds.isNotEmpty()) {
                put("videoIds", videoIds.joinToString(","))
            }
        }
    }

    data class AddVideo(val videoId: String) : LoungeQueueCommand {
        override val actionName: String = "addVideo"
        override fun toPayloadParams(): Map<String, String> = mapOf("videoId" to videoId.trim())
    }

    data object Play : LoungeQueueCommand {
        override val actionName: String = "play"
        override fun toPayloadParams(): Map<String, String> = emptyMap()
    }

    data object Pause : LoungeQueueCommand {
        override val actionName: String = "pause"
        override fun toPayloadParams(): Map<String, String> = emptyMap()
    }

    data class SeekTo(val newTimeSec: Double) : LoungeQueueCommand {
        override val actionName: String = "seekTo"
        override fun toPayloadParams(): Map<String, String> = mapOf(
            "newTime" to String.format(Locale.US, "%.1f", newTimeSec.coerceAtLeast(0.0)),
        )
    }

    data object Next : LoungeQueueCommand {
        override val actionName: String = "next"
        override fun toPayloadParams(): Map<String, String> = emptyMap()
    }

    data object Previous : LoungeQueueCommand {
        override val actionName: String = "previous"
        override fun toPayloadParams(): Map<String, String> = emptyMap()
    }

    data class SetVolume(val volumePercent: Int) : LoungeQueueCommand {
        override val actionName: String = "setVolume"
        override fun toPayloadParams(): Map<String, String> = mapOf(
            "volume" to volumePercent.coerceIn(0, 100).toString(),
        )
    }

    data object GetNowPlaying : LoungeQueueCommand {
        override val actionName: String = "getNowPlaying"
        override fun toPayloadParams(): Map<String, String> = emptyMap()
    }
}

/**
 * Normalized events emitted by the Lounge bind stream.
 */
sealed interface LoungeEvent {
    data class SessionEstablished(val sid: String, val gsessionId: String?) : LoungeEvent
    data class NowPlaying(val videoId: String, val currentTimeSec: Double, val stateCode: Int) : LoungeEvent
    data class VolumeChanged(val volumePercent: Int) : LoungeEvent
    data object ScreenDisconnected : LoungeEvent
}

data class LoungeHttpRequest(
    val method: String,
    val url: String,
    val headers: Map<String, String>,
    val formBody: String = "",
)

data class LoungeHttpResponse(
    val statusCode: Int,
    val body: String,
)

fun interface LoungeHttpTransport {
    fun execute(request: LoungeHttpRequest): LoungeHttpResponse
}

class DefaultLoungeHttpTransport(
    private val connectTimeoutMs: Int = 8_000,
    private val readTimeoutMs: Int = 15_000,
) : LoungeHttpTransport {
    private val httpClient = FaserfHttpPool.client(
        connectTimeoutMs = connectTimeoutMs.toLong(),
        readTimeoutMs = readTimeoutMs.toLong(),
    )

    override fun execute(request: LoungeHttpRequest): LoungeHttpResponse {
        val contentType = request.headers.entries
            .firstOrNull { it.key.equals("Content-Type", ignoreCase = true) }?.value
            ?: "application/x-www-form-urlencoded; charset=utf-8"
        val req = Request.Builder().url(request.url).apply {
            for ((k, v) in request.headers) header(k, v)
            if (request.method.equals("POST", ignoreCase = true)) {
                post(request.formBody.toRequestBody(contentType.toMediaType()))
            } else {
                get()
            }
        }.build()
        return httpClient.newCall(req).execute().use { resp ->
            LoungeHttpResponse(statusCode = resp.code, body = resp.body?.string().orEmpty())
        }
    }
}

/**
 * Clean-room YouTube Lounge pairing-code protocol client for phone-to-TV cast queue handoff.
 */
class YouTubeLoungeClient(
    private val baseUrl: String = DEFAULT_BASE_URL,
    private val userAgent: String = "VideoBridgeCore/1.0",
    private val transport: LoungeHttpTransport = DefaultLoungeHttpTransport(),
) {
    private val normalizedBase = baseUrl.trim().trimEnd('/')

    /**
     * Exchanges a 12-digit TV pairing code for a [LoungeScreenInfo] containing screenId & loungeToken.
     */
    fun pairWithCode(pairingCode: String): LoungeScreenInfo {
        val code = LoungePairingCode.parse(pairingCode)
        val resp = executePost(
            url = "$normalizedBase/api/lounge/pairing/get_screen",
            formParams = mapOf("pairing_code" to code.digits),
        )
        if (resp.statusCode !in 200..299) {
            throw IOException("Lounge get_screen failed with HTTP ${resp.statusCode}: ${resp.body}")
        }
        return parseScreenInfoJson(resp.body)
            ?: throw IOException("Unable to parse Lounge screen info from response")
    }

    /**
     * Refreshes an expired loungeToken using a previously persisted screenId.
     */
    fun refreshLoungeToken(screenId: String): LoungeScreenInfo {
        val cleanId = screenId.trim()
        require(cleanId.isNotEmpty()) { "screenId must not be blank" }
        val resp = executePost(
            url = "$normalizedBase/api/lounge/pairing/get_lounge_token_batch",
            formParams = mapOf("screen_ids" to cleanId),
        )
        if (resp.statusCode !in 200..299) {
            throw IOException("Lounge token refresh failed with HTTP ${resp.statusCode}: ${resp.body}")
        }
        return parseScreenInfoJson(resp.body)
            ?: throw IOException("Unable to parse refreshed Lounge screen token")
    }

    /**
     * Opens a Lounge bind channel session against a paired TV screen.
     */
    fun bindSession(
        screen: LoungeScreenInfo,
        remoteClientName: String = "VideoBridge Remote",
        remoteClientId: String = UUID.randomUUID().toString(),
    ): LoungeSession {
        val query = encodeForm(
            linkedMapOf(
                "device" to "REMOTE_CONTROL",
                "id" to remoteClientId,
                "name" to remoteClientName,
                "mdx-version" to "3",
                "loungeIdToken" to screen.loungeToken,
                "VER" to "8",
                "v" to "2",
                "RID" to "1",
                "CVER" to "1",
                "ui" to "false",
            ),
        )
        val resp = executePost(
            url = "$normalizedBase/api/lounge/bc/bind?$query",
            formParams = mapOf("count" to "0"),
        )
        if (resp.statusCode !in 200..299) {
            throw IOException("Lounge bind failed with HTTP ${resp.statusCode}: ${resp.body}")
        }
        val events = parseBindEvents(resp.body)
        val established = events.filterIsInstance<LoungeEvent.SessionEstablished>().firstOrNull()
            ?: throw IOException("Lounge bind response missing session ID (SID)")
        return LoungeSession(
            screen = screen,
            remoteClientId = remoteClientId,
            remoteClientName = remoteClientName,
            sessionId = established.sid,
            gsessionId = established.gsessionId.orEmpty(),
            rid = 2,
            ofs = 0,
            aid = 1,
            state = LoungeSessionState.CONNECTED,
        )
    }

    /**
     * Dispatches a playback or queue command to the bound TV screen and returns the updated [LoungeSession].
     */
    fun sendCommand(session: LoungeSession, command: LoungeQueueCommand): LoungeSession {
        require(session.sessionId.isNotBlank()) { "LoungeSession is missing sessionId" }
        val query = encodeForm(
            linkedMapOf(
                "device" to "REMOTE_CONTROL",
                "id" to session.remoteClientId,
                "name" to session.remoteClientName,
                "mdx-version" to "3",
                "loungeIdToken" to session.screen.loungeToken,
                "VER" to "8",
                "v" to "2",
                "SID" to session.sessionId,
                "gsessionid" to session.gsessionId,
                "RID" to session.rid.toString(),
                "AID" to session.aid.toString(),
                "CVER" to "1",
            ),
        )
        val form = linkedMapOf(
            "count" to "1",
            "ofs" to session.ofs.toString(),
            "req0__sc" to command.actionName,
        )
        for ((k, v) in command.toPayloadParams()) {
            form["req0_$k"] = v
        }

        val resp = executePost(
            url = "$normalizedBase/api/lounge/bc/bind?$query",
            formParams = form,
        )
        if (resp.statusCode !in 200..299) {
            throw IOException("Lounge command '${command.actionName}' failed with HTTP ${resp.statusCode}")
        }
        return session.copy(
            rid = session.rid + 1,
            ofs = session.ofs + 1,
        )
    }

    private fun executePost(url: String, formParams: Map<String, String>): LoungeHttpResponse {
        val request = LoungeHttpRequest(
            method = "POST",
            url = url,
            headers = mapOf(
                "User-Agent" to userAgent,
                "Content-Type" to "application/x-www-form-urlencoded; charset=UTF-8",
                "Origin" to normalizedBase,
                "Referer" to "$normalizedBase/",
            ),
            formBody = encodeForm(formParams),
        )
        return transport.execute(request)
    }

    companion object {
        const val DEFAULT_BASE_URL = "https://www.youtube.com"

        private val SCREEN_ID_REGEX = Regex("""\"screenId\"\s*:\s*\"([^\"]+)\"""")
        private val LOUNGE_TOKEN_REGEX = Regex("""\"loungeToken\"\s*:\s*\"([^\"]+)\"""")
        private val NAME_REGEX = Regex("""\"name\"\s*:\s*\"((?:[^\"\\]|\\.)*)\"""")
        private val CLIENT_NAME_REGEX = Regex("""\"clientName\"\s*:\s*\"([^\"]+)\"""")
        private val EXPIRATION_REGEX = Regex("""\"expiration\"\s*:\s*(\d+)""")
        private val SID_EVENT_REGEX = Regex("""\[\s*\"c\"\s*,\s*\"([^\"]+)\"""")
        private val GSESSION_EVENT_REGEX = Regex("""\[\s*\"S\"\s*,\s*\"([^\"]+)\"""")
        private val NOW_PLAYING_REGEX = Regex(
            """\[\s*\"nowPlaying\"\s*,\s*\{([^}]*)\}\s*\]""",
        )
        private val VOLUME_EVENT_REGEX = Regex(
            """\[\s*\"onVolumeChanged\"\s*,\s*\{[^}]*\"volume\"\s*:\s*\"?(\d+)\"?""",
        )
        private val VIDEO_ID_FIELD_REGEX = Regex("""\"videoId\"\s*:\s*\"([^\"]+)\"""")
        private val CURRENT_TIME_FIELD_REGEX = Regex("""\"currentTime\"\s*:\s*\"?([0-9]+(?:\.[0-9]+)?)\"?""")
        private val STATE_FIELD_REGEX = Regex("""\"state\"\s*:\s*\"?(-?\d+)\"?""")

        fun parseScreenInfoJson(json: String): LoungeScreenInfo? {
            val screenId = SCREEN_ID_REGEX.find(json)?.groupValues?.get(1)?.trim() ?: return null
            val token = LOUNGE_TOKEN_REGEX.find(json)?.groupValues?.get(1)?.trim() ?: return null
            val name = NAME_REGEX.find(json)?.groupValues?.get(1)?.replace("\\\"", "\"")?.trim()
                ?.ifEmpty { "YouTube on TV" } ?: "YouTube on TV"
            val clientName = CLIENT_NAME_REGEX.find(json)?.groupValues?.get(1)?.trim() ?: "TVHTML5"
            val expiration = EXPIRATION_REGEX.find(json)?.groupValues?.get(1)?.toLongOrNull()
            return LoungeScreenInfo(
                screenId = screenId,
                loungeToken = token,
                name = name,
                clientName = clientName,
                expirationMs = expiration,
            )
        }

        fun parseBindEvents(rawStream: String): List<LoungeEvent> {
            val events = mutableListOf<LoungeEvent>()
            val sid = SID_EVENT_REGEX.find(rawStream)?.groupValues?.get(1)
            val gsession = GSESSION_EVENT_REGEX.find(rawStream)?.groupValues?.get(1)
            if (sid != null) {
                events += LoungeEvent.SessionEstablished(sid = sid, gsessionId = gsession)
            }
            for (match in NOW_PLAYING_REGEX.findAll(rawStream)) {
                val obj = match.groupValues[1]
                val videoId = VIDEO_ID_FIELD_REGEX.find(obj)?.groupValues?.get(1).orEmpty()
                val timeSec = CURRENT_TIME_FIELD_REGEX.find(obj)?.groupValues?.get(1)?.toDoubleOrNull() ?: 0.0
                val stateCode = STATE_FIELD_REGEX.find(obj)?.groupValues?.get(1)?.toIntOrNull() ?: 0
                if (videoId.isNotEmpty()) {
                    events += LoungeEvent.NowPlaying(videoId = videoId, currentTimeSec = timeSec, stateCode = stateCode)
                }
            }
            for (match in VOLUME_EVENT_REGEX.findAll(rawStream)) {
                val vol = match.groupValues[1].toIntOrNull() ?: continue
                events += LoungeEvent.VolumeChanged(volumePercent = vol.coerceIn(0, 100))
            }
            if (rawStream.contains("\"loungeScreenDisconnected\"")) {
                events += LoungeEvent.ScreenDisconnected
            }
            return events
        }

        internal fun encodeForm(params: Map<String, String>): String =
            params.entries.joinToString("&") { (k, v) ->
                "${URLEncoder.encode(k, StandardCharsets.UTF_8.name())}=${URLEncoder.encode(v, StandardCharsets.UTF_8.name())}"
            }
    }
}
