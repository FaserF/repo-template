// SPDX-License-Identifier: MIT
package de.faserf.appstore

/**
 * Source backend responsible for discovering and installing an application.
 */
enum class StoreBackend(val wireName: String, val displayName: String) {
    PLAY_MARKET("play_market", "Google Play"),
    GPLAY_API("gplay_api", "Play Direct (Power-User)"),
    FDROID("fdroid", "F-Droid"),
    GITHUB_RELEASES("github_releases", "GitHub Releases"),
    WINGET("winget", "WinGet"),
    REMOTE_FLEET("remote_fleet", "Remote Fleet"),
    ;

    companion object {
        fun fromWire(value: String?): StoreBackend? =
            entries.firstOrNull { it.wireName.equals(value?.trim(), ignoreCase = true) }
    }
}

/**
 * Authentication mode for the optional power-user [StoreBackend.GPLAY_API] driver.
 */
enum class StoreAuthMode(val wireName: String, val displayName: String) {
    ANONYMOUS_DISPENSER("anonymous", "Anonymous Dispenser"),
    GOOGLE_ACCOUNT("google_account", "Google Account (Vault)"),
    ;

    companion object {
        fun fromWire(value: String?): StoreAuthMode =
            entries.firstOrNull { it.wireName.equals(value?.trim(), ignoreCase = true) }
                ?: ANONYMOUS_DISPENSER
    }
}

/**
 * Target device platform for catalog filtering and installer selection.
 */
enum class StorePlatform(val wireName: String) {
    ANDROID_TV("android_tv"),
    ANDROID_PHONE("android_phone"),
    WINDOWS_DESKTOP("windows_desktop"),
    ;

    companion object {
        fun fromWire(value: String?): StorePlatform? =
            entries.firstOrNull { it.wireName.equals(value?.trim(), ignoreCase = true) }
    }
}

/**
 * Standardized store category for native browsing and shelf grouping.
 */
enum class StoreCategory(val wireName: String, val label: String) {
    STREAMING("streaming", "Streaming"),
    MEDIA("media", "Media & Players"),
    SMART_HOME("smart_home", "Smart Home"),
    MESSAGING("messaging", "Messaging"),
    UTILITIES("utilities", "Utilities"),
    GAMING("gaming", "Gaming"),
    ;

    companion object {
        fun fromWire(value: String?): StoreCategory? =
            entries.firstOrNull { it.wireName.equals(value?.trim(), ignoreCase = true) }
    }
}

/**
 * Normalized app listing returned across Play intents, F-Droid, GitHub Releases,
 * WinGet, and the optional gplayapi power-user driver.
 */
data class StoreAppListing(
    val id: String,
    val title: String,
    val developer: String = "",
    val summary: String = "",
    val description: String = "",
    val backend: StoreBackend,
    val category: StoreCategory = StoreCategory.UTILITIES,
    val platforms: Set<StorePlatform> = setOf(StorePlatform.ANDROID_TV, StorePlatform.ANDROID_PHONE),
    val iconUrl: String? = null,
    val bannerUrl: String? = null,
    val versionName: String = "",
    val versionCode: Long = 0L,
    val installedVersionName: String? = null,
    val installedVersionCode: Long? = null,
    val downloadUrl: String? = null,
    val webUrl: String? = null,
    val githubRepo: String? = null,
    val wingetId: String? = null,
    val sizeBytes: Long = 0L,
    val featured: Boolean = false,
    val rating: Double? = null,
    val offerType: Int = 1,
    val sha256: String? = null,
) {
    val isInstalled: Boolean get() = !installedVersionName.isNullOrBlank() || installedVersionCode != null
    val hasUpdate: Boolean
        get() = isInstalled && when {
            installedVersionCode != null && versionCode > 0L -> versionCode > installedVersionCode
            !installedVersionName.isNullOrBlank() && versionName.isNotBlank() -> isNewerVersion(versionName, installedVersionName)
            else -> false
        }
}

/**
 * Compares candidate and installed version strings using SemVer-aware numeric ordering.
 * Returns true only when [candidate] is strictly newer than [installed].
 */
