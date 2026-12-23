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
            packageName = "de.codefactor.at4klauncher",
            description = "Minimalist 4K Android TV launcher.",
        ),
        TvLauncherPreset(
            id = "monet",
            name = "Monet TV Launcher",
            packageName = "com.monet.tvlauncher",
            description = "Dynamic Material color-themed home screen.",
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

    suspend fun switchLauncher(
        transport: TvTransport,
        preset: TvLauncherPreset,
        disableStockLauncher: Boolean = false,
    ): LauncherSwitchResult {
        if (preset.isBuiltInRestore) {
            return restoreBuiltInHome(transport)
        }
        if (!verifyHomeResolves(transport, preset.packageName)) {
            return LauncherSwitchResult(
                targetPackage = preset.packageName,
                succeeded = false,
                message = "Target launcher ${preset.name} is not installed or does not declare a HOME activity. Stock launcher left enabled.",
            )
        }
        val setHome = transport.shell("cmd package set-home-activity ${preset.packageName}")
        val ok = setHome.isSuccess && !setHome.getOrNull()?.combined.orEmpty().contains("Error", ignoreCase = true)
        if (!ok) {
            return LauncherSwitchResult(
                targetPackage = preset.packageName,
                succeeded = false,
                message = setHome.getOrNull()?.combined ?: setHome.exceptionOrNull()?.message.orEmpty(),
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
            message = "Default Home switched to ${preset.name}.",
            accessibilityPromptRecommended = preset.supportsAccessibilityOverride,
        )
    }

    suspend fun restoreBuiltInHome(transport: TvTransport): LauncherSwitchResult {
        var restored: String? = null
        for (stock in STOCK_LAUNCHERS) {
            val enable = transport.shell("pm enable --user 0 $stock")
            if (enable.isSuccess && verifyHomeResolves(transport, stock)) {
                transport.shell("cmd package set-home-activity $stock")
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

    suspend fun openAccessibilitySettings(transport: TvTransport): Result<Unit> =
        transport.shell("am start -a android.settings.ACCESSIBILITY_SETTINGS").map { Unit }

    companion object {
        const val STOCK_GOOGLE_TV_LAUNCHER = "com.google.android.apps.tv.launcherx"
        val STOCK_LAUNCHERS = listOf(
            "com.google.android.apps.tv.launcherx",
            "com.google.android.tvlauncher",
            "com.amazon.tv.launcher",
        )
    }
}
