// SPDX-License-Identifier: MIT
package de.faserf.tvremote.apps

import de.faserf.tvremote.debloat.DebloatEngine
import de.faserf.tvremote.debloat.ProtectedPackagesGuard
import de.faserf.tvremote.transport.TvTransport

data class TvAppInfo(
    val packageName: String,
    val label: String,
    val isUserApp: Boolean,
    val isDisabled: Boolean = false,
    val isRunning: Boolean = false,
    val versionName: String = "",
    val versionCode: Long = 0L,
)

/**
 * Installed & running app manager for TV devices:
 * search, open/launch, force-stop, confirmed `-3` user app uninstall, and Play Store / Fire Appstore links.
 */
class TvAppsManager(
    private val guard: ProtectedPackagesGuard = ProtectedPackagesGuard(),
) {
    suspend fun listApps(transport: TvTransport): Result<List<TvAppInfo>> {
        val allRes = transport.shell("pm list packages").getOrElse { return Result.failure(it) }
        val userSet = transport.shell("pm list packages -3")
            .map { DebloatEngine.parsePackageLines(it.stdout) }
            .getOrDefault(emptySet())
        val disabledSet = transport.shell("pm list packages -d")
            .map { DebloatEngine.parsePackageLines(it.stdout) }
            .getOrDefault(emptySet())
        val runningRaw = transport.shell("ps -A -o NAME 2>/dev/null").getOrNull()?.stdout.orEmpty()
        val runningSet = runningRaw.lineSequence().map { it.trim() }.filter { it.contains(".") }.toSet()

        val apps = DebloatEngine.parsePackageLines(allRes.stdout).sorted().map { pkg ->
            TvAppInfo(
                packageName = pkg,
                label = formatAppLabel(pkg),
                isUserApp = userSet.contains(pkg),
                isDisabled = disabledSet.contains(pkg),
                isRunning = runningSet.contains(pkg),
            )
        }
        return Result.success(apps)
    }

    fun filterApps(apps: List<TvAppInfo>, query: String, runningOnly: Boolean = false, userOnly: Boolean = false): List<TvAppInfo> {
        val q = query.trim().lowercase()
        return apps.filter { app ->
            (!runningOnly || app.isRunning) &&
                (!userOnly || app.isUserApp) &&
                (q.isEmpty() || app.label.lowercase().contains(q) || app.packageName.lowercase().contains(q))
        }
    }

    suspend fun launchApp(transport: TvTransport, packageName: String): Result<Unit> =
        transport.shell("monkey -p ${packageName.trim()} -c android.intent.category.LEANBACK_LAUNCHER 1 || monkey -p ${packageName.trim()} 1")
            .map { Unit }

    suspend fun forceStop(transport: TvTransport, packageName: String): Result<Unit> =
        transport.shell("am force-stop ${packageName.trim()}").map { Unit }

    suspend fun uninstallUserApp(
        transport: TvTransport,
        app: TvAppInfo,
        confirmedByUser: Boolean,
    ): Result<Unit> {
        if (guard.isProtected(app.packageName)) {
            return Result.failure(IllegalArgumentException("Protected package cannot be uninstalled: ${app.packageName}"))
        }
        if (!app.isUserApp) {
            return Result.failure(IllegalArgumentException("Built-in app cannot be uninstalled; use Disable instead."))
        }
        if (!confirmedByUser) {
            return Result.failure(IllegalStateException("User confirmation required before uninstalling ${app.packageName}."))
        }
        return transport.shell("pm uninstall --user 0 ${app.packageName}").mapCatching { res ->
            if (!res.combined.contains("Success", ignoreCase = true)) {
                error("Uninstall failed: ${res.combined}")
            }
        }
    }

    suspend fun openInStore(transport: TvTransport, packageName: String, isFireTv: Boolean = false): Result<Unit> {
        val uri = if (isFireTv) {
            "amzn://apps/android?p=${packageName.trim()}"
        } else {
            "market://details?id=${packageName.trim()}"
        }
        return transport.shell("am start -a android.intent.action.VIEW -d \"$uri\"").map { Unit }
    }

    suspend fun readInstalledVersionCode(transport: TvTransport, packageName: String): Result<Long?> =
        transport.shell("dumpsys package ${packageName.trim()} | grep -m1 versionCode=").map { res ->
            Regex("""versionCode=(\d+)""").find(res.stdout)?.groupValues?.get(1)?.toLongOrNull()
        }

    companion object {
        fun formatAppLabel(packageName: String): String =
            packageName.substringAfterLast(".")
                .replace("_", " ")
                .replaceFirstChar { it.uppercaseChar() }
    }
}
