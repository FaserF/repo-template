// SPDX-License-Identifier: MIT
package de.faserf.pwaengine

import android.content.Context
import android.net.http.HttpEngine
import android.net.http.HttpException
import android.net.http.UploadDataProvider
import android.net.http.UploadDataSink
import android.net.http.UrlRequest
import android.net.http.UrlResponseInfo
import android.os.Build
import android.util.Log
import android.webkit.CookieManager
import android.webkit.WebView
import androidx.annotation.RequiresApi
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.nio.ByteBuffer
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Relays same-origin Spotify account POST requests (`/login/code/send`, `/login/code/verify`,
 * `/login/password`, `/api/login`, `/v2/api/login`) from an embedded sign-in [WebView] through
 * Android 14+'s platform [HttpEngine] (Chromium Cronet) or [HttpURLConnection] on older Android.
 *
 * Syncs `Set-Cookie` headers directly back into the active [CookieManager] before replying to JS,
 * avoiding Spotify rejecting email-code and password POST requests sent directly by WebView fetch.
 */
class SpotifyLoginTransport(
    private val view: WebView,
    private val cookieJar: () -> CookieManager = { CookieManager.getInstance() },
) {
    fun install() {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER) ||
            !WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)
        ) {
            return
        }
        runCatching {
            WebViewCompat.addWebMessageListener(view, BRIDGE_NAME, setOf(ORIGIN)) { _, message, origin, isMainFrame, _ ->
                if (isMainFrame && origin.toString() == ORIGIN) {
                    message.data?.let(::handleBridgeMessage)
                }
            }
            WebViewCompat.addDocumentStartJavaScript(view, FETCH_RELAY_SCRIPT, setOf(ORIGIN))
        }.onFailure { err ->
            Log.w(TAG, "Could not install SpotifyLoginTransport: ${err.message}")
        }
    }

    private fun handleBridgeMessage(raw: String) {
        val payload = runCatching { JSONObject(raw) }.getOrNull() ?: return
        val url = payload.optString("url")
        val method = payload.optString("method")
        val body = payload.optString("body")
        if (!isAllowedRequest(method, url) || body.length > MAX_BODY_BYTES) return

        val id = payload.optInt("id", -1)
        val doc = payload.optString("doc")
        val givenHeaders = payload.optJSONObject("headers") ?: JSONObject()
        val headers = linkedMapOf<String, String>()
        headers["User-Agent"] = view.settings.userAgentString.orEmpty()
        headers["Origin"] = ORIGIN
        headers["Referer"] = view.url?.takeIf { it.startsWith("$ORIGIN/") } ?: "$ORIGIN/"

        var contentType = "application/json"
        for (key in givenHeaders.keys()) {
            val lower = key.lowercase()
            if (lower in STRIPPED_HEADERS) continue
            val value = givenHeaders.optString(key)
            if (value.isNotEmpty()) {
                if (lower == "content-type") contentType = value
                headers[key] = value
            }
        }
        headers["Content-Type"] = contentType
        headers["Sec-Fetch-Site"] = "same-origin"
        headers["Sec-Fetch-Mode"] = "cors"
        headers["Sec-Fetch-Dest"] = "empty"
        headers["sec-ch-ua-mobile"] = "?1"
        headers["sec-ch-ua-platform"] = "\"Android\""
        payload.optString("brands").takeIf { it.isNotEmpty() }?.let { headers["sec-ch-ua"] = it }
        runCatching { cookieJar().getCookie(url) }.getOrNull()?.takeIf { it.isNotEmpty() }?.let {
            headers["Cookie"] = it
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            PlatformHttpEngineRelay.fetch(
                context = view.context.applicationContext,
                url = url,
                method = method,
                headers = headers,
                body = body,
            ) { code, respHeaders, text ->
                val setCookies = respHeaders
                    .filter { it.first.equals("set-cookie", ignoreCase = true) }
                    .map { it.second }
                val respContentType = respHeaders
                    .firstOrNull { it.first.equals("content-type", ignoreCase = true) }
                    ?.second
                    ?: "application/json"
                complete(id, doc, code, respContentType, text, setCookies)
            }
            return
        }

        fallbackExecutor.execute {
            runCatching {
                val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                    requestMethod = method.uppercase()
                    instanceFollowRedirects = false
                    connectTimeout = 10_000
                    readTimeout = 20_000
                    doOutput = true
                    headers.forEach { (k, v) -> setRequestProperty(k, v) }
                }
                try {
                    conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                    val status = conn.responseCode
                    val stream = if (status in 200..399) conn.inputStream else conn.errorStream
                    val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                    val setCookies = conn.headerFields.entries
                        .filter { it.key.equals("set-cookie", ignoreCase = true) }
                        .flatMap { it.value.orEmpty() }
                    val respContentType = conn.getHeaderField("Content-Type") ?: "application/json"
                    complete(id, doc, status, respContentType, text, setCookies)
                } finally {
                    conn.disconnect()
                }
            }.onFailure { err ->
                Log.w(TAG, "Fallback login relay failed: ${err.message}")
                complete(id, doc, 0, "application/json", "", emptyList())
            }
        }
    }

    private fun complete(
        id: Int,
        doc: String,
        status: Int,
        contentType: String,
        body: String,
        setCookies: List<String>,
    ) {
        view.post {
            val jar = cookieJar()
            setCookies.forEach { runCatching { jar.setCookie(ORIGIN, it) } }
            runCatching { jar.flush() }
            Log.d(TAG, "Relayed Spotify login POST -> HTTP $status (cookies=${setCookies.size})")
            val reply = JSONObject()
                .put("id", id)
                .put("doc", doc)
                .put("status", status)
                .put("contentType", contentType)
                .put("body", body)
            runCatching {
                view.evaluateJavascript(
                    "window.__faserfLoginReply && window.__faserfLoginReply($reply)",
                    null,
                )
            }
        }
    }

    companion object {
        private const val TAG = "SpotifyLoginTransport"
        private const val ORIGIN = "https://accounts.spotify.com"
        private const val BRIDGE_NAME = "FaserfLoginNet"
        private const val MAX_BODY_BYTES = 65_536
        private val fallbackExecutor = Executors.newSingleThreadExecutor { r ->
            Thread(r, "faserf-login-http").apply { isDaemon = true }
        }

        private val STRIPPED_HEADERS = setOf(
            "cookie",
            "host",
            "content-length",
            "x-requested-with",
            "user-agent",
            "origin",
            "referer",
        )

        private val ALLOWED_PATHS = setOf(
            "/login/code/send",
            "/login/code/verify",
            "/login/password",
            "/api/login",
            "/v2/api/login",
        )

        /** Returns true strictly for supported same-origin POST endpoints on `accounts.spotify.com`. */
        fun isAllowedRequest(method: String, url: String): Boolean = runCatching {
            val uri = URI(url)
            method.equals("POST", ignoreCase = true) &&
                uri.scheme == "https" &&
                uri.host == "accounts.spotify.com" &&
                (uri.port == -1 || uri.port == 443) &&
                uri.userInfo == null &&
                uri.path in ALLOWED_PATHS
        }.getOrDefault(false)

        private val FETCH_RELAY_SCRIPT = """
            (() => {
              if (window !== window.top || window.__faserfLoginReply || !window.$BRIDGE_NAME) return;
              const allowed = new Set([
                '/login/code/send',
                '/login/code/verify',
                '/login/password',
                '/api/login',
                '/v2/api/login'
              ]);
              const original = window.fetch.bind(window);
              const pending = new Map();
              const doc = Math.random().toString(36).slice(2);
              let seq = 0;
              window.__faserfLoginReply = r => {
                if (!r || r.doc !== doc) return;
                const p = pending.get(r.id);
                if (!p) return;
                clearTimeout(p.timer);
                pending.delete(r.id);
                if (!r.status) {
                  p.reject(new TypeError('Login network request failed'));
                } else {
                  p.resolve(new Response(r.body, {
                    status: r.status,
                    headers: { 'content-type': r.contentType || 'application/json' }
                  }));
                }
              };
              window.fetch = async (input, init) => {
                const req = new Request(input, init);
                const u = new URL(req.url, location.href);
                if (u.origin !== '$ORIGIN' || req.method.toUpperCase() !== 'POST' || !allowed.has(u.pathname)) {
                  return original(input, init);
                }
                const body = await req.clone().text();
                if (body.length > $MAX_BODY_BYTES) {
                  throw new TypeError('Login request too large');
                }
                return new Promise((resolve, reject) => {
                  const id = ++seq;
                  const timer = setTimeout(() => {
                    pending.delete(id);
                    reject(new TypeError('Login request timed out'));
                  }, 28000);
                  pending.set(id, { resolve, reject, timer });
                  const brands = (navigator.userAgentData && navigator.userAgentData.brands
                    ? navigator.userAgentData.brands
                    : []).map(b => '"' + b.brand + '";v="' + b.version + '"').join(', ');
                  window.$BRIDGE_NAME.postMessage(JSON.stringify({
                    id,
                    doc,
                    url: req.url,
                    method: req.method,
                    headers: Object.fromEntries(req.headers),
                    brands,
                    body
                  }));
                });
              };
            })();
        """.trimIndent()
    }
}

@RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
private class ByteArrayUploadProvider(private val bytes: ByteArray) : UploadDataProvider() {
    private var offset = 0

    override fun getLength(): Long = bytes.size.toLong()

    override fun read(uploadDataSink: UploadDataSink, byteBuffer: ByteBuffer) {
        val count = minOf(byteBuffer.remaining(), bytes.size - offset)
        byteBuffer.put(bytes, offset, count)
        offset += count
        uploadDataSink.onReadSucceeded(false)
    }

    override fun rewind(uploadDataSink: UploadDataSink) {
        offset = 0
        uploadDataSink.onRewindSucceeded()
    }
}

@RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
private object PlatformHttpEngineRelay {
    @Volatile
    private var engine: HttpEngine? = null
    private val executor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "faserf-login-httpengine").apply { isDaemon = true }
    }

    private fun getEngine(context: Context): HttpEngine =
        engine ?: synchronized(this) {
            engine ?: HttpEngine.Builder(context)
                .setEnableBrotli(true)
                .build()
                .also { engine = it }
        }

    fun fetch(
        context: Context,
        url: String,
        method: String,
        headers: Map<String, String>,
        body: String,
        onComplete: (status: Int, headers: List<Pair<String, String>>, text: String) -> Unit,
    ) {
        val output = ByteArrayOutputStream()
        val done = AtomicBoolean(false)
        fun finishOnce(status: Int, headers: List<Pair<String, String>>, text: String) {
            if (done.compareAndSet(false, true)) onComplete(status, headers, text)
        }
        val callback = object : UrlRequest.Callback {
            override fun onRedirectReceived(request: UrlRequest, info: UrlResponseInfo, newLocationUrl: String) {
                val respHeaders = info.headers.asList.map { it.key to it.value }
                finishOnce(info.httpStatusCode, respHeaders, "")
                runCatching { request.cancel() }
            }

            override fun onResponseStarted(request: UrlRequest, info: UrlResponseInfo) {
                request.read(ByteBuffer.allocateDirect(32 * 1024))
            }

            override fun onReadCompleted(request: UrlRequest, info: UrlResponseInfo, byteBuffer: ByteBuffer) {
                byteBuffer.flip()
                val chunk = ByteArray(byteBuffer.remaining())
                byteBuffer.get(chunk)
                output.write(chunk)
                byteBuffer.clear()
                request.read(byteBuffer)
            }

            override fun onSucceeded(request: UrlRequest, info: UrlResponseInfo) {
                val respHeaders = info.headers.asList.map { it.key to it.value }
                finishOnce(info.httpStatusCode, respHeaders, output.toString(Charsets.UTF_8.name()))
            }

            override fun onFailed(request: UrlRequest, info: UrlResponseInfo?, error: HttpException) {
                finishOnce(0, emptyList(), "")
            }

            override fun onCanceled(request: UrlRequest, info: UrlResponseInfo?) {
                finishOnce(0, emptyList(), "")
            }
        }

        runCatching {
            val builder = getEngine(context)
                .newUrlRequestBuilder(url, executor, callback)
                .setHttpMethod(method)
            headers.forEach { (name, value) ->
                if (!name.equals("Accept-Encoding", ignoreCase = true)) {
                    builder.addHeader(name, value)
                }
            }
            builder.setUploadDataProvider(ByteArrayUploadProvider(body.toByteArray(Charsets.UTF_8)), executor)
            builder.build().start()
        }.onFailure {
            onComplete(0, emptyList(), "")
        }
    }
}
