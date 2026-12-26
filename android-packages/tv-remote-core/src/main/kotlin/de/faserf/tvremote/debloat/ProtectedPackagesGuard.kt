// SPDX-License-Identifier: MIT
package de.faserf.tvremote.debloat

/**
 * Immutable safety guard preventing disable/uninstall of essential Android TV, system, boot,
 * Wi-Fi, WebView, input, store, and FaserF packages.
 * Remote `protected.json` entries can ONLY add protection/reasons, never remove built-in guards.
 */
class ProtectedPackagesGuard(
    remoteProtected: Map<String, String> = emptyMap(),
) {
    private val merged: Map<String, String> = buildMap {
        // Remote entries added first so built-in immutable reasons always take precedence.
        remoteProtected.forEach { (pkg, reason) ->
            val cleaned = pkg.trim()
            if (cleaned.isNotEmpty()) put(cleaned, reason.ifBlank { "system" })
        }
        HARDCODED_PROTECTED.forEach { (pkg, reason) ->
            put(pkg, reason)
        }
    }

    fun isProtected(
        packageName: String,
        homePackages: Set<String> = emptySet(),
        isUserApp: Boolean = false,
    ): Boolean = protectionReason(packageName, homePackages, isUserApp) != null

    fun protectionReason(
        packageName: String,
        homePackages: Set<String> = emptySet(),
        isUserApp: Boolean = false,
    ): String? {
        val pkg = packageName.trim()
        if (pkg.isEmpty()) return "system"
        if (pkg in homePackages) return "home_screen"
        if (IMMUTABLE_PREFIXES.any { pkg.startsWith(it) }) return "faserf_core"
        HARDCODED_PROTECTED[pkg]?.let { return it }
        if (CORE_RE.matches(pkg) && !CORE_OK_RE.matches(pkg)) return "system"
        val lower = pkg.lowercase()
        PATTERN_GUARDS.firstOrNull { (frag, reason) ->
            lower.contains(frag) && !(isUserApp && reason == "home_screen")
        }?.let { return it.second }
        if (UPDATER_RE.containsMatchIn(lower)) return "updates"
        merged[pkg]?.let { return it }
        return null
    }

    fun withAdditionalProtected(extra: Map<String, String>): ProtectedPackagesGuard =
        ProtectedPackagesGuard(merged + extra)

    fun allProtectedPackages(): Map<String, String> = merged

    companion object {
        private val IMMUTABLE_PREFIXES = listOf(
            "de.faserf.",
            "de.fabiseitz.",
        )

        private val CORE_RE = Regex(
            "android|com\\.android\\.systemui|com\\.android\\.shell|com\\.android\\.phone|" +
                "com\\.(google\\.)?android\\.(permissioncontroller|packageinstaller|ext\\.services|ext\\.shared|modulemetadata)|" +
                "com\\.google\\.android\\.overlay\\.modules.*|com\\.(google\\.)?android\\.providers\\..*",
        )
        private val CORE_OK_RE = Regex("com\\.android\\.providers\\.(calendar|contacts|userdictionary|blockednumber)")
        private val UPDATER_RE = Regex("updat|upgrad|(^|\\.)(f|usb|remote|auth)?ota(\\.|$)|otaupdat")

        private val PATTERN_GUARDS: List<Pair<String, String>> = listOf(
            "launcher" to "home_screen",
            "networkstack" to "system",
            "com.android.wifi" to "system",
            "com.google.android.wifi" to "system",
            "wifi.resources" to "system",
            "connectivity" to "system",
            "trichromelibrary" to "system",
            "inputmethod" to "keyboard",
            "keyboard" to "keyboard",
            ".ime" to "keyboard",
            "inputdevices" to "keyboard",
            "tvinput" to "tv_inputs_remote",
            "tv.input" to "tv_inputs_remote",
            "hdmi" to "tv_inputs_remote",
            "tuner" to "tv_inputs_remote",
            "bluetooth" to "tv_inputs_remote",
            "remote" to "tv_inputs_remote",
            "rcu" to "tv_inputs_remote",
            "setupwizard" to "setup_wizard",
            "setupwraith" to "setup_wizard",
            "bootwizard" to "setup_wizard",
            "provision" to "setup_wizard",
        )

        val HARDCODED_PROTECTED: Map<String, String> = mapOf(
            "android" to "system",
            "com.android.systemui" to "system",
            "com.android.shell" to "system",
            "com.android.settings" to "settings",
            "com.android.tv.settings" to "settings",
            "com.android.providers.settings" to "settings",
            "com.android.packageinstaller" to "system",
            "com.google.android.packageinstaller" to "system",
            "com.android.permissioncontroller" to "system",
            "com.google.android.permissioncontroller" to "system",
            "com.android.networkstack" to "system",
            "com.google.android.networkstack" to "system",
            "com.android.wifi.resources" to "system",
            "com.android.bluetooth" to "tv_inputs_remote",
            "com.android.keychain" to "system",
            "com.android.certinstaller" to "system",
            "com.android.externalstorage" to "system",
            "com.android.documentsui" to "system",
            "com.android.providers.media" to "system",
            "com.android.providers.media.module" to "system",
            "com.android.providers.tv" to "tv_inputs_remote",
            "com.android.inputdevices" to "keyboard",
            "com.android.inputmethod.latin" to "keyboard",
            "com.google.android.inputmethod.latin" to "keyboard",
            "com.google.android.webview" to "system",
            "com.android.webview" to "system",
            "com.google.android.gms" to "play_services",
            "com.google.android.gsf" to "play_services",
            "com.android.vending" to "play_services",
            "com.google.android.setupwizard" to "setup_wizard",
            "com.google.android.tungsten.setupwraith" to "setup_wizard",
            "com.google.android.tvlauncher" to "system",
            "com.google.android.apps.tv.launcherx" to "system",
            "com.amazon.venezia" to "play_services",
            "com.amazon.tv.settings.v2" to "settings",
            "com.amazon.tv.launcher" to "system",
            "com.amazon.device.software.ota" to "updates",
            "com.google.android.factoryota" to "updates",
            "de.fabiseitz.launcher" to "faserf_core",
            "de.faserf.tvremote" to "faserf_core",
            "de.faserf.mediahub" to "faserf_core",
        )
    }
}
