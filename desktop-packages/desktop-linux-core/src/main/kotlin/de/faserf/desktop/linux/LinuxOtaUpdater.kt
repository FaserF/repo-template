// SPDX-License-Identifier: MIT
package de.faserf.desktop.linux

data class LinuxOtaStatus(
    val launcherUpdateAvailable: Boolean = false,
    val osUpdatesCount: Int = 0,
    val upgradablePackages: List<String> = emptyList(),
    val summary: String = "Up to date",
) {
    val hasAnyUpdate: Boolean get() = launcherUpdateAvailable || osUpdatesCount > 0
}

/**
 * Unified Linux OTA update adapter querying the APT repository (Launcher + Debian OS packages)
 * via the strictly allow-listed `cevlon-os-helper`, deferring installation during active playback.
 */
class LinuxOtaUpdater(
    private val systemControl: LinuxSystemControl = LinuxSystemControl(),
    private val launcherPackageName: String = "cevlon-launcher",
) {
    fun checkUpdates(): LinuxOtaStatus {
        val res = systemControl.executeHelper("ota-check")
        if (res.exitCode != 0) {
            return LinuxOtaStatus(summary = res.stderr.ifBlank { "Unable to check OS updates" })
        }
        return parseAptUpgradable(res.stdout, launcherPackageName)
    }

    fun applyUpdates(isPlaybackActive: () -> Boolean): CommandResult {
        if (isPlaybackActive()) {
            return CommandResult(11, "", "Deferred until active media playback stops.")
        }
        return systemControl.executeHelper("ota-upgrade")
    }

    internal fun parseAptUpgradable(stdout: String, launcherPkg: String): LinuxOtaStatus {
        val pkgs = stdout.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("Listing") && it.contains('/') }
            .map { it.substringBefore('/').trim() }
            .distinct()
            .toList()
        val hasLauncher = pkgs.any { it.equals(launcherPkg, ignoreCase = true) || it.startsWith("cevlon-", ignoreCase = true) }
        val summary = when {
            pkgs.isEmpty() -> "System & Launcher are up to date"
            hasLauncher -> "Launcher + ${pkgs.size} package update(s) ready"
            else -> "${pkgs.size} OS security/package update(s) ready"
        }
        return LinuxOtaStatus(
            launcherUpdateAvailable = hasLauncher,
            osUpdatesCount = pkgs.size,
            upgradablePackages = pkgs,
            summary = summary,
        )
    }
}
