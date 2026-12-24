package de.faserf.videobridge

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.util.Log

/**
 * Discovers installed video backends, enforces the 4-tier priority hierarchy,
 * extracts YouTube video IDs, and reports raw app packages to hide from the Launcher grid.
 */
object VideoBridgeResolver {
    private const val TAG = "VideoBridgeResolver"
    private const val YOUTUBE_PROBE_URL = "https://www.youtube.com/watch?v=dQw4w9WgXcQ"
    private const val PREF_AUTO = "auto"

    private val RAW_ID_REGEX = Regex("^[A-Za-z0-9_-]{11}$")
    private val WATCH_ID_REGEX = Regex("[?&]v=([A-Za-z0-9_-]{11})")
    private val PATH_ID_REGEX = Regex(
        "(?:youtu\\.be/|youtube\\.com/(?:shorts|embed|live|v)/|vnd\\.youtube:(?://)?)([A-Za-z0-9_-]{11})",
        RegexOption.IGNORE_CASE,
    )

    private val BROWSER_MARKERS = listOf(
        "chrome",
        "firefox",
        "mozilla",
        "opera",
        "brave",
        "edge",
        "duckduckgo",
        "kiwi",
        "sbrowser",
        "webview",
        "browser",
        "vivaldi",
        "yandex",
    )

    fun classifyPackage(packageName: String): VideoBackendTier? {
        val normalized = packageName.trim()
        if (normalized.isEmpty()) return null
        val lower = normalized.lowercase()
        return when {
            normalized in VideoBridgePackages.SMARTTUBE_PACKAGES -> VideoBackendTier.SMARTTUBE
            normalized in VideoBridgePackages.MORPHE_YOUTUBE_PACKAGES -> VideoBackendTier.MORPHE_YOUTUBE
            normalized in VideoBridgePackages.REVANCED_YOUTUBE_PACKAGES -> VideoBackendTier.REVANCED_YOUTUBE
            normalized in VideoBridgePackages.NEWPIPE_FAMILY_PACKAGES -> VideoBackendTier.NEWPIPE_FAMILY
            normalized in VideoBridgePackages.OFFICIAL_YOUTUBE_PACKAGES -> VideoBackendTier.OFFICIAL_YOUTUBE
            VideoBridgePackages.MORPHE_TOKENS.any { lower.contains(it) } &&
                !lower.contains("music") -> VideoBackendTier.MORPHE_YOUTUBE
            VideoBridgePackages.REVANCED_TOKENS.any { lower.contains(it) } &&
                !lower.contains("music") -> VideoBackendTier.REVANCED_YOUTUBE
            else -> null
        }
    }

    fun isLikelyBrowserPackage(packageName: String): Boolean {
        val lower = packageName.lowercase()
        return BROWSER_MARKERS.any { lower.contains(it) }
    }

    fun buildInstalledCandidates(
        installedVideoPackages: Collection<String>,
        dynamicViewHandlers: Collection<String> = emptyList(),
        searchAuthorities: Map<String, String?> = emptyMap(),
    ): List<InstalledVideoBackend> {
        val uniquePackages = linkedSetOf<String>()
        installedVideoPackages.forEach { if (it.isNotBlank()) uniquePackages.add(it.trim()) }
        dynamicViewHandlers.forEach { pkg ->
            val trimmed = pkg.trim()
            if (trimmed.isNotEmpty() && !isLikelyBrowserPackage(trimmed)) {
                val tier = classifyPackage(trimmed)
                if (tier == VideoBackendTier.MORPHE_YOUTUBE || tier == VideoBackendTier.REVANCED_YOUTUBE) {
                    uniquePackages.add(trimmed)
                }
            }
        }
        return uniquePackages.mapNotNull { pkg ->
            val tier = classifyPackage(pkg) ?: return@mapNotNull null
            val isTv = pkg in VideoBridgePackages.TV_VARIANT_PACKAGES
            val label = when {
                tier == VideoBackendTier.SMARTTUBE && pkg.contains("beta") -> "SmartTube Beta"
                pkg == "InfinityLoop1309.NewPipeEnhanced" -> "NewPipe Enhanced"
                pkg == "org.polymorphicshade.tubular" -> "Tubular"
                pkg == "com.github.libretube" -> "LibreTube"
                tier == VideoBackendTier.OFFICIAL_YOUTUBE && pkg.endsWith(".tvkids") -> "YouTube Kids TV"
                tier == VideoBackendTier.OFFICIAL_YOUTUBE && isTv -> "YouTube TV"
                else -> tier.displayName
            }
            InstalledVideoBackend(
                tier = tier,
                packageName = pkg,
                displayLabel = label,
                searchAuthority = searchAuthorities[pkg],
                supportsFinishOnEnded = tier.supportsFinishOnEnded,
                supportsChannelsRefresh = tier.supportsChannelsRefresh,
                isTvVariant = isTv,
            )
        }.sortedWith(
            compareBy<InstalledVideoBackend> { it.tier.priority }
                .thenBy { canonicalIndex(it.tier, it.packageName) }
                .thenByDescending { it.isTvVariant }
                .thenBy { it.packageName },
        )
    }

