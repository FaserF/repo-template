// SPDX-License-Identifier: MIT
package de.faserf.pwaengine

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import android.net.http.SslError
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.util.Log
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import de.faserf.pwaengine.PwaAuthBrowserHelper.LoginLoadState
import de.faserf.pwaengine.PwaAuthBrowserHelper.NavigationAction

private const val AUTH_DIALOG_TAG = "PwaAuthWebViewDialog"

/**
 * Reusable hardened Compose WebView sign-in dialog shared across Spotify, YouTube Music,
 * YouTube, VideoHub, and Shorts:
 * - Isolated `ProfileStore` profile (`MULTI_PROFILE`) with domain-only fallback cleanup.
 * - Dynamic Chrome UA + GREASE `UserAgentMetadata` + stripped `X-Requested-With` + WebAuthn.
 * - Optional [SpotifyLoginTransport] (`HttpEngine` / `HttpURLConnection` POST relay).
 * - Blank-page paint probing, DNS auto-retry, error/retry UI, `onRenderProcessGone` guard,
 *   `intent://` fallback handling, popup overlay WebView, `BackHandler`, and Passkey Custom Tab.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun PwaAuthWebViewDialog(
    title: String,
    loginUrl: String,
    profileName: String,
    wipeDomains: List<String>,
    saveLabel: String,
    loadingLabel: String,
    readyHint: String,
    noSessionError: String,
    german: Boolean = false,
    enableSpotifyTransport: Boolean = false,
    blockTrackers: Boolean = false,
    isTargetUrl: (String) -> Boolean = { false },
    onAttemptCapture: (CookieManager, WebView?, forceFeedback: Boolean) -> Boolean,
    onAttemptCaptureAsync: ((CookieManager, WebView?, forceFeedback: Boolean, finish: (Boolean) -> Unit) -> Unit)? = null,
    onDismiss: () -> Unit,
) {
    val ctx = LocalContext.current
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    var cleanedUp by remember { mutableStateOf(false) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var popupRef by remember { mutableStateOf<WebView?>(null) }
    var profileCookies by remember { mutableStateOf<CookieManager?>(null) }
    var loadState by remember { mutableStateOf(LoginLoadState.LOADING) }
    var errorDetail by remember { mutableStateOf("") }
    var statusText by remember(loadingLabel) { mutableStateOf(loadingLabel) }
    var statusError by remember { mutableStateOf(false) }
    var dnsRetries by remember { mutableStateOf(0) }
    var blankProbes by remember { mutableStateOf(0) }
    var blankReloaded by remember { mutableStateOf(false) }
    var mainFrameFailed by remember { mutableStateOf(false) }

    fun activeCookies(): CookieManager =
        profileCookies ?: PwaAuthBrowserHelper.cookieManagerFor(webViewRef, profileName)

    fun closePopup() {
        val p = popupRef ?: return
        popupRef = null
        (p.parent as? ViewGroup)?.removeView(p)
        runCatching { p.stopLoading(); p.destroy() }
    }

    fun cleanupOnce(targetView: WebView? = webViewRef) {
        if (cleanedUp) return
        cleanedUp = true
        mainHandler.removeCallbacksAndMessages(null)
        closePopup()
        PwaAuthBrowserHelper.wipeAuthProfile(targetView, profileName, wipeDomains)
    }

    fun triggerCapture(forceFeedback: Boolean) {
        if (cleanedUp) return
        val finish: (Boolean) -> Unit = { captured ->
            if (captured) {
                cleanupOnce(webViewRef)
            } else if (forceFeedback && !cleanedUp) {
                statusError = true
                statusText = noSessionError
            }
        }
        if (onAttemptCaptureAsync != null) {
            onAttemptCaptureAsync(activeCookies(), webViewRef, forceFeedback, finish)
        } else {
            finish(onAttemptCapture(activeCookies(), webViewRef, forceFeedback))
        }
    }

    fun showError(message: String) {
        mainHandler.removeCallbacksAndMessages(null)
        loadState = LoginLoadState.FAILED
        errorDetail = message
        statusError = true
        statusText = message
    }

    fun reloadLogin() {
        val wv = webViewRef ?: return
        closePopup()
        mainHandler.removeCallbacksAndMessages(null)
        dnsRetries = 0
        blankProbes = 0
        blankReloaded = false
        mainFrameFailed = false
        errorDetail = ""
        statusError = false
        loadState = LoginLoadState.LOADING
        statusText = loadingLabel
        wv.loadUrl(loginUrl)
    }

    fun schedulePaintProbe(view: WebView, delayMs: Long) {
        mainHandler.postDelayed({
            if (cleanedUp || loadState != LoginLoadState.LOADING || mainFrameFailed) return@postDelayed
            view.evaluateJavascript(LoginLoadState.PAINT_JS) { answer ->
                if (cleanedUp || loadState != LoginLoadState.LOADING) return@evaluateJavascript
                if (LoginLoadState.isPainted(answer)) {
                    loadState = LoginLoadState.SHOWN
                    statusError = false
                    statusText = readyHint
                    return@evaluateJavascript
                }
                blankProbes += 1
                when (LoginLoadState.blankAction(blankProbes, blankReloaded)) {
                    LoginLoadState.BlankAction.WAIT -> schedulePaintProbe(view, LoginLoadState.PROBE_EVERY_MS)
                    LoginLoadState.BlankAction.RELOAD -> {
                        blankReloaded = true
                        view.reload()
                        schedulePaintProbe(view, LoginLoadState.PROBE_EVERY_MS)
                    }
                    LoginLoadState.BlankAction.FAIL -> showError(
                        if (german) "Anmeldeseite blieb leer. Prüfe Netzwerk/DNS oder öffne sie im Browser."
                        else "Sign-in page stayed blank. Check network/DNS or open it in Browser.",
                    )
                }
            }
        }, delayMs)
    }

    fun handleNav(view: WebView?, request: WebResourceRequest?): Boolean =
        when (val action = PwaAuthBrowserHelper.resolveNavigationAction(request?.url)) {
            NavigationAction.Allow -> false
            is NavigationAction.LoadFallback -> {
                view?.loadUrl(action.url)
                true
            }
            NavigationAction.Block -> true
        }

    DisposableEffect(Unit) { onDispose { mainHandler.removeCallbacksAndMessages(null) } }

    Dialog(
        onDismissRequest = { cleanupOnce(webViewRef); onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        BackHandler {
            val p = popupRef
            val wv = webViewRef
            when {
                p != null && p.canGoBack() -> p.goBack()
                p != null -> closePopup()
                wv != null && wv.canGoBack() -> wv.goBack()
                else -> { cleanupOnce(wv); onDismiss() }
            }
        }
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(modifier = Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding()) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    IconButton(onClick = { cleanupOnce(webViewRef); onDismiss() }) {
                        Icon(Icons.Rounded.Close, contentDescription = if (german) "Schließen" else "Close")
                    }
                    Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    IconButton(onClick = { PasskeyAuthTabLauncher.launch(ctx, loginUrl) }) {
                        Icon(
                            Icons.Rounded.Key,
                            contentDescription = if (german) "Im Browser / Passkey öffnen" else "Open in browser / Passkey",
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                    IconButton(onClick = ::reloadLogin) {
                        Icon(Icons.Rounded.Refresh, contentDescription = if (german) "Neu laden" else "Reload")
                    }
                    Button(onClick = { triggerCapture(forceFeedback = true) }) { Text(saveLabel) }
                }
                if (loadState == LoginLoadState.LOADING) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                Text(
                    text = statusText,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (statusError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            if (statusError) MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f)
                            else MaterialTheme.colorScheme.surfaceContainerHigh,
                        )
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                )
                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    AndroidView(
                        modifier = Modifier.fillMaxSize(),
                        factory = { viewCtx ->
                            val container = FrameLayout(viewCtx)
                            val mainView = WebView(viewCtx).also { webViewRef = it }.apply {
                                setBackgroundColor(AndroidColor.rgb(18, 18, 18))
                                val cm = PwaAuthBrowserHelper.configureForAuth(
                                    view = this,
                                    uaProfile = PwaUserAgentProfile.MOBILE_CLEAN,
                                    profileName = profileName,
                                    enablePopups = true,
                                )
                                profileCookies = cm
                                if (enableSpotifyTransport) SpotifyLoginTransport(this) { cm }.install()
                                webChromeClient = object : WebChromeClient() {
                                    override fun onConsoleMessage(message: ConsoleMessage): Boolean {
                                        if (message.messageLevel() == ConsoleMessage.MessageLevel.ERROR) {
                                            Log.w(AUTH_DIALOG_TAG, "[$profileName] console error: ${message.message()} (${message.lineNumber()})")
                                        }
                                        return true
                                    }

                                    override fun onPermissionRequest(request: PermissionRequest?) {
                                        if (request != null) PwaPrivacyAndAuthGuard.handlePermissionRequest(request)
                                    }

                                    override fun onCreateWindow(view: WebView?, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message?): Boolean {
                                        val parent = view ?: return false
                                        val transport = resultMsg?.obj as? WebView.WebViewTransport ?: return false
                                        closePopup()
                                        val popup = WebView(parent.context).apply {
                                            setBackgroundColor(AndroidColor.rgb(18, 18, 18))
                                            PwaAuthBrowserHelper.configureForAuth(this, PwaUserAgentProfile.MOBILE_CLEAN, profileName, enablePopups = false)
                                            webChromeClient = object : WebChromeClient() {
                                                override fun onConsoleMessage(message: ConsoleMessage): Boolean {
                                                    if (message.messageLevel() == ConsoleMessage.MessageLevel.ERROR) {
                                                        Log.w(AUTH_DIALOG_TAG, "[$profileName:popup] console error: ${message.message()}")
                                                    }
                                                    return true
                                                }

                                                override fun onCloseWindow(window: WebView?) = closePopup()
                                            }
                                            webViewClient = object : WebViewClient() {
                                                override fun shouldOverrideUrlLoading(p: WebView?, req: WebResourceRequest?): Boolean = handleNav(p, req)

                                                override fun onPageFinished(p: WebView?, url: String?) {
                                                    if (isTargetUrl(url.orEmpty())) {
                                                        closePopup()
                                                        triggerCapture(forceFeedback = false)
                                                    }
                                                }

                                                override fun onReceivedError(p: WebView?, req: WebResourceRequest?, err: WebResourceError?) {
                                                    if (req?.isForMainFrame == true) {
                                                        Log.w(AUTH_DIALOG_TAG, "[$profileName:popup] error ${err?.errorCode}: ${err?.description}")
                                                    }
                                                }

                                                override fun onRenderProcessGone(p: WebView?, d: RenderProcessGoneDetail?): Boolean {
                                                    closePopup()
                                                    return true
                                                }
                                            }
                                        }
                                        popupRef = popup
                                        container.addView(popup, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                                        transport.webView = popup
                                        resultMsg.sendToTarget()
                                        return true
                                    }

                                    override fun onCloseWindow(window: WebView?) = closePopup()
                                }
                                webViewClient = object : WebViewClient() {
                                    override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? =
                                        if (blockTrackers && PwaPrivacyAndAuthGuard.isBlockedUri(request?.url)) {
                                            PwaPrivacyAndAuthGuard.emptyBlockedResponse()
                                        } else {
                                            null
                                        }

                                    override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean = handleNav(view, request)

                                    override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                                        super.onPageStarted(view, url, favicon)
                                        mainFrameFailed = false
                                    }

                                    override fun onPageFinished(view: WebView?, url: String?) {
                                        super.onPageFinished(view, url)
                                        if (mainFrameFailed) return
                                        dnsRetries = 0
                                        if (isTargetUrl(url.orEmpty())) triggerCapture(forceFeedback = false)
                                        if (loadState == LoginLoadState.LOADING && view != null) {
                                            schedulePaintProbe(view, LoginLoadState.FIRST_PROBE_MS)
                                        }
                                    }

                                    override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                                        super.doUpdateVisitedHistory(view, url, isReload)
                                        if (isTargetUrl(url.orEmpty())) triggerCapture(forceFeedback = false)
                                    }

                                    override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
                                        if (request?.isForMainFrame != true) return
                                        val code = error?.errorCode ?: 0
                                        val desc = error?.description?.toString().orEmpty()
                                        if ("ERR_ABORTED" in desc) return
                                        mainFrameFailed = true
                                        Log.w(AUTH_DIALOG_TAG, "[$profileName] main-frame error $code: $desc")
                                        if (code == PwaAuthBrowserHelper.ERROR_HOST_LOOKUP && dnsRetries < PwaAuthBrowserHelper.DNS_MAX_RETRIES) {
                                            val attempt = ++dnsRetries
                                            statusError = true
                                            statusText = if (german) "DNS-Fehler – neuer Versuch ($attempt/${PwaAuthBrowserHelper.DNS_MAX_RETRIES})…"
                                            else "DNS lookup failed — retrying ($attempt/${PwaAuthBrowserHelper.DNS_MAX_RETRIES})…"
                                            mainHandler.postDelayed({
                                                if (!cleanedUp && mainFrameFailed) view?.loadUrl(loginUrl)
                                            }, PwaAuthBrowserHelper.DNS_RETRY_DELAYS_MS[attempt - 1])
                                            return
                                        }
                                        showError(
                                            if (german) "Anmeldeseite konnte nicht geladen werden ($code: $desc)."
                                            else "Could not load sign-in page ($code: $desc).",
                                        )
                                    }

                                    override fun onReceivedHttpError(view: WebView?, request: WebResourceRequest?, errorResponse: WebResourceResponse?) {
                                        if (request?.isForMainFrame == true) {
                                            Log.w(AUTH_DIALOG_TAG, "[$profileName] HTTP ${errorResponse?.statusCode} on ${request.url?.host}")
                                        }
                                    }

                                    override fun onReceivedSslError(view: WebView?, handler: SslErrorHandler?, error: SslError?) {
                                        handler?.cancel()
                                        Log.w(AUTH_DIALOG_TAG, "[$profileName] SSL error ${error?.primaryError} on ${error?.url}")
                                        showError(
                                            if (german) "TLS/SSL-Fehler beim Laden der Anmeldeseite."
                                            else "TLS/SSL error while loading sign-in page.",
                                        )
                                    }

                                    override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
                                        showError(if (german) "Browser-Prozess wurde beendet. Tippe auf Erneut versuchen." else "Browser renderer stopped. Tap Retry.")
                                        return true
                                    }
                                }
                                loadUrl(loginUrl)
                            }
                            container.addView(mainView, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                            mainHandler.postDelayed({
                                if (!cleanedUp && loadState == LoginLoadState.LOADING) {
                                    showError(
                                        if (german) "Zeitüberschreitung beim Laden der Anmeldeseite. Prüfe VPN/Private DNS."
                                        else "Timed out loading the sign-in page. Check VPN/Private DNS.",
                                    )
                                }
                            }, LoginLoadState.TIMEOUT_MS)
                            container
                        },
                        onRelease = {
                            cleanupOnce(webViewRef)
                            webViewRef?.let { wv -> runCatching { wv.stopLoading(); wv.destroy() } }
                            webViewRef = null
                        },
                    )
                    if (loadState == LoginLoadState.FAILED) {
                        Column(
                            modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background.copy(alpha = 0.96f)).padding(24.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Text(errorDetail, style = MaterialTheme.typography.bodyMedium)
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Button(onClick = ::reloadLogin) { Text(if (german) "Erneut versuchen" else "Retry") }
                                OutlinedButton(onClick = { PasskeyAuthTabLauncher.launch(ctx, loginUrl) }) {
                                    Text(if (german) "Im Browser öffnen" else "Open in Browser")
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