fun isNewerVersion(candidate: String, installed: String): Boolean {
    val cleanCand = candidate.trim().removePrefix("v").removePrefix("V")
    val cleanInst = installed.trim().removePrefix("v").removePrefix("V")
    if (cleanCand.isEmpty() || cleanInst.isEmpty() || cleanCand == cleanInst) return false
    val (candCore, candPre) = splitVersionCoreAndPre(cleanCand)
    val (instCore, instPre) = splitVersionCoreAndPre(cleanInst)
    val maxLen = maxOf(candCore.size, instCore.size)
    for (i in 0 until maxLen) {
        val c = candCore.getOrElse(i) { 0 }
        val ins = instCore.getOrElse(i) { 0 }
        if (c != ins) return c > ins
    }
    if (candPre == instPre) return false
    if (candPre.isEmpty()) return true
    if (instPre.isEmpty()) return false
    return comparePreRelease(candPre, instPre) > 0
}

private fun splitVersionCoreAndPre(version: String): Pair<List<Int>, String> {
    val noBuild = version.substringBefore('+')
    val coreStr = noBuild.substringBefore('-')
    val preStr = noBuild.substringAfter('-', missingDelimiterValue = "")
    val core = coreStr.split('.').map { it.takeWhile(Char::isDigit).toIntOrNull() ?: 0 }
    return core to preStr
}

private fun comparePreRelease(a: String, b: String): Int {
    val ap = a.split('.')
    val bp = b.split('.')
    val n = minOf(ap.size, bp.size)
    for (i in 0 until n) {
        val ai = ap[i].toIntOrNull()
        val bi = bp[i].toIntOrNull()
        val cmp = when {
            ai != null && bi != null -> ai.compareTo(bi)
            ai != null -> -1
            bi != null -> 1
            else -> ap[i].compareTo(bp[i], ignoreCase = true)
        }
        if (cmp != 0) return cmp
    }
    return ap.size.compareTo(bp.size)
}

/**
 * Request describing an install or update action triggered locally or via remote relay.
 */
data class InstallRequest(
    val appId: String,
    val backend: StoreBackend,
    val title: String = appId,
    val versionCode: Long = 0L,
    val versionName: String = "",
    val downloadUrl: String? = null,
    val wingetId: String? = null,
    val targetDeviceId: String? = null,
    val preferSilent: Boolean = true,
    val offerType: Int = 1,
    val expectedSha256: String? = null,
)

/**
 * Lifecycle status for an install or update operation.
 */
enum class InstallState(val wireName: String) {
    PENDING("pending"),
    DOWNLOADING("downloading"),
    INSTALLING("installing"),
    LAUNCHED_EXTERNAL("launched_external"),
    COMPLETED("completed"),
    FAILED("failed"),
    BLOCKED_TOS("blocked_tos"),
    UNSUPPORTED("unsupported"),
    ;

    companion object {
        fun fromWire(value: String?): InstallState =
            entries.firstOrNull { it.wireName.equals(value?.trim(), ignoreCase = true) } ?: FAILED
    }
}

/**
 * Structured outcome or progress update for an [InstallRequest].
 */
data class InstallStatus(
    val appId: String,
    val backend: StoreBackend,
    val state: InstallState,
    val message: String = "",
    val progressPct: Int = 0,
    val methodUsed: String = "",
)

/**
 * Runtime configuration passed to store backends.
 */
data class AppStoreConfig(
    val enablePlayIntents: Boolean = true,
    val enableFdroid: Boolean = true,
    val enableGithubReleases: Boolean = true,
    val enableGplayApi: Boolean = false,
    val gplayApiTosAccepted: Boolean = false,
    val gplayApiAuthMode: StoreAuthMode = StoreAuthMode.ANONYMOUS_DISPENSER,
    val preferSilentInstaller: Boolean = true,
    val enableWingetDesktop: Boolean = true,
    val fdroidRepoUrl: String = "https://f-droid.org",
    val auroraDispenserUrl: String = "https://auroraoss.com/api/auth",
) {
    val isGplayApiPermitted: Boolean
        get() = enableGplayApi && gplayApiTosAccepted
}

/**
 * Information about an installed package audited via the host OS.
 */
data class InstalledPackageInfo(
    val packageName: String,
    val label: String,
    val versionName: String,
    val versionCode: Long,
    val installerPackage: String? = null,
    val isSystemApp: Boolean = false,
) {
    val isPlayManaged: Boolean
        get() = installerPackage == "com.android.vending"
}

/**
 * Available update record linking an installed app with a newer store listing.
 */
data class StoreUpdateNotice(
    val appId: String,
    val title: String,
    val backend: StoreBackend,
    val currentVersion: String,
    val availableVersion: String,
    val detail: String = "",
    val downloadUrl: String? = null,
)
