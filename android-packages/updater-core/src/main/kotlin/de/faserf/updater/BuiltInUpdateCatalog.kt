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
    val category: UpdateCategory,
    val sourceLabel: String,
    val sourceRef: String,
    val packageCandidates: List<String> = emptyList(),
    val assetHint: String? = null,
    val isSplitCapable: Boolean = false,
    val tvOnlyHint: Boolean = false,
    val canInstallWhenMissing: Boolean = false,
)

/**
 * Declarative registry of all 13 built-in update targets centralized in repo-template.
 * Zero private domains, tokens, or personal hostnames are included.
 */
object BuiltInUpdateCatalog {
    const val ID_LAUNCHER = "launcher"
    const val ID_REVERA_PLUGINS = "revera_plugins"
    const val ID_SYSTEM_OS = "system_os"
    const val ID_PLAY_SYSTEM = "play_system"
    const val ID_PLAY_STORE_APP = "play_store_app"
    const val ID_PLAY_STORE_APPS = "play_store_apps"
    const val ID_MORPHE_MANAGER = "morphe_manager"
    const val ID_MICROG_RE = "microg_re"
    const val ID_EDEN = "eden"
    const val ID_ANTIGRAVITY = "antigravity"
    const val ID_REVERA_OFFICIAL = "revera_official"
    const val ID_SMARTTUBE = "smarttube"

    val PKG_PLAY_STORE = "com.android.vending"
    val PKG_PLAY_SYSTEM = "com.google.android.modulemetadata"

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
            category = UpdateCategory.SYSTEM_AND_PLAY,
            sourceLabel = "GitHub",
            sourceRef = "FaserF/smarthome-launcher",
            canInstallWhenMissing = false,
        ),
        BuiltInUpdateSpec(
            id = ID_SYSTEM_OS,
            title = "System OS",
            subtitle = "Android / Android TV OTA & security patch",
            kind = UpdateTargetKind.SYSTEM_OS,
            category = UpdateCategory.SYSTEM_AND_PLAY,
            sourceLabel = "Android OTA",
            sourceRef = "android.settings.SYSTEM_UPDATE_SETTINGS",
        ),
        BuiltInUpdateSpec(
            id = ID_PLAY_SYSTEM,
            title = "Google Play System Updates",
            subtitle = "Project Mainline modules",
            kind = UpdateTargetKind.PLAY_SYSTEM,
            category = UpdateCategory.SYSTEM_AND_PLAY,
            sourceLabel = "Mainline",
            sourceRef = "android.settings.MODULE_UPDATE_SETTINGS",
            packageCandidates = listOf(PKG_PLAY_SYSTEM),
        ),
        BuiltInUpdateSpec(
            id = ID_PLAY_STORE_APP,
            title = "Google Play Store",
            subtitle = "Play Store client version",
            kind = UpdateTargetKind.PLAY_STORE_APP,
            category = UpdateCategory.SYSTEM_AND_PLAY,
            sourceLabel = "APKMirror / Play",
            sourceRef = "google-inc/google-play-store",
            packageCandidates = listOf(PKG_PLAY_STORE),
        ),
        BuiltInUpdateSpec(
            id = ID_PLAY_STORE_APPS,
            title = "Play Store App Updates",
            subtitle = "All apps managed by Google Play",
            kind = UpdateTargetKind.PLAY_STORE_APPS,
            category = UpdateCategory.SYSTEM_AND_PLAY,
            sourceLabel = "Play Store",
            sourceRef = "market://myapps",
            packageCandidates = listOf(PKG_PLAY_STORE),
        ),
        BuiltInUpdateSpec(
            id = ID_REVERA_PLUGINS,
            title = "Revera Plugins",
            subtitle = "Media Hub server-side extensions",
            kind = UpdateTargetKind.REVERA_PLUGINS,
            category = UpdateCategory.APPS,
            sourceLabel = "Media Hub API",
            sourceRef = "/api/extensions",
        ),
        BuiltInUpdateSpec(
            id = ID_REVERA_OFFICIAL,
            title = "Revera Official",
            subtitle = "Official Revera Android / TV app",
            kind = UpdateTargetKind.GITHUB_APP,
            category = UpdateCategory.APPS,
            sourceLabel = "GitHub",
            sourceRef = "caruno-git/Revera",
            packageCandidates = listOf("app.revera.dev", "app.revera"),
            canInstallWhenMissing = true,
        ),
        BuiltInUpdateSpec(
            id = ID_MICROG_RE,
            title = "MicroG RE",
            subtitle = "GmsCore companion for Morphe / patched apps",
            kind = UpdateTargetKind.GITHUB_APP,
            category = UpdateCategory.MORPHE,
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
            category = UpdateCategory.MORPHE,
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
            category = UpdateCategory.APPS,
            sourceLabel = "Forgejo",
            sourceRef = "https://git.eden-emu.dev/eden-emu/eden",
            packageCandidates = listOf("dev.eden.eden_emulator"),
            canInstallWhenMissing = true,
        ),
        BuiltInUpdateSpec(
            id = ID_ANTIGRAVITY,
            title = "Google Antigravity",
            subtitle = "Split-APK update via APKMirror / Store",
            kind = UpdateTargetKind.STORE_APP,
            category = UpdateCategory.APPS,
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
            category = UpdateCategory.APPS,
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
