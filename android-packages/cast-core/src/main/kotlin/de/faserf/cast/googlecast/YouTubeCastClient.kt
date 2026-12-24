package de.faserf.cast.googlecast

import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/** Structured result from [YouTubeCastClient.castVideo] enabling server proxy fallback on failure. */
data class YouTubeCastResult(
    val ok: Boolean,
    val message: String,
    val screenId: String? = null,
    val errorCode: String? = null,
    val shouldFallbackToProxy: Boolean = !ok,
)

/** Lounge session credentials parsed from `bc/bind`. */
data class YouTubeLoungeSession(
    val sid: String,
    val gsessionId: String,
)

/**
 * Pure Kotlin JVM YouTube Cast (`233637DE`) client using the `urn:x-cast:com.google.youtube.mdx`
 * namespace to query `getMdxSessionStatus`, bind the YouTube Lounge API, and dispatch `setPlaylist`.
 */
class YouTubeCastClient(
    private val httpClient: OkHttpClient = defaultHttpClient(),
    private val loungeBaseUrl: String = DEFAULT_LOUNGE_BASE_URL,
    private val sessionFactory: (String, Int) -> GoogleCastSession = { host, port -> GoogleCastSession(host, port) },
) {
    fun castVideo(
        host: String,
        port: Int = GoogleCastTxtParser.DEFAULT_CAST_PORT,
        videoId: String,
        startMs: Long = 0L,
        timeoutMs: Int = 10_000,
    ): YouTubeCastResult {
        val cleanVideoId = videoId.trim()
        if (host.isBlank() || cleanVideoId.isEmpty()) {
            return YouTubeCastResult(false, "Missing Cast host or YouTube videoId", errorCode = "INVALID_ARGS")
        }
        return runCatching {
            sessionFactory(host, port).use { session ->
                val connected = session.connect()
                if (!connected.ok) {
                    return@runCatching YouTubeCastResult(false, connected.message, errorCode = "CONNECT_FAILED")
                }
                val launched = session.launchApp(
                    appId = GoogleCastCodec.YOUTUBE_APP_ID,
                    customNamespace = GoogleCastCodec.NS_YOUTUBE_MDX,
                    timeoutMs = timeoutMs,
                )
                if (!launched.ok) {
                    return@runCatching YouTubeCastResult(false, launched.message, errorCode = "LAUNCH_FAILED")
                }
                val queryRes = session.sendCustomMessage(
                    GoogleCastCodec.NS_YOUTUBE_MDX,
                    buildMdxStatusRequest(),
                )
                if (!queryRes.ok) {
                    return@runCatching YouTubeCastResult(false, queryRes.message, errorCode = "MDX_SEND_FAILED")
                }

                val screenId = awaitMdxScreenId(session, timeoutMs)
                    ?: return@runCatching YouTubeCastResult(
                        ok = false,
                        message = "YouTube Cast receiver did not report mdxSessionStatus screenId",
                        errorCode = "NO_SCREEN_ID",
                    )

                val loungeToken = fetchLoungeToken(screenId)
                    ?: return@runCatching YouTubeCastResult(
                        ok = false,
                        message = "Failed to acquire YouTube Lounge token",
                        screenId = screenId,
                        errorCode = "LOUNGE_TOKEN_FAILED",
                    )

                val loungeSession = bindLoungeSession(loungeToken)
                    ?: return@runCatching YouTubeCastResult(
                        ok = false,
                        message = "Failed to bind YouTube Lounge session",
                        screenId = screenId,
                        errorCode = "LOUNGE_BIND_FAILED",
                    )

                val dispatched = dispatchSetPlaylist(loungeToken, loungeSession, cleanVideoId, startMs)
                if (!dispatched) {
                    return@runCatching YouTubeCastResult(
                        ok = false,
                        message = "YouTube Lounge setPlaylist failed",
                        screenId = screenId,
                        errorCode = "SET_PLAYLIST_FAILED",
                    )
                }

                YouTubeCastResult(
                    ok = true,
                    message = "Casting YouTube video $cleanVideoId",
                    screenId = screenId,
                    shouldFallbackToProxy = false,
                )
            }
        }.getOrElse { err ->
            YouTubeCastResult(false, err.message ?: "YouTube Cast failed", errorCode = "IO_ERROR")
        }
    }

    private fun awaitMdxScreenId(session: GoogleCastSession, timeoutMs: Int): String? {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val frame = session.readNextFrame()
            if (frame.namespace != GoogleCastCodec.NS_YOUTUBE_MDX) continue
            parseMdxScreenId(frame.payloadUtf8)?.let { return it }
        }
        return null
    }

    private fun fetchLoungeToken(screenId: String): String? {
        val tokenUrl = "${loungeBaseUrl.trimEnd('/')}/pairing/get_lounge_token_batch"
        val body = FormBody.Builder().add("screen_ids", screenId).build()
        val request = Request.Builder().url(tokenUrl).post(body).build()
        return runCatching {
            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@use null
                parseLoungeTokenResponse(response.body?.string().orEmpty())
            }
        }.getOrNull()
    }

    private fun bindLoungeSession(loungeToken: String): YouTubeLoungeSession? {
        val bindUrl = "${loungeBaseUrl.trimEnd('/')}/bc/bind" +
            "?device=REMOTE_CONTROL&id=faserf-cast&name=FaserF+Cast&mdx-version=3&VER=8&loungeIdToken=$loungeToken&RID=0&CVER=1"
        val request = Request.Builder().url(bindUrl).post(FormBody.Builder().build()).build()
        return runCatching {
            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@use null
                parseLoungeBindResponse(response.body?.string().orEmpty())
            }
        }.getOrNull()
    }

    private fun dispatchSetPlaylist(
        loungeToken: String,
        loungeSession: YouTubeLoungeSession,
        videoId: String,
        startMs: Long,
    ): Boolean {
        val postUrl = "${loungeBaseUrl.trimEnd('/')}/bc/bind" +
            "?device=REMOTE_CONTROL&id=faserf-cast&name=FaserF+Cast&mdx-version=3&VER=8" +
            "&loungeIdToken=$loungeToken&SID=${loungeSession.sid}&gsessionid=${loungeSession.gsessionId}" +
            "&RID=1&AID=0&CI=0&TYPE=xmlhttp"
        val form = FormBody.Builder().apply {
            buildSetPlaylistParams(videoId, startMs).forEach { (k, v) -> add(k, v) }
        }.build()
        val request = Request.Builder().url(postUrl).post(form).build()
        return runCatching {
            httpClient.newCall(request).execute().use { response -> response.isSuccessful }
        }.getOrDefault(false)
    }

    companion object {
        const val DEFAULT_LOUNGE_BASE_URL = "https://www.youtube.com/api/lounge"
        const val LOUNGE_BIND_URL = "https://www.youtube.com/api/lounge/bc/bind"

        private val SID_REGEX = Regex("""\["c","([^"]+)"""")
        private val GSESSION_REGEX = Regex("""\["S","([^"]+)"""")

        fun buildMdxStatusRequest(): JSONObject = JSONObject().put("type", "getMdxSessionStatus")

        fun parseMdxScreenId(payloadUtf8: String): String? = runCatching {
            val json = JSONObject(payloadUtf8)
            if (json.optString("type") != "mdxSessionStatus") return@runCatching null
            json.optJSONObject("data")?.optString("screenId")?.takeIf { it.isNotBlank() }
        }.getOrNull()

        fun parseLoungeTokenResponse(body: String): String? = runCatching {
            val json = JSONObject(body)
            json.optJSONArray("screens")?.optJSONObject(0)?.optString("loungeToken")?.takeIf { it.isNotBlank() }
        }.getOrNull()

        fun parseLoungeBindResponse(body: String): YouTubeLoungeSession? {
            val sid = SID_REGEX.find(body)?.groupValues?.getOrNull(1)?.takeIf { it.isNotBlank() } ?: return null
            val gsessionId = GSESSION_REGEX.find(body)?.groupValues?.getOrNull(1)?.takeIf { it.isNotBlank() } ?: return null
            return YouTubeLoungeSession(sid = sid, gsessionId = gsessionId)
        }

        fun buildSetPlaylistParams(videoId: String, startMs: Long = 0L): Map<String, String> = linkedMapOf(
            "count" to "1",
            "ofs" to "0",
            "req0__sc" to "setPlaylist",
            "req0_videoId" to videoId.trim(),
            "req0_currentIndex" to "0",
            "req0_currentTime" to formatStartSeconds(startMs),
        )

        private fun formatStartSeconds(startMs: Long): String {
            val seconds = startMs.coerceAtLeast(0L) / 1000.0
            return if (seconds == seconds.toLong().toDouble()) seconds.toLong().toString() else seconds.toString()
        }

        private fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .build()
    }
}
