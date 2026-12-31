// SPDX-License-Identifier: MIT
package de.faserf.pwaengine

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.util.Log
import android.webkit.CookieManager
import android.webkit.WebSettings
import android.webkit.WebView
import androidx.webkit.ProfileStore
import androidx.webkit.UserAgentMetadata
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import org.json.JSONObject
import java.net.URLDecoder
import java.util.Locale

/**
 * Shared Chromium browser-identity, multi-profile isolation, navigation fallback,
 * blank-page paint probing, and YouTube identity helpers for embedded Auth WebViews.
 */
object PwaAuthBrowserHelper {
    private const val TAG = "PwaAuthBrowserHelper"
    private const val FALLBACK_CHROME_VERSION = "136.0.0.0"
    private val CHROME_VERSION_REGEX = Regex("Chrome/([0-9]+\\.[0-9]+\\.[0-9]+\\.[0-9]+)")
    private val CHROME_MAJOR_REGEX = Regex("Chrome/([0-9]+)")

    /** Canonical login entry URLs (InnerTube/Metrolist pattern for Google/YouTube Music). */
    const val SPOTIFY_LOGIN_URL =
        "https://accounts.spotify.com/login?continue=https%3A%2F%2Fopen.spotify.com%2F"
    const val YOUTUBE_MUSIC_SIGN_IN_URL =
        "https://accounts.google.com/ServiceLogin?ltmpl=music&service=youtube&passive=true" +
            "&continue=https%3A%2F%2Fwww.youtube.com%2Fsignin%3Faction_handle_signin%3Dtrue%26next%3Dhttps%253A%252F%252Fmusic.youtube.com%252F"
    const val YOUTUBE_MOBILE_SIGN_IN_URL =
        "https://accounts.google.com/ServiceLogin?service=youtube&passive=true" +
            "&continue=https%3A%2F%2Fwww.youtube.com%2Fsignin%3Faction_handle_signin%3Dtrue%26next%3Dhttps%253A%252F%252Fm.youtube.com%252F"
    const val YOUTUBE_SHORTS_SIGN_IN_URL =
        "https://accounts.google.com/ServiceLogin?service=youtube&passive=true" +
            "&continue=https%3A%2F%2Fwww.youtube.com%2Fsignin%3Faction_handle_signin%3Dtrue%26next%3Dhttps%253A%252F%252Fm.youtube.com%252Fshorts"

    /** DNS retry policy for embedded login pages (`ERROR_HOST_LOOKUP = -2`). */
    const val ERROR_HOST_LOOKUP = -2
    const val DNS_MAX_RETRIES = 3
    val DNS_RETRY_DELAYS_MS = longArrayOf(1_500L, 3_000L, 6_000L)

    /** Reads YouTube account & channel metadata from `window.ytcfg` after sign-in. */
    const val YOUTUBE_PAGE_STATE_JS = """
(function () {
  try {
    var config = window.ytcfg;
    if (!config || typeof config.get !== 'function') return null;
    return JSON.stringify({
      loggedIn: config.get('LOGGED_IN') === true,
      pageId: config.get('DELEGATED_SESSION_ID'),
      dataSyncId: config.get('DATASYNC_ID'),
      authUser: config.get('SESSION_INDEX'),
      visitorData: config.get('VISITOR_DATA'),
      clientVersion: config.get('INNERTUBE_CLIENT_VERSION')
    });
  } catch (e) { return null; }
})()
"""

    private val YOUTUBE_IDENTITY_FIELDS = listOf("pageId", "dataSyncId", "authUser", "visitorData", "clientVersion")
    private val YOUTUBE_IDENTITY_COOKIES = setOf("SAPISID", "__Secure-3PAPISID", "__Secure-1PAPISID")
    private val GREASE_CHARS = listOf(" ", "(", ":", "-", ".", "/", ")", ";", "=", "?", "_")
    private val GREASE_VERSIONS = listOf("8", "99", "24")
    private val BRAND_ORDERS = listOf(
        intArrayOf(0, 1, 2),
        intArrayOf(0, 2, 1),
        intArrayOf(1, 0, 2),
        intArrayOf(1, 2, 0),
        intArrayOf(2, 0, 1),
        intArrayOf(2, 1, 0),
    )

