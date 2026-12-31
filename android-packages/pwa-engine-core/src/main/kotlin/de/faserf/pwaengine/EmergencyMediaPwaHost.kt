// SPDX-License-Identifier: MIT
package de.faserf.pwaengine

import android.annotation.SuppressLint
import android.webkit.CookieManager
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import java.util.concurrent.atomic.AtomicInteger

/** Official web PWA targets used as lightweight, always-working emergency fallbacks. */
enum class EmergencyMediaService(
    val displayName: String,
    val startUrl: String,
    val cookieDomain: String,
    val loginUrl: String,
    val uaProfile: PwaUserAgentProfile,
) {
    SPOTIFY(
        displayName = "Spotify Web",
        startUrl = "https://open.spotify.com/",
        cookieDomain = "https://open.spotify.com",
        loginUrl = PwaAuthBrowserHelper.SPOTIFY_LOGIN_URL,
        uaProfile = PwaUserAgentProfile.DESKTOP_CHROME,
    ),
    YOUTUBE_MUSIC(
        displayName = "YT Music Web",
        startUrl = "https://music.youtube.com/",
        cookieDomain = "https://music.youtube.com",
        loginUrl = PwaAuthBrowserHelper.YOUTUBE_MUSIC_SIGN_IN_URL,
        uaProfile = PwaUserAgentProfile.DESKTOP_CHROME,
    ),
    YOUTUBE_MOBILE(
        displayName = "YouTube Web",
        startUrl = "https://m.youtube.com/",
        cookieDomain = "https://www.youtube.com",
        loginUrl = PwaAuthBrowserHelper.YOUTUBE_MOBILE_SIGN_IN_URL,
        uaProfile = PwaUserAgentProfile.MOBILE_CLEAN,
    ),
    YOUTUBE_TV(
        displayName = "YouTube TV Web",
        startUrl = "https://www.youtube.com/tv",
        cookieDomain = "https://www.youtube.com",
        loginUrl = "https://www.youtube.com/tv#/signin",
        uaProfile = PwaUserAgentProfile.TV_LEANBACK,
    ),
    YOUTUBE_SHORTS(
        displayName = "YouTube Shorts Web",
        startUrl = "https://m.youtube.com/shorts",
        cookieDomain = "https://www.youtube.com",
        loginUrl = PwaAuthBrowserHelper.YOUTUBE_SHORTS_SIGN_IN_URL,
        uaProfile = PwaUserAgentProfile.MOBILE_CLEAN,
    ),
    INSTAGRAM_REELS(
        displayName = "Instagram Reels Web",
        startUrl = "https://www.instagram.com/reels/",
        cookieDomain = "https://www.instagram.com",
        loginUrl = "https://www.instagram.com/accounts/login/",
        uaProfile = PwaUserAgentProfile.MOBILE_CLEAN,
    ),
    TIKTOK_FEED(
        displayName = "TikTok Web",
        startUrl = "https://www.tiktok.com/foryou",
        cookieDomain = "https://www.tiktok.com",
        loginUrl = "https://www.tiktok.com/login",
        uaProfile = PwaUserAgentProfile.MOBILE_CLEAN,
    ),
}

/**
 * Decoupled session callback bridge so `pwa-engine-core` shares encrypted cookies with
 * `media-core`'s `MusicCredentialVault` without introducing a circular Gradle dependency.
 */
interface PwaSessionBridge {
    fun loadCookies(service: EmergencyMediaService): String
    fun onCookiesUpdated(service: EmergencyMediaService, cookies: String)
}

/**
 * Lightweight consecutive-failure tracker deciding when to surface the
 * non-intrusive "Open Emergency Web Player" banner after native API/stream failures.
 */
class NativeFailureTracker(private val suggestThreshold: Int = 2) {
    private val consecutiveFailures = AtomicInteger(0)

    fun recordFailure(): Int = consecutiveFailures.incrementAndGet()
    fun recordSuccess() = consecutiveFailures.set(0)
    fun failureCount(): Int = consecutiveFailures.get()
    fun shouldSuggestEmergencyPwa(): Boolean = consecutiveFailures.get() >= suggestThreshold
}

