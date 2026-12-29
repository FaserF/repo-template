// SPDX-License-Identifier: MIT
package de.faserf.pwaengine

import android.annotation.SuppressLint
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.PermissionRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebStorage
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
    private const val DESKTOP_CHROME_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/133.0.0.0 Safari/537.36"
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
        settings.userAgentString = when (uaProfile) {
            PwaUserAgentProfile.DESKTOP_CHROME -> DESKTOP_CHROME_UA
            PwaUserAgentProfile.TV_LEANBACK -> TV_CHROME_UA
            PwaUserAgentProfile.MOBILE_CLEAN -> settings.userAgentString.orEmpty()
                .replace("; wv", "")
                .replace(Regex("Version/\\d+\\.\\d+\\s*"), "")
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

    /** Wipes cookies, WebStorage, form data, history, and cache immediately. */
    fun wipeSessionData(webView: WebView?, domains: List<String>) {
        val cm = CookieManager.getInstance()
        domains.forEach { domain ->
            val raw = cm.getCookie(domain).orEmpty()
            raw.split(';').forEach { pair ->
                val name = pair.substringBefore('=').trim()
                if (name.isNotEmpty()) {
                    cm.setCookie(domain, "$name=; Max-Age=0; Path=/; Secure")
                    cm.setCookie(domain, "$name=; Max-Age=0; Path=/")
                }
            }
        }
        cm.flush()
        runCatching { WebStorage.getInstance().deleteAllData() }
        runCatching {
            webView?.clearCache(true)
            webView?.clearFormData()
            webView?.clearHistory()
        }
    }
}