    data class BrandEntry(val name: String, val major: String, val fullVersion: String)

    /** Navigation action returned by [resolveNavigationAction] for main-frame URL loads. */
    sealed class NavigationAction {
        data object Allow : NavigationAction()
        data class LoadFallback(val url: String) : NavigationAction()
        data object Block : NavigationAction()
    }

    /** Load state machine & blank-page paint probe rules for script-built login pages. */
    enum class LoginLoadState {
        LOADING,
        SHOWN,
        FAILED;

        enum class BlankAction { WAIT, RELOAD, FAIL }

        companion object {
            const val TIMEOUT_MS = 25_000L
            const val FIRST_PROBE_MS = 500L
            const val PROBE_EVERY_MS = 1_000L
            const val RELOAD_AFTER = 6
            const val FAIL_AFTER = 10

            const val PAINT_JS =
                "(function(){var b=document.body;if(!b)return 0;" +
                    "return (b.innerText||'').trim().length+b.querySelectorAll('input,button,a').length})()"

            fun isPainted(jsAnswer: String?): Boolean =
                (jsAnswer?.trim()?.trim('"')?.toDoubleOrNull() ?: 0.0) > 0.0

            fun blankAction(probes: Int, reloaded: Boolean): BlankAction = when {
                probes < RELOAD_AFTER -> BlankAction.WAIT
                !reloaded -> BlankAction.RELOAD
                probes < FAIL_AFTER -> BlankAction.WAIT
                else -> BlankAction.FAIL
            }

            fun isSpotifyAccounts(url: String?): Boolean {
                val clean = (url ?: return false).substringBefore('#').substringBefore('?')
                return runCatching { java.net.URI(clean).host?.lowercase(Locale.ROOT) == "accounts.spotify.com" }
                    .getOrDefault(false)
            }
        }
    }

    /** Extracts the full Chromium version (`136.0.7103.60`) or falls back to [FALLBACK_CHROME_VERSION]. */
    fun extractChromeVersion(defaultUserAgent: String?): String =
        defaultUserAgent?.let { CHROME_VERSION_REGEX.find(it)?.groupValues?.getOrNull(1) }
            ?: defaultUserAgent?.let { CHROME_MAJOR_REGEX.find(it)?.groupValues?.getOrNull(1)?.let { m -> "$m.0.0.0" } }
            ?: FALLBACK_CHROME_VERSION

    /** Extracts the integer Chrome major version from a default WebView User-Agent string. */
    fun extractChromeMajor(defaultUserAgent: String?): Int =
        extractChromeVersion(defaultUserAgent).substringBefore('.').toIntOrNull() ?: 136

    /** Builds a reduced mobile Chrome User-Agent matching the installed WebView major version. */
    fun buildMobileChromeUserAgent(defaultUserAgent: String?): String {
        val major = extractChromeMajor(defaultUserAgent)
        return "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) " +
            "Chrome/$major.0.0.0 Mobile Safari/537.36"
    }

    /** Builds a reduced desktop Chrome User-Agent matching the installed WebView major version. */
    fun buildDesktopChromeUserAgent(defaultUserAgent: String?): String {
        val major = extractChromeMajor(defaultUserAgent)
        return "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) " +
            "Chrome/$major.0.0.0 Safari/537.36"
    }

    /** Computes Chromium's GREASE brand list and deterministic ordering for [major]. */
    fun brandsOf(major: Int, fullVersion: String = "$major.0.0.0"): List<BrandEntry> {
        val safeMajor = major.coerceAtLeast(1)
        val greaseVersion = GREASE_VERSIONS[safeMajor % GREASE_VERSIONS.size]
        val grease = BrandEntry(
            name = "Not${GREASE_CHARS[safeMajor % GREASE_CHARS.size]}A${GREASE_CHARS[(safeMajor + 1) % GREASE_CHARS.size]}Brand",
            major = greaseVersion,
            fullVersion = "$greaseVersion.0.0.0",
        )
        val order = BRAND_ORDERS[safeMajor % BRAND_ORDERS.size]
        val out = arrayOfNulls<BrandEntry>(3)
        out[order[0]] = grease
        out[order[1]] = BrandEntry("Chromium", "$safeMajor", fullVersion)
        out[order[2]] = BrandEntry("Google Chrome", "$safeMajor", fullVersion)
        return out.map { it!! }
    }

