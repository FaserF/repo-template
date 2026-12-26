// SPDX-License-Identifier: MIT
package de.faserf.updater

/**
 * Canonical specification for a built-in managed update target across Android Phone & TV.
 */
data class BuiltInUpdateSpec(
    val id: String,
    val title: String,
    val subtitle: String,
    val kind: UpdateTargetKind,
    val categoryId: String,
    val categoryLabel: String = UpdateCategoryIds.defaultLabel(categoryId),
    val sourceLabel: String,
    val sourceRef: String,
    val packageCandidates: List<String> = emptyList(),
    val assetHint: String? = null,
    val isSplitCapable: Boolean = false,
    val tvOnlyHint: Boolean = false,
    val canInstallWhenMissing: Boolean = false,
)

/**
 * Declarative registry of built-in update targets centralized in repo-template.
 * Zero private domains, tokens, or personal hostnames are included.
 */
object BuiltInUpdateCatalog {
    const val ID_LAUNCHER = "launcher"
    const val ID_LAUNCHER_PLUGINS = "launcher_plugins"
    const val ID_SYSTEM_OS = "system_os"
    const val ID_PLAY_SYSTEM = "play_system"
    const val ID_PLAY_STORE_APP = "play_store_app"
    const val ID_PLAY_STORE_APPS = "play_store_apps"
    const val ID_AURORA_STORE = "aurora_store"
    const val ID_MORPHE_MANAGER = "morphe_manager"
    const val ID_MICROG_RE = "microg_re"
    const val ID_EDEN = "eden"
    const val ID_ANTIGRAVITY = "antigravity"
    const val ID_SMARTTUBE = "smarttube"

    const val PKG_PLAY_STORE = "com.android.vending"
    const val PKG_PLAY_SYSTEM = "com.google.android.modulemetadata"
    const val PKG_AURORA_STORE = "com.aurora.store"

    val KNOWN_MORPHE_APPS: Map<String, Pair<String, String>> = mapOf(
        "youtube" to ("YouTube (Morphe)" to "app.morphe.android.youtube"),
        "youtube-music" to ("YouTube Music (Morphe)" to "app.morphe.android.apps.youtube.music"),
        "reddit" to ("Reddit (Morphe)" to "com.reddit.frontpage"),
        "soundcloud" to ("SoundCloud (Morphe)" to "com.soundcloud.android"),
        "google-photos" to ("Google Photos (Morphe)" to "app.morphe.android.apps.photos"),
    )