/**
 * Slim, privacy-hardened Emergency PWA host sharing [PwaPrivacyAndAuthGuard], Widevine EME,
 * cookie sync with [PwaSessionBridge], and a 1-tap Passkey Custom Tab escalation button.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun EmergencyMediaPwaHost(
    service: EmergencyMediaService,
    sessionBridge: PwaSessionBridge,
    onReturnToNative: () -> Unit,
    modifier: Modifier = Modifier,
    isTv: Boolean = false,
) {
    val context = LocalContext.current
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var isLoading by remember { mutableStateOf(true) }
    val effectiveUa = if (isTv && (service == EmergencyMediaService.YOUTUBE_MOBILE || service == EmergencyMediaService.YOUTUBE_SHORTS)) {
        PwaUserAgentProfile.TV_LEANBACK
    } else {
        service.uaProfile
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(Color(0xFF070B14))
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        Surface(
            color = Color(0xCC0F172A),
            modifier = Modifier.fillMaxWidth().height(46.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxSize().padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                IconButton(
                    onClick = {
                        val wv = webViewRef
                        if (wv?.canGoBack() == true) wv.goBack() else onReturnToNative()
                    },
                    modifier = Modifier.size(36.dp),
                ) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back", tint = Color.White, modifier = Modifier.size(18.dp))
                }
                Icon(Icons.Rounded.Shield, "Privacy Shield active", tint = Color(0xFF22C55E), modifier = Modifier.size(16.dp))
                Text(
                    text = "${service.displayName} · Fallback",
                    color = Color.White,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(start = 4.dp),
                )
                IconButton(
                    onClick = { PasskeyAuthTabLauncher.launch(context, service.loginUrl) },
                    modifier = Modifier.size(36.dp),
                ) {
                    Icon(Icons.Rounded.Key, "Passkey browser login", tint = Color(0xFF38BDF8), modifier = Modifier.size(18.dp))
                }
                IconButton(
                    onClick = { webViewRef?.reload() },
                    modifier = Modifier.size(36.dp),
                ) {
                    Icon(Icons.Rounded.Refresh, "Reload", tint = Color.White, modifier = Modifier.size(18.dp))
                }
                TextButton(
                    onClick = onReturnToNative,
                    shape = RoundedCornerShape(999.dp),
                ) {
                    Text("Native", color = Color(0xFF60A5FA), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
        if (isLoading) {
            LinearProgressIndicator(
                modifier = Modifier.fillMaxWidth().height(2.dp),
                color = Color(0xFF38BDF8),
                trackColor = Color.Transparent,
            )
        }
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    WebView(ctx).also { webViewRef = it }.apply {
                        PwaPrivacyAndAuthGuard.hardenSettings(
                            settings = settings,
                            uaProfile = effectiveUa,
                            enableMediaPlayback = true,
                        )
                        CookieManager.getInstance().setAcceptCookie(true)
                        CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                        val seedCookies = sessionBridge.loadCookies(service)
                        if (seedCookies.isNotBlank()) {
                            PwaPrivacyAndAuthGuard.injectCookiesForDomain(service.cookieDomain, seedCookies)
                        }
                        webChromeClient = object : WebChromeClient() {
                            override fun onPermissionRequest(request: PermissionRequest?) {
                                if (request != null) PwaPrivacyAndAuthGuard.handlePermissionRequest(request)
                            }
                        }
                        webViewClient = object : WebViewClient() {
                            override fun shouldInterceptRequest(
                                view: WebView?,
                                request: WebResourceRequest?,
                            ): WebResourceResponse? =
                                if (PwaPrivacyAndAuthGuard.isBlockedUri(request?.url)) {
                                    PwaPrivacyAndAuthGuard.emptyBlockedResponse()
                                } else {
                                    super.shouldInterceptRequest(view, request)
                                }

                            override fun shouldOverrideUrlLoading(
                                view: WebView?,
                                request: WebResourceRequest?,
                            ): Boolean {
                                val uri = request?.url ?: return false
                                if (PwaPrivacyAndAuthGuard.isBlockedUri(uri)) return true
                                return when (val action = PwaAuthBrowserHelper.resolveNavigationAction(uri)) {
                                    PwaAuthBrowserHelper.NavigationAction.Allow -> false
                                    is PwaAuthBrowserHelper.NavigationAction.LoadFallback -> {
                                        view?.loadUrl(action.url)
                                        true
                                    }
                                    PwaAuthBrowserHelper.NavigationAction.Block -> true
                                }
                            }

                            override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
                                isLoading = false
                                return true
                            }

                            override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                                isLoading = true
                                super.onPageStarted(view, url, favicon)
                            }

                            override fun onPageFinished(view: WebView?, url: String?) {
                                isLoading = false
                                super.onPageFinished(view, url)
                                val updated = PwaPrivacyAndAuthGuard.extractCookiesForDomain(service.cookieDomain)
                                if (updated.isNotBlank()) {
                                    sessionBridge.onCookiesUpdated(service, updated)
                                }
                            }
                        }
                        loadUrl(service.startUrl)
                    }
                },
                onRelease = {
                    val updated = PwaPrivacyAndAuthGuard.extractCookiesForDomain(service.cookieDomain)
                    if (updated.isNotBlank()) {
                        sessionBridge.onCookiesUpdated(service, updated)
                    }
                    it.stopLoading()
                    it.destroy()
                    if (webViewRef === it) webViewRef = null
                },
            )
        }
    }
}
