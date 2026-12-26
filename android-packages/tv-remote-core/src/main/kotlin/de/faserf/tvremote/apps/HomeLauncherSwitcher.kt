// SPDX-License-Identifier: MIT
package de.faserf.tvremote.apps

import de.faserf.tvremote.transport.TvTransport

data class TvLauncherPreset(
    val id: String,
    val name: String,
    val packageName: String,
    val description: String,
    val expectedSignatureHint: String = "",
    val supportsAccessibilityOverride: Boolean = false,
    val isBuiltInRestore: Boolean = false,
)

data class LauncherSwitchResult(
    val targetPackage: String,
    val succeeded: Boolean,
    val message: String,
    val accessibilityPromptRecommended: Boolean = false,
)

/**
 * Safe TV Home Launcher switcher.
 * Prioritizes FaserF Smart Home Launcher (`de.fabiseitz.launcher`) first, verifies HOME intent
 * resolution BEFORE disabling any stock launcher, and includes metadata for signature verification
 * and optional Accessibility button-remap prompts.
 */
class HomeLauncherSwitcher {
    val presets: List<TvLauncherPreset> = listOf(
        TvLauncherPreset(
            id = "faserf",
            name = "FaserF Smart Home Launcher",
            packageName = "de.fabiseitz.launcher",
            description = "Unified FaserF TV home with Media Hub, Hermes & Remote built in.",
            expectedSignatureHint = "faserf-release",
            supportsAccessibilityOverride = true,
        ),
        TvLauncherPreset(
            id = "projectivy",
            name = "Projectivy Launcher",
            packageName = "com.spocky.projengmenu",
            description = "Customizable ad-free launcher with Accessibility Home button hook.",
            supportsAccessibilityOverride = true,
        ),
        TvLauncherPreset(
            id = "flauncher",
            name = "FLauncher",
            packageName = "me.efesser.flauncher",
            description = "Lightweight open-source Flutter TV launcher.",
        ),
        TvLauncherPreset(
            id = "at4k",
            name = "AT4K Launcher",
            packageName = "com.overdevs.at4k",
            description = "Minimalist 4K Android TV launcher.",
            supportsAccessibilityOverride = true,
        ),
        TvLauncherPreset(
            id = "monet",
            name = "Monet TV Launcher",
            packageName = "com.klevico.monet",
            description = "Dynamic Material color-themed home screen.",
            supportsAccessibilityOverride = true,
        ),
        TvLauncherPreset(
            id = "restore_builtin",
            name = "Restore built-in Home",
            packageName = STOCK_GOOGLE_TV_LAUNCHER,
            description = "Re-enables the factory Google TV / Android TV Home launcher.",
            isBuiltInRestore = true,
        ),
    )

    suspend fun verifyHomeResolves(transport: TvTransport, packageName: String): Boolean {
        val res = transport.shell(
            "cmd package query-activities -a android.intent.action.MAIN -c android.intent.category.HOME",
        ).getOrNull() ?: return false
        return res.stdout.contains(packageName, ignoreCase = true)
    }

    suspend fun readSigningHint(transport: TvTransport, packageName: String): String =
        transport.shell("dumpsys package $packageName | grep -m2 signatures:")
            .getOrNull()?.stdout?.trim().orEmpty()

    suspend fun queryCurrentHomePackage(transport: TvTransport): String? {
        val res = transport.shell(
            "cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME",
        ).getOrNull()?.stdout.orEmpty()
        return parseComponentPackage(res)
    }

    suspend fun resolveHomeComponent(transport: TvTransport, packageName: String): String? {
        val res = transport.shell(
            "cmd package query-activities --brief -a android.intent.action.MAIN -c android.intent.category.HOME",
        ).getOrNull()?.stdout.orEmpty()
        return findHomeComponentForPackage(res, packageName)
    }

