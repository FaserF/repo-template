// SPDX-License-Identifier: MIT
package de.faserf.pwaengine

import android.annotation.SuppressLint
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.PermissionRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewFeature
import java.io.ByteArrayInputStream

/** User-Agent profiles shared by Auth Login dialogs and Emergency PWA Fallback players. */
enum class PwaUserAgentProfile {
    MOBILE_CLEAN,
    DESKTOP_CHROME,
    TV_LEANBACK,
}

/**
 * Centralized privacy, anti-tracking, WebAuthn (first-party), Widevine EME, and cookie
 * synchronization guard shared by both in-app Auth WebViews and Emergency Media PWA Fallbacks.
 */
object PwaPrivacyAndAuthGuard {
    private const val TV_CHROME_UA =
        "Mozilla/5.0 (SMART-TV; Linux; Tizen 7.0) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 TV Safari/537.36"

    private val BLOCKED_HOST_SUFFIXES = listOf(
        "doubleclick.net",
        "googlesyndication.com",
        "google-analytics.com",
        "googletagmanager.com",
        "googleadservices.com",
        "sentry.io",
        "branch.io",
        "app.link",
        "adjust.com",
        "appsflyer.com",
        "facebook.net",
        "scorecardresearch.com",
        "segment.io",
        "mixpanel.com",
        "amplitude.com",
        "hotjar.com",
        "onetrust.com",
    )

    private val TRUSTED_EME_HOST_SUFFIXES = listOf(
        "open.spotify.com",
        "music.youtube.com",
        "youtube.com",
    )

    fun isBlockedHost(rawHost: String?): Boolean {
        val host = rawHost?.trim()?.lowercase()?.trimEnd('.') ?: return false
        if (host.isEmpty()) return false
        return BLOCKED_HOST_SUFFIXES.any { suffix -> host == suffix || host.endsWith(".$suffix") }
    }

    fun isBlockedUri(uri: Uri?): Boolean = isBlockedHost(uri?.host)

    fun isTrustedEmeHost(rawHost: String?): Boolean {
        val host = rawHost?.trim()?.lowercase()?.trimEnd('.') ?: return false
        return TRUSTED_EME_HOST_SUFFIXES.any { suffix -> host == suffix || host.endsWith(".$suffix") }
    }

    fun emptyBlockedResponse(): WebResourceResponse =
        WebResourceResponse("text/plain", "UTF-8", 204, "Blocked", emptyMap(), ByteArrayInputStream(ByteArray(0)))

    /** Configures hardened WebSettings for Auth dialogs and Emergency Media PWA hosts. */
    @SuppressLint("SetJavaScriptEnabled")
    fun hardenSettings(
        settings: WebSettings,
        uaProfile: PwaUserAgentProfile = PwaUserAgentProfile.MOBILE_CLEAN,
        enableMediaPlayback: Boolean = false,
    ) {
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        settings.setSupportMultipleWindows(false)
        settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        val rawDefaultUa = settings.userAgentString.orEmpty()
        settings.userAgentString = when (uaProfile) {
            PwaUserAgentProfile.DESKTOP_CHROME -> PwaAuthBrowserHelper.buildDesktopChromeUserAgent(rawDefaultUa)
            PwaUserAgentProfile.TV_LEANBACK -> TV_CHROME_UA
            PwaUserAgentProfile.MOBILE_CLEAN -> PwaAuthBrowserHelper.buildMobileChromeUserAgent(rawDefaultUa)
        }
        if (uaProfile != PwaUserAgentProfile.TV_LEANBACK) {
            PwaAuthBrowserHelper.applyUserAgentMetadata(
                settings = settings,
                rawDefaultUa = rawDefaultUa,
                mobile = uaProfile == PwaUserAgentProfile.MOBILE_CLEAN,
            )
        }
        if (enableMediaPlayback) {
            settings.mediaPlaybackRequiresUserGesture = false
            settings.useWideViewPort = true
            settings.loadWithOverviewMode = true
        }
        if (WebViewFeature.isFeatureSupported(WebViewFeature.REQUESTED_WITH_HEADER_ALLOW_LIST)) {
            runCatching { WebSettingsCompat.setRequestedWithHeaderOriginAllowList(settings, emptySet()) }
        }
        if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_AUTHENTICATION)) {
            runCatching {
                WebSettingsCompat.setWebAuthenticationSupport(
                    settings,
                    WebSettingsCompat.WEB_AUTHENTICATION_SUPPORT_FOR_APP,
                )
            }
        }
    }

    /** Grants Widevine EME DRM permission strictly to trusted streaming origins. */
    fun handlePermissionRequest(request: PermissionRequest): Boolean {
        val originHost = request.origin?.host
        val protected = request.resources.filter { it == PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID }
        if (protected.isNotEmpty() && isTrustedEmeHost(originHost)) {
            request.grant(protected.toTypedArray())
            return true
        }
        request.deny()
        return false
    }

    /** Injects a semicolon-separated cookie header into [CookieManager] for [domainUrl]. */
    fun injectCookiesForDomain(domainUrl: String, cookieHeader: String) {
        val clean = cookieHeader.trim()
        if (clean.isEmpty()) return
        val cm = CookieManager.getInstance()
        cm.setAcceptCookie(true)
        clean.split(';').forEach { pair ->
            val trimmed = pair.trim()
            if (trimmed.contains('=')) {
                cm.setCookie(domainUrl, "$trimmed; Path=/; Secure")
            }
        }
        cm.flush()
    }

    /** Reads cookies from [CookieManager] for [domainUrl]. */
    fun extractCookiesForDomain(domainUrl: String): String =
        runCatching { CookieManager.getInstance().getCookie(domainUrl).orEmpty() }.getOrDefault("")

    /** Clears domain & parent-domain cookies, form data, and history without wiping unrelated WebStorage. */
    fun wipeSessionData(webView: WebView?, domains: List<String>) {
        PwaAuthBrowserHelper.clearDomainCookies(CookieManager.getInstance(), domains)
        runCatching {
            webView?.clearFormData()
            webView?.clearHistory()
        }
    }
}
