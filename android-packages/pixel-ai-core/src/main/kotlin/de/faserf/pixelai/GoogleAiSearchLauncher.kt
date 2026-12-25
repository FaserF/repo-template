// SPDX-License-Identifier: MIT
package de.faserf.pixelai

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.browser.customtabs.CustomTabsIntent
import java.util.Locale

/**
 * Launches Google AI Search Mode (`udm=50`) reliably in a real web browser / Custom Tab,
 * explicitly avoiding interception by the Google Search app (`com.google.android.googlequicksearchbox`)
 * which otherwise strips `udm=50` / `q` and drops users onto an empty AI landing page.
 */
object GoogleAiSearchLauncher {
    const val GOOGLE_APP_PACKAGE = GeminiAppBridge.GOOGLE_APP_PACKAGE

    fun buildGoogleAiSearchUrl(query: String, locale: Locale = Locale.getDefault()): String {
        val trimmed = query.trim()
        val lang = locale.language.ifBlank { "en" }.lowercase(Locale.ROOT)
        val country = locale.country.ifBlank { "US" }.uppercase(Locale.ROOT)
        val params = mutableListOf<String>()
        if (trimmed.isNotEmpty()) {
            params += "q=${encodeQueryComponent(trimmed)}"
        }
        params += "udm=50"
        params += "aep=1"
        params += "hl=${encodeQueryComponent(lang)}"
        params += "gl=${encodeQueryComponent(country)}"
        return "https://www.google.com/search?${params.joinToString("&")}"
    }

    fun buildGoogleAiSearchUri(query: String, locale: Locale = Locale.getDefault()): Uri =
        Uri.parse(buildGoogleAiSearchUrl(query, locale))

    fun openGoogleAiSearch(context: Context, query: String, locale: Locale = Locale.getDefault()): Boolean {
        val uri = buildGoogleAiSearchUri(query, locale)
        val browserPkg = resolveBrowserPackageExcludingGoogleApp(context)

        // 1. Prefer Custom Tab pinned to the resolved real browser (instant in-app feel, keeps udm=50).
        if (browserPkg != null) {
            val launchedTab = runCatching {
                val customTab = CustomTabsIntent.Builder()
                    .setShowTitle(true)
                    .setUrlBarHidingEnabled(true)
                    .build()
                customTab.intent.setPackage(browserPkg)
                customTab.intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                customTab.launchUrl(context, uri)
                true
            }.getOrDefault(false)
            if (launchedTab) return true

            // 2. Fallback: explicit ACTION_VIEW pinned to the resolved real browser.
            val launchedBrowser = runCatching {
                val viewIntent = Intent(Intent.ACTION_VIEW, uri).apply {
                    setPackage(browserPkg)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(viewIntent)
                true
            }.getOrDefault(false)
            if (launchedBrowser) return true
        }

        // 3. Final fallback: untargeted ACTION_VIEW.
        return runCatching {
            val intent = Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    fun openUrlInBrowser(context: Context, url: String): Boolean {
        val uri = Uri.parse(url)
        val browserPkg = resolveBrowserPackageExcludingGoogleApp(context)
        if (browserPkg != null) {
            val launched = runCatching {
                val customTab = CustomTabsIntent.Builder()
                    .setShowTitle(true)
                    .build()
                customTab.intent.setPackage(browserPkg)
                customTab.intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                customTab.launchUrl(context, uri)
                true
            }.getOrDefault(false)
            if (launched) return true
        }
        return runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        }.getOrDefault(false)
    }

    /** Picks the default HTTP browser while excluding the Google App so it cannot hijack `/search`. */
    internal fun resolveBrowserPackageExcludingGoogleApp(context: Context): String? {
        val probe = Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com"))
            .addCategory(Intent.CATEGORY_BROWSABLE)
        val pm = context.packageManager
        val defaultPkg = runCatching {
            val resolved = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.resolveActivity(probe, PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong()))
            } else {
                @Suppress("DEPRECATION")
                pm.resolveActivity(probe, PackageManager.MATCH_DEFAULT_ONLY)
            }
            resolved?.activityInfo?.packageName
        }.getOrNull()
        if (!defaultPkg.isNullOrBlank() && defaultPkg != GOOGLE_APP_PACKAGE && defaultPkg != "android") {
            return defaultPkg
        }
        val allBrowsers = runCatching {
            val list = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.queryIntentActivities(probe, PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_ALL.toLong()))
            } else {
                @Suppress("DEPRECATION")
                pm.queryIntentActivities(probe, PackageManager.MATCH_ALL)
            }
            list.mapNotNull { it.activityInfo?.packageName }
                .filter { it.isNotBlank() && it != GOOGLE_APP_PACKAGE && it != "android" }
                .distinct()
        }.getOrDefault(emptyList())
        return preferredBrowser(allBrowsers)
    }

    internal fun preferredBrowser(candidates: List<String>): String? {
        val filtered = candidates.filter { it.isNotBlank() && it != GOOGLE_APP_PACKAGE && it != "android" }
        val order = listOf(
            "com.android.chrome",
            "com.chrome.beta",
            "com.brave.browser",
            "org.mozilla.firefox",
            "com.microsoft.emmx",
            "com.opera.browser",
        )
        return order.firstOrNull { it in filtered } ?: filtered.firstOrNull()
    }

    private fun encodeQueryComponent(value: String): String =
        java.net.URLEncoder.encode(value, Charsets.UTF_8.name())
}