    val specs: List<BuiltInUpdateSpec> = listOf(
        BuiltInUpdateSpec(
            id = ID_LAUNCHER,
            title = "Smart Home Launcher",
            subtitle = "Self-update from GitHub Releases",
            kind = UpdateTargetKind.LAUNCHER,
            categoryId = UpdateCategoryIds.SYSTEM_PLAY,
            sourceLabel = "GitHub",
            sourceRef = "FaserF/smarthome-launcher",
            canInstallWhenMissing = false,
        ),
        BuiltInUpdateSpec(
            id = ID_SYSTEM_OS,
            title = "System OS",
            subtitle = "Android / Android TV OTA & security patch",
            kind = UpdateTargetKind.SYSTEM_OS,
            categoryId = UpdateCategoryIds.SYSTEM_PLAY,
            sourceLabel = "Android OTA",
            sourceRef = "android.settings.SYSTEM_UPDATE_SETTINGS",
        ),
        BuiltInUpdateSpec(
            id = ID_PLAY_SYSTEM,
            title = "Google Play System Updates",
            subtitle = "Project Mainline modules",
            kind = UpdateTargetKind.PLAY_SYSTEM,
            categoryId = UpdateCategoryIds.SYSTEM_PLAY,
            sourceLabel = "Mainline",
            sourceRef = "android.settings.MODULE_UPDATE_SETTINGS",
            packageCandidates = listOf(PKG_PLAY_SYSTEM),
        ),
        BuiltInUpdateSpec(
            id = ID_PLAY_STORE_APP,
            title = "Google Play Store",
            subtitle = "Play Store client version",
            kind = UpdateTargetKind.PLAY_STORE_APP,
            categoryId = UpdateCategoryIds.SYSTEM_PLAY,
            sourceLabel = "APKMirror / Play",
            sourceRef = "google-inc/google-play-store",
            packageCandidates = listOf(PKG_PLAY_STORE),
        ),
        BuiltInUpdateSpec(
            id = ID_PLAY_STORE_APPS,
            title = "Play Store App Updates",
            subtitle = "All apps managed by Google Play",
            kind = UpdateTargetKind.PLAY_STORE_APPS,
            categoryId = UpdateCategoryIds.SYSTEM_PLAY,
            sourceLabel = "Play Store",
            sourceRef = "market://myapps",
            packageCandidates = listOf(PKG_PLAY_STORE),
        ),
        BuiltInUpdateSpec(
            id = ID_AURORA_STORE,
            title = "Aurora Store",
            subtitle = "Anonymous Play Store client & app updates",
            kind = UpdateTargetKind.AURORA_STORE,
            categoryId = UpdateCategoryIds.SYSTEM_PLAY,
            sourceLabel = "Aurora Store",
            sourceRef = "com.aurora.store",
            packageCandidates = listOf(PKG_AURORA_STORE),
        ),
        BuiltInUpdateSpec(
            id = ID_LAUNCHER_PLUGINS,
            title = "Launcher & Audio Plugins",
            subtitle = "Media Hub & Launcher server-side extensions",
            kind = UpdateTargetKind.LAUNCHER_PLUGINS,
            categoryId = UpdateCategoryIds.PLUGINS,
            sourceLabel = "Media Hub API",
            sourceRef = "/api/extensions",
        ),
        BuiltInUpdateSpec(
            id = ID_MICROG_RE,
            title = "MicroG RE",
            subtitle = "GmsCore companion for Morphe / patched apps",
            kind = UpdateTargetKind.GITHUB_APP,
            categoryId = UpdateCategoryIds.MORPHE,
            sourceLabel = "GitHub",
            sourceRef = "MorpheApp/MicroG-RE",
            packageCandidates = listOf("app.revanced.android.gms", "app.morphe.android.gms"),
            canInstallWhenMissing = true,
        ),
        BuiltInUpdateSpec(
            id = ID_MORPHE_MANAGER,
            title = "Morphe Manager",
            subtitle = "Morphe APK patcher & manager",
            kind = UpdateTargetKind.GITHUB_APP,
            categoryId = UpdateCategoryIds.MORPHE,
            sourceLabel = "GitHub",
            sourceRef = "MorpheApp/morphe-manager",
            packageCandidates = listOf("app.morphe.manager"),
            canInstallWhenMissing = true,
        ),
        BuiltInUpdateSpec(
            id = ID_EDEN,
            title = "Eden Emulator",
            subtitle = "Switch emulator from official Forgejo releases",
            kind = UpdateTargetKind.FORGEJO_APP,
            categoryId = UpdateCategoryIds.APPS,
            sourceLabel = "Forgejo",
            sourceRef = "https://git.eden-emu.dev/eden-emu/eden",
            packageCandidates = listOf("dev.eden.eden_emulator"),
            canInstallWhenMissing = true,
        ),
        BuiltInUpdateSpec(
            id = ID_ANTIGRAVITY,
            title = "Google Antigravity",
            subtitle = "Manual Split-APK monitoring via APKMirror / Store",
            kind = UpdateTargetKind.STORE_APP,
            categoryId = UpdateCategoryIds.APPS,
            sourceLabel = "APKMirror / Store",
            sourceRef = "google-inc/google-antigravity",
            packageCandidates = listOf("com.google.android.apps.antigravity"),
            isSplitCapable = true,
            canInstallWhenMissing = true,
        ),
        BuiltInUpdateSpec(
            id = ID_SMARTTUBE,
            title = "SmartTube",
            subtitle = "YouTube client for Android TV",
            kind = UpdateTargetKind.GITHUB_APP,
            categoryId = UpdateCategoryIds.APPS,
            sourceLabel = "GitHub",
            sourceRef = "yuliskov/SmartTube",
            packageCandidates = listOf(
                "com.teamsmarttube.videomanager.tv",
                "org.smarttube.stable",
                "org.smarttube.beta",
                "com.liskovsoft.smarttubetv.beta",
                "com.liskovsoft.smarttubetv",
            ),
            assetHint = "smarttube",
            tvOnlyHint = true,
            canInstallWhenMissing = true,
        ),
    )

    fun byId(id: String): BuiltInUpdateSpec? = specs.firstOrNull { it.id == id }
}