    suspend fun switchLauncher(
        transport: TvTransport,
        preset: TvLauncherPreset,
        disableStockLauncher: Boolean = false,
    ): LauncherSwitchResult {
        if (preset.isBuiltInRestore) {
            return restoreBuiltInHome(transport)
        }
        val component = resolveHomeComponent(transport, preset.packageName)
        if (component == null) {
            return LauncherSwitchResult(
                targetPackage = preset.packageName,
                succeeded = false,
                message = "Target launcher ${preset.name} is not installed or does not declare a HOME activity. Stock launcher left enabled.",
            )
        }
        val previousHome = queryCurrentHomePackage(transport)
        val setHome = transport.shell("cmd package set-home-activity $component")
        val ok = setHome.isSuccess && !setHome.getOrNull()?.combined.orEmpty().contains("Error", ignoreCase = true)
        if (!ok) {
            return LauncherSwitchResult(
                targetPackage = preset.packageName,
                succeeded = false,
                message = setHome.getOrNull()?.combined ?: setHome.exceptionOrNull()?.message.orEmpty(),
            )
        }
        // Rollback guard: verify new Home resolves properly before optionally disabling stock launcher.
        val verified = queryCurrentHomePackage(transport)
        if (verified != null && !verified.equals(preset.packageName, ignoreCase = true)) {
            if (previousHome != null) {
                resolveHomeComponent(transport, previousHome)?.let { transport.shell("cmd package set-home-activity $it") }
            }
            return LauncherSwitchResult(
                targetPackage = preset.packageName,
                succeeded = false,
                message = "OS kept $verified as Home; reverted safely.",
                accessibilityPromptRecommended = preset.supportsAccessibilityOverride,
            )
        }
        if (disableStockLauncher) {
            STOCK_LAUNCHERS.filter { it != preset.packageName }.forEach { stock ->
                transport.shell("pm disable-user --user 0 $stock")
            }
        }
        return LauncherSwitchResult(
            targetPackage = preset.packageName,
            succeeded = true,
            message = "Default Home switched to ${preset.name} ($component).",
            accessibilityPromptRecommended = preset.supportsAccessibilityOverride,
        )
    }

    suspend fun restoreBuiltInHome(transport: TvTransport): LauncherSwitchResult {
        var restored: String? = null
        for (stock in STOCK_LAUNCHERS) {
            val enable = transport.shell("pm enable --user 0 $stock")
            val comp = resolveHomeComponent(transport, stock)
            if (enable.isSuccess && comp != null) {
                transport.shell("cmd package set-home-activity $comp")
                restored = stock
                break
            }
        }
        return if (restored != null) {
            LauncherSwitchResult(restored, true, "Restored built-in Home ($restored).")
        } else {
            LauncherSwitchResult(STOCK_GOOGLE_TV_LAUNCHER, false, "Could not locate a factory HOME launcher.")
        }
    }

    /** 1-tap helper: installs an APK/bundle for SmartHome Launcher and switches default Home with rollback guard. */
    suspend fun installAndSetSmartHomeDefault(
        transport: TvTransport,
        apkFile: java.io.File,
        installer: ApkBundleInstaller = ApkBundleInstaller(),
        onProgress: (Float) -> Unit = {},
    ): LauncherSwitchResult {
        val inspection = installer.inspectBundle(apkFile).getOrElse { err ->
            return LauncherSwitchResult(SMARTHOME_LAUNCHER_PACKAGE, false, "Invalid launcher APK: ${err.message}")
        }
        val installRes = installer.installFile(transport, apkFile, inspection, allowDowngrade = false, onProgress = onProgress)
        if (installRes.isFailure) {
            return LauncherSwitchResult(
                SMARTHOME_LAUNCHER_PACKAGE,
                false,
                "Install failed: ${installRes.exceptionOrNull()?.message}",
            )
        }
        return switchLauncher(transport, presets.first { it.id == "faserf" })
    }

    suspend fun openAccessibilitySettings(transport: TvTransport): Result<Unit> =
        transport.shell("am start -a android.settings.ACCESSIBILITY_SETTINGS").map { Unit }

    companion object {
        const val SMARTHOME_LAUNCHER_PACKAGE = "de.fabiseitz.launcher"
        const val STOCK_GOOGLE_TV_LAUNCHER = "com.google.android.apps.tv.launcherx"
        val STOCK_LAUNCHERS = listOf(
            "com.google.android.apps.tv.launcherx",
            "com.google.android.tvlauncher",
            "com.amazon.tv.launcher",
        )

        private val COMPONENT_RE = Regex("""([A-Za-z][A-Za-z0-9_.]*/[A-Za-z0-9_.$]+)""")

        fun parseComponentPackage(output: String): String? =
            COMPONENT_RE.findAll(output).map { it.groupValues[1].substringBefore("/") }.lastOrNull()

        fun findHomeComponentForPackage(output: String, packageName: String): String? {
            val target = packageName.trim()
            return COMPONENT_RE.findAll(output)
                .map { it.groupValues[1] }
                .firstOrNull { it.substringBefore("/").equals(target, ignoreCase = true) }
        }
    }
}
