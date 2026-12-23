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

    fun isProtected(packageName: String): Boolean {
        val pkg = packageName.trim()
        if (pkg.isEmpty()) return true
        if (merged.containsKey(pkg)) return true
        return IMMUTABLE_PREFIXES.any { pkg.startsWith(it) }
    }

    fun protectionReason(packageName: String): String? {
        val pkg = packageName.trim()
        merged[pkg]?.let { return it }
        if (pkg.startsWith("de.faserf.") || pkg.startsWith("de.fabiseitz.")) return "faserf_core"
        if (pkg.startsWith("com.android.systemui") || pkg.startsWith("android")) return "system"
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