    /** Normalizes `Build.VERSION.RELEASE` (`"15"`, `"14.1"`, `"14.2.3"`) into `x.y.z`. */
    fun normalizePlatformVersion(release: String?): String {
        val clean = release?.trim().orEmpty()
        return when {
            clean.isEmpty() -> "14.0.0"
            clean.count { it == '.' } >= 2 -> clean
            clean.count { it == '.' } == 1 -> "$clean.0"
            else -> "$clean.0.0"
        }
    }

    /** Applies matching `Sec-CH-UA` Client Hints so WebView never advertises `"Android WebView"`. */
    fun applyUserAgentMetadata(settings: WebSettings, rawDefaultUa: String, mobile: Boolean) {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.USER_AGENT_METADATA)) return
        val full = extractChromeVersion(rawDefaultUa)
        val major = extractChromeMajor(rawDefaultUa)
        val brands = brandsOf(major, full).map {
            UserAgentMetadata.BrandVersion.Builder()
                .setBrand(it.name)
                .setMajorVersion(it.major)
                .setFullVersion(it.fullVersion)
                .build()
        }
        runCatching {
            val builder = UserAgentMetadata.Builder()
                .setBrandVersionList(brands)
                .setFullVersion(full)
                .setMobile(mobile)
            if (mobile) {
                builder
                    .setPlatform("Android")
                    .setPlatformVersion(normalizePlatformVersion(Build.VERSION.RELEASE))
                    .setModel(Build.MODEL.orEmpty())
            } else {
                builder
                    .setPlatform("Windows")
                    .setPlatformVersion("15.0.0")
                    .setArchitecture("x86")
                    .setBitness(64)
            }
            WebSettingsCompat.setUserAgentMetadata(settings, builder.build())
        }.onFailure { err ->
            Log.w(TAG, "Could not set UserAgentMetadata: ${err.message}")
        }
    }

    /** Returns true if the system WebView supports isolated `ProfileStore` profiles. */
    fun supportsMultiProfile(): Boolean =
        runCatching { WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE) }.getOrDefault(false)

    /** Attaches an isolated profile to [view] (MUST run before touching settings/cookies). */
    fun applyAuthProfile(view: WebView, profileName: String): Boolean {
        if (profileName.isBlank() || !supportsMultiProfile()) return false
        return runCatching {
            ProfileStore.getInstance().getOrCreateProfile(profileName)
            WebViewCompat.setProfile(view, profileName)
            true
        }.getOrElse { err ->
            Log.w(TAG, "Could not apply profile '$profileName': ${err.message}")
            false
        }
    }

    /** Returns the [CookieManager] bound to [profileName], or the default one without multi-profile. */
    fun cookieManagerFor(view: WebView?, profileName: String): CookieManager {
        if (profileName.isNotBlank() && supportsMultiProfile()) {
            val fromView = view?.let { runCatching { WebViewCompat.getProfile(it).cookieManager }.getOrNull() }
            if (fromView != null) return fromView
            val fromStore = runCatching { ProfileStore.getInstance().getOrCreateProfile(profileName).cookieManager }.getOrNull()
            if (fromStore != null) return fromStore
        }
        return CookieManager.getInstance()
    }

    /**
     * Fully configures [view] for interactive OAuth / password / email-code sign-in:
     * isolated profile, dynamic Chrome UA + GREASE `UserAgentMetadata`, empty `X-Requested-With`,
     * third-party cookies, popup support, database + DOM storage, and first-party WebAuthn.
     */
    @SuppressLint("SetJavaScriptEnabled")
    @Suppress("DEPRECATION")
    fun configureForAuth(
        view: WebView,
        uaProfile: PwaUserAgentProfile = PwaUserAgentProfile.MOBILE_CLEAN,
        profileName: String = "",
        enablePopups: Boolean = true,
    ): CookieManager {
        if (profileName.isNotBlank()) applyAuthProfile(view, profileName)
        val rawDefaultUa = runCatching { WebSettings.getDefaultUserAgent(view.context) }
            .getOrNull()
            .orEmpty()
            .ifBlank { view.settings.userAgentString.orEmpty() }
        val cm = cookieManagerFor(view, profileName)
        cm.setAcceptCookie(true)
        cm.setAcceptThirdPartyCookies(view, true)

        view.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            loadsImagesAutomatically = true
            blockNetworkImage = false
            blockNetworkLoads = false
            allowFileAccess = false
            allowContentAccess = false
            cacheMode = WebSettings.LOAD_DEFAULT
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            javaScriptCanOpenWindowsAutomatically = enablePopups
            setSupportMultipleWindows(enablePopups)
            userAgentString = when (uaProfile) {
                PwaUserAgentProfile.DESKTOP_CHROME -> buildDesktopChromeUserAgent(rawDefaultUa)
                PwaUserAgentProfile.TV_LEANBACK ->
                    "Mozilla/5.0 (SMART-TV; Linux; Tizen 7.0) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 TV Safari/537.36"
                PwaUserAgentProfile.MOBILE_CLEAN -> buildMobileChromeUserAgent(rawDefaultUa)
            }
        }
        if (uaProfile != PwaUserAgentProfile.TV_LEANBACK) {
            applyUserAgentMetadata(view.settings, rawDefaultUa, mobile = uaProfile == PwaUserAgentProfile.MOBILE_CLEAN)
        }
        if (WebViewFeature.isFeatureSupported(WebViewFeature.REQUESTED_WITH_HEADER_ALLOW_LIST)) {
            runCatching { WebSettingsCompat.setRequestedWithHeaderOriginAllowList(view.settings, emptySet()) }
        }
        if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_AUTHENTICATION)) {
            runCatching {
                WebSettingsCompat.setWebAuthenticationSupport(
                    view.settings,
                    WebSettingsCompat.WEB_AUTHENTICATION_SUPPORT_FOR_APP,
                )
            }
        }
        return cm
    }

    /** Clears cookies for [domains] including parent domains (`.spotify.com`, `.youtube.com`, `.google.com`). */
    fun clearDomainCookies(cookieManager: CookieManager, domains: List<String>) {
        domains.forEach { domainUrl ->
            val host = runCatching { Uri.parse(domainUrl).host }.getOrNull()
            val raw = runCatching { cookieManager.getCookie(domainUrl).orEmpty() }.getOrDefault("")
            val parent = host?.split('.')?.takeLast(2)?.joinToString(".")
            raw.split(';').forEach { pair ->
                val name = pair.substringBefore('=').trim()
                if (name.isEmpty()) return@forEach
                cookieManager.setCookie(domainUrl, "$name=; Max-Age=0; Path=/; Secure")
                cookieManager.setCookie(domainUrl, "$name=; Max-Age=0; Path=/")
                if (!parent.isNullOrBlank()) {
                    cookieManager.setCookie(domainUrl, "$name=; Max-Age=0; Path=/; Domain=.$parent; Secure")
                    cookieManager.setCookie(domainUrl, "$name=; Max-Age=0; Path=/; Domain=.$parent")
                }
                if (!host.isNullOrBlank()) {
                    cookieManager.setCookie(domainUrl, "$name=; Max-Age=0; Path=/; Domain=$host; Secure")
                }
            }
        }
        runCatching { cookieManager.flush() }
    }

    /**
     * Wipes auth session data safely: deletes the full isolated profile storage when multi-profile
     * is active, or clears ONLY [fallbackDomains] cookies on the default profile (never nuking
     * unrelated WebViews such as HA PWA or Shorts via global `WebStorage.deleteAllData()`).
     */
    fun wipeAuthProfile(view: WebView?, profileName: String, fallbackDomains: List<String>) {
        if (profileName.isNotBlank() && supportsMultiProfile()) {
            val profile = runCatching { ProfileStore.getInstance().getOrCreateProfile(profileName) }.getOrNull()
            if (profile != null) {
                runCatching { profile.webStorage.deleteAllData() }
                runCatching {
                    profile.cookieManager.removeAllCookies { runCatching { profile.cookieManager.flush() } }
                }
                runCatching {
                    view?.clearCache(true)
                    view?.clearFormData()
                    view?.clearHistory()
                }
                return
            }
        }
        clearDomainCookies(CookieManager.getInstance(), fallbackDomains)
        runCatching {
            view?.clearFormData()
            view?.clearHistory()
        }
    }

    /** Resolves how a login WebView should handle navigation to [uri], preserving `intent://` HTTPS fallbacks. */
    fun resolveNavigationAction(uri: Uri?): NavigationAction =
        resolveNavigationAction(uri?.toString())

    /** Pure-JVM overload for resolving navigation actions including `intent://` HTTPS fallbacks. */
    fun resolveNavigationAction(rawUrl: String?): NavigationAction {
        if (rawUrl.isNullOrBlank()) return NavigationAction.Block
        val scheme = rawUrl.substringBefore(':', "").lowercase(Locale.ROOT)
        if (scheme == "https" || scheme == "http" || scheme == "about") return NavigationAction.Allow
        if (scheme == "intent") {
            val fallback = extractIntentFallbackUrl(rawUrl)
            if (fallback != null) return NavigationAction.LoadFallback(fallback)
        }
        return NavigationAction.Block
    }

    /** Extracts an `https://` `browser_fallback_url` from an Android `intent://` URI. */
    fun extractIntentFallbackUrl(intentUri: String): String? {
        val parsed = runCatching {
            Intent.parseUri(intentUri, Intent.URI_INTENT_SCHEME).getStringExtra("browser_fallback_url")
        }.getOrNull()
        val candidate = parsed ?: extractFallbackFromRawIntent(intentUri) ?: return null
        return candidate.takeIf { it.startsWith("https://", ignoreCase = true) }
    }

    internal fun extractFallbackFromRawIntent(intentUri: String): String? {
        val marker = "S.browser_fallback_url="
        val start = intentUri.indexOf(marker)
        if (start < 0) return null
        val valueStart = start + marker.length
        val end = intentUri.indexOf(';', valueStart).let { if (it < 0) intentUri.length else it }
        val encoded = intentUri.substring(valueStart, end)
        if (encoded.isEmpty()) return null
        return runCatching { URLDecoder.decode(encoded, "UTF-8") }.getOrNull()
    }

    /**
     * Parses `window.ytcfg` state JSON into compact identity JSON (`pageId`, `dataSyncId`, `authUser`,
     * `visitorData`, `clientVersion`) when [cookies] hold a signed-in Google/YouTube cookie.
     */
    fun parseYouTubeIdentity(cookies: String?, pageStateJson: String?): String? {
        if (cookies.isNullOrBlank()) return null
        val hasAuth = cookies.split(';').any { pair ->
            val name = pair.substringBefore('=').trim()
            val value = pair.substringAfter('=', "").trim()
            name in YOUTUBE_IDENTITY_COOKIES && value.isNotEmpty()
        }
        if (!hasAuth) return null
        val raw = pageStateJson?.trim().orEmpty()
        if (raw.isEmpty() || raw == "null") return null
        // Android evaluateJavascript wraps string results in JSON quotes.
        val unwrapped = if (raw.startsWith('"') && raw.endsWith('"')) {
            runCatching { org.json.JSONTokener(raw).nextValue()?.toString() }.getOrNull() ?: raw
        } else {
            raw
        }
        val page = runCatching { JSONObject(unwrapped) }.getOrNull() ?: return null
        if (!page.optBoolean("loggedIn")) return null
        val out = JSONObject()
        for (field in YOUTUBE_IDENTITY_FIELDS) {
            val v = if (page.isNull(field)) "" else page.optString(field).trim()
            if (v.isNotEmpty()) out.put(field, v)
        }
        return out.toString()
    }
}