    fun rankAndSelect(
        installed: List<InstalledVideoBackend>,
        preferredTierOrPkg: String = PREF_AUTO,
    ): InstalledVideoBackend? {
        if (installed.isEmpty()) return null
        val sorted = installed.sortedWith(
            compareBy<InstalledVideoBackend> { it.tier.priority }
                .thenBy { canonicalIndex(it.tier, it.packageName) }
                .thenByDescending { it.isTvVariant }
                .thenBy { it.packageName },
        )
        val pref = preferredTierOrPkg.trim()
        if (pref.isEmpty() || pref.equals(PREF_AUTO, ignoreCase = true)) {
            return sorted.first()
        }
        sorted.firstOrNull { it.packageName.equals(pref, ignoreCase = true) }?.let { return it }
        val targetTier = parseTierAlias(pref)
        if (targetTier != null) {
            sorted.firstOrNull { it.tier == targetTier }?.let { return it }
        }
        return sorted.first()
    }

    fun extractYouTubeVideoId(urlOrId: String?): String? {
        val raw = urlOrId?.trim().orEmpty()
        if (raw.isEmpty()) return null
        if (RAW_ID_REGEX.matches(raw)) return raw
        WATCH_ID_REGEX.find(raw)?.groupValues?.getOrNull(1)?.let { return it }
        PATH_ID_REGEX.find(raw)?.groupValues?.getOrNull(1)?.let { return it }
        return null
    }

    fun managedPackagesToHide(
        installedPackages: Collection<String>,
        includeMusicApps: Boolean = true,
    ): Set<String> {
        val result = linkedSetOf<String>()
        installedPackages.forEach { pkg ->
            val trimmed = pkg.trim()
            if (trimmed.isEmpty()) return@forEach
            val lower = trimmed.lowercase()
            if (classifyPackage(trimmed) != null) {
                result.add(trimmed)
            } else if (includeMusicApps) {
                val isMusicPkg = trimmed in VideoBridgePackages.MUSIC_PACKAGES ||
                    (lower.contains("music") && (
                        VideoBridgePackages.MORPHE_TOKENS.any { lower.contains(it) } ||
                            VideoBridgePackages.REVANCED_TOKENS.any { lower.contains(it) }
                        ))
                if (isMusicPkg) result.add(trimmed)
            }
        }
        return result
    }

    fun discoverInstalledBackends(context: Context): List<InstalledVideoBackend> {
        val pm = context.packageManager
        val knownInstalled = VideoBridgePackages.ALL_VIDEO_PACKAGES.filter { isPackageInstalled(pm, it) }
        val dynamicHandlers = queryDynamicYouTubeHandlers(pm)
        val searchAuthorities = mutableMapOf<String, String?>()
        (knownInstalled + dynamicHandlers).distinct().forEach { pkg ->
            if (classifyPackage(pkg)?.supportsSearchProvider == true) {
                searchAuthorities[pkg] = findSearchAuthority(pm, pkg)
            }
        }
        return buildInstalledCandidates(knownInstalled, dynamicHandlers, searchAuthorities)
    }

    fun resolveActiveBackend(
        context: Context,
        preferredTierOrPkg: String = PREF_AUTO,
    ): InstalledVideoBackend? = rankAndSelect(discoverInstalledBackends(context), preferredTierOrPkg)

    fun managedPackagesToHide(
        context: Context,
        includeMusicApps: Boolean = true,
    ): Set<String> {
        val discovered = discoverInstalledBackends(context).map { it.packageName }
        val musicInstalled = if (includeMusicApps) {
            VideoBridgePackages.MUSIC_PACKAGES.filter { isPackageInstalled(context.packageManager, it) }
        } else {
            emptyList()
        }
        return managedPackagesToHide(discovered + musicInstalled, includeMusicApps = includeMusicApps)
    }

