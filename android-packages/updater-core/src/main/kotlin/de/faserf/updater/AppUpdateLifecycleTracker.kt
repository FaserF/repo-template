// SPDX-License-Identifier: MIT
package de.faserf.updater

/**
 * Pure JVM-testable startup lifecycle classification determining whether to show
 * Initial Setup, silently migrate existing users, or show the App Updated modal.
 */
sealed interface AppLaunchEvent {
    data object FirstInstall : AppLaunchEvent
    data object ExistingUserMigration : AppLaunchEvent
    data class AppUpdated(val previousVersion: String, val currentVersion: String) : AppLaunchEvent
    data object NormalLaunch : AppLaunchEvent
}

object AppUpdateLifecycleTracker {
    fun evaluate(
        lastSeenVersion: String?,
        currentVersion: String,
        setupCompleted: Boolean,
        hasExistingUserConfig: Boolean,
    ): AppLaunchEvent {
        val prevNorm = normalizeVersion(lastSeenVersion)
        val curNorm = normalizeVersion(currentVersion)
        if (prevNorm == null) {
            return if (setupCompleted || hasExistingUserConfig) {
                AppLaunchEvent.ExistingUserMigration
            } else {
                AppLaunchEvent.FirstInstall
            }
        }
        if (curNorm != null && VersionPrecedence.isNewer(curNorm, prevNorm)) {
            return AppLaunchEvent.AppUpdated(
                previousVersion = lastSeenVersion!!.trim().removePrefix("v"),
                currentVersion = currentVersion.trim().removePrefix("v"),
            )
        }
        return AppLaunchEvent.NormalLaunch
    }

    private fun normalizeVersion(raw: String?): String? =
        raw?.trim()?.removePrefix("v")?.removePrefix("V")?.takeIf { it.isNotEmpty() }
}
