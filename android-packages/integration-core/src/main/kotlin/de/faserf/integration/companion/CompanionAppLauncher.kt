// SPDX-License-Identifier: MIT
package de.faserf.integration.companion

import android.content.Context
import android.content.Intent
import android.net.Uri

/**
 * Android resolution & launch bridge for [CompanionAppCatalog].
 * Decoupled from `pwa-engine-core` via [pwaResolver] and [onLaunchPwa] callbacks.
 */
object CompanionAppLauncher {

    fun resolveAll(
        context: Context,
        pwaResolver: (CompanionAppSpec) -> Pair<String, String>? = { null },
    ): List<ResolvedCompanionApp> {
        val pm = context.packageManager
        return CompanionAppCatalog.specs.map { spec ->
            val installedPkg = spec.packageCandidates.firstOrNull { pkg ->
                runCatching { pm.getLaunchIntentForPackage(pkg) != null }.getOrDefault(false)
            }
            val pwaMatch = if (spec.isPwa) runCatching { pwaResolver(spec) }.getOrNull() else null
            ResolvedCompanionApp(
                spec = spec,
                installedPackage = installedPkg,
                installedPwaId = pwaMatch?.first,
                installedPwaUrl = pwaMatch?.second,
            )
        }
    }

    fun resolveInstalled(
        context: Context,
        pwaResolver: (CompanionAppSpec) -> Pair<String, String>? = { null },
    ): List<ResolvedCompanionApp> = resolveAll(context, pwaResolver).filter { it.isInstalled }

    fun launchApp(
        context: Context,
        resolved: ResolvedCompanionApp,
        onLaunchPwa: (pwaId: String, path: String?) -> Boolean = { _, _ -> false },
    ): Boolean {
        resolved.installedPwaId?.let { pwaId ->
            if (onLaunchPwa(pwaId, null)) return true
        }
        val pkg = resolved.installedPackage ?: return false
        val intent = context.packageManager.getLaunchIntentForPackage(pkg)?.apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        } ?: return false
        return runCatching {
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    fun launchSearch(
        context: Context,
        resolved: ResolvedCompanionApp,
        query: String,
    ): Boolean {
        val uriString = CompanionAppCatalog.buildSearchUri(resolved.spec, query) ?: return false
        val viewIntent = Intent(Intent.ACTION_VIEW, Uri.parse(uriString)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            resolved.installedPackage?.let { setPackage(it) }
        }
        val startedScoped = runCatching {
            context.startActivity(viewIntent)
            true
        }.getOrDefault(false)
        if (startedScoped) return true
        val fallback = Intent(Intent.ACTION_VIEW, Uri.parse(uriString)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            context.startActivity(fallback)
            true
        }.getOrDefault(false)
    }

    fun launchAction(
        context: Context,
        resolved: ResolvedCompanionApp,
        action: CompanionAction,
        onLaunchPwa: (pwaId: String, path: String?) -> Boolean = { _, _ -> false },
        onInternalRoute: (String) -> Boolean = { false },
    ): Boolean {
        action.internalRoute?.takeIf { it.isNotBlank() }?.let { route ->
            if (onInternalRoute(route)) return true
        }
        action.pwaPath?.takeIf { it.isNotBlank() }?.let { path ->
            val pwaId = resolved.installedPwaId
            if (pwaId != null && onLaunchPwa(pwaId, path)) return true
            val baseUrl = resolved.installedPwaUrl?.trimEnd('/')
            if (!baseUrl.isNullOrBlank()) {
                val fullUrl = baseUrl + if (path.startsWith("/")) path else "/$path"
                return openUri(context, fullUrl, null)
            }
        }
        val deepLink = action.deepLinkUri?.takeIf { it.isNotBlank() }
        val intentAction = action.intentAction?.takeIf { it.isNotBlank() }
        if (intentAction != null) {
            val intent = Intent(intentAction).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                if (deepLink != null) data = Uri.parse(deepLink)
                if (intentAction == Intent.ACTION_SEND) type = "text/plain"
                resolved.installedPackage?.let { pkg ->
                    if (!intentAction.startsWith("android.settings.")) setPackage(pkg)
                }
            }
            if (runCatching { context.startActivity(intent); true }.getOrDefault(false)) {
                return true
            }
            if (deepLink != null && openUri(context, deepLink, resolved.installedPackage)) {
                return true
            }
        }
        if (deepLink != null) {
            if (openUri(context, deepLink, resolved.installedPackage)) return true
            if (openUri(context, deepLink, null)) return true
        }
        return launchApp(context, resolved, onLaunchPwa)
    }

    fun openInstallPage(context: Context, spec: CompanionAppSpec): Boolean {
        val url = spec.installUrl?.takeIf { it.isNotBlank() } ?: return false
        return openUri(context, url, null)
    }

    private fun openUri(context: Context, uriString: String, packageName: String?): Boolean {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(uriString)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (!packageName.isNullOrBlank()) setPackage(packageName)
        }
        return runCatching {
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }
}