    fun findSearchAuthority(pm: PackageManager, packageName: String): String? {
        return try {
            val info = getPackageInfoCompat(pm, packageName, PackageManager.GET_PROVIDERS)
            val providers = info?.providers.orEmpty().filter {
                it.enabled && it.exported && !it.authority.isNullOrBlank()
            }
            val exact = providers.firstOrNull {
                it.name.orEmpty().contains("VideoContentProvider", ignoreCase = true)
            }
            val fallback = providers.firstOrNull {
                val auth = it.authority.orEmpty().lowercase()
                auth.contains("video") || auth.contains("search")
            }
            (exact ?: fallback)?.authority?.substringBefore(';')?.trim()?.ifEmpty { null }
        } catch (e: PackageManager.NameNotFoundException) {
            Log.d(TAG, "Package not found when resolving search provider: $packageName", e)
            null
        } catch (e: RuntimeException) {
            Log.w(TAG, "Failed to inspect providers for $packageName", e)
            null
        }
    }

    fun findSectionActivity(
        pm: PackageManager,
        packageName: String,
        kind: VideoFeedKind,
    ): String? {
        val simpleName = VideoBridgePackages.SECTION_ACTIVITY_SIMPLE_NAMES[kind] ?: return null
        return try {
            val info = getPackageInfoCompat(pm, packageName, PackageManager.GET_ACTIVITIES)
            info?.activities.orEmpty()
                .firstOrNull { it.enabled && it.exported && it.name.orEmpty().endsWith(".$simpleName") }
                ?.name
        } catch (e: PackageManager.NameNotFoundException) {
            Log.d(TAG, "Package not found when resolving section activity: $packageName", e)
            null
        } catch (e: RuntimeException) {
            Log.w(TAG, "Failed to inspect activities for $packageName", e)
            null
        }
    }

    private fun canonicalIndex(tier: VideoBackendTier, packageName: String): Int {
        val list = VideoBridgePackages.packagesForTier(tier)
        val idx = list.indexOf(packageName)
        return if (idx >= 0) idx else list.size
    }

    private fun parseTierAlias(pref: String): VideoBackendTier? = when (pref.uppercase()) {
        "SMARTTUBE", "TIER1", "TIER_1" -> VideoBackendTier.SMARTTUBE
        "MORPHE_YOUTUBE", "MORPHE", "TIER2", "TIER_2" -> VideoBackendTier.MORPHE_YOUTUBE
        "REVANCED_YOUTUBE", "REVANCED", "RVX", "VANCED", "TIER3", "TIER_3" -> VideoBackendTier.REVANCED_YOUTUBE
        "NEWPIPE_FAMILY", "NEWPIPE", "TUBULAR", "LIBRETUBE", "TIER4", "TIER_4" -> VideoBackendTier.NEWPIPE_FAMILY
        "OFFICIAL_YOUTUBE", "OFFICIAL", "YOUTUBE", "TIER5", "TIER_5" -> VideoBackendTier.OFFICIAL_YOUTUBE
        else -> null
    }

    private fun isPackageInstalled(pm: PackageManager, packageName: String): Boolean {
        return try {
            getPackageInfoCompat(pm, packageName, 0) != null
        } catch (e: PackageManager.NameNotFoundException) {
            false
        } catch (e: RuntimeException) {
            Log.w(TAG, "Failed checking package availability for $packageName", e)
            false
        }
    }

    private fun queryDynamicYouTubeHandlers(pm: PackageManager): List<String> {
        return try {
            val probe = Intent(Intent.ACTION_VIEW, Uri.parse(YOUTUBE_PROBE_URL))
            val resolved = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.queryIntentActivities(probe, PackageManager.ResolveInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.queryIntentActivities(probe, 0)
            }
            resolved.mapNotNull { it.activityInfo?.packageName }
                .filter { !isLikelyBrowserPackage(it) }
                .distinct()
        } catch (e: RuntimeException) {
            Log.w(TAG, "Dynamic YouTube handler query failed", e)
            emptyList()
        }
    }

    private fun getPackageInfoCompat(
        pm: PackageManager,
        packageName: String,
        flags: Int,
    ): PackageInfo? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(flags.toLong()))
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(packageName, flags)
        }
    }
}
