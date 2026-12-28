// SPDX-License-Identifier: MIT
package de.faserf.profiles

/**
 * Pure-JVM profile permission and lifecycle rules (child app allowlist bounds,
 * package name validation, and last-adult retention guard).
 */
object ProfilePermissionsCore {
    const val MAX_ALLOWED_APPS: Int = 100
    private val PACKAGE_NAME_REGEX = Regex("^[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z][a-zA-Z0-9_]*)+$")

    fun isValidPackageName(name: String): Boolean =
        name.length in 3..255 && PACKAGE_NAME_REGEX.matches(name)

    fun withChildApp(
        profiles: List<Profile>,
        profileId: String,
        appPackage: String,
        allowed: Boolean,
        packageValidator: (String) -> Boolean = ::isValidPackageName,
    ): List<Profile> {
        require(packageValidator(appPackage)) { "Invalid app package" }
        val target = profiles.firstOrNull { it.id == profileId } ?: error("This profile no longer exists")
        require(target.child) { "App access is configured for child profiles" }
        val apps = target.allowedApps.toMutableSet()
        if (allowed) {
            require(appPackage in apps || apps.size < MAX_ALLOWED_APPS) {
                "Choose up to one hundred allowed apps"
            }
            apps.add(appPackage)
        } else {
            apps.remove(appPackage)
        }
        return profiles.map { if (it.id == profileId) it.copy(allowedApps = apps.toList()) else it }
    }

    /**
     * Removes [profileId] while enforcing that at least one adult profile remains.
     * Returns the remaining profiles and the resolved active profile ID.
     */
    fun withoutProfile(
        profiles: List<Profile>,
        activeProfileId: String,
        profileId: String,
    ): Pair<List<Profile>, String> {
        val remaining = profiles.filterNot { it.id == profileId }
        val fallback = remaining.firstOrNull { !it.child } ?: error("Keep at least one adult profile")
        val selected = activeProfileId.takeIf { id -> remaining.any { it.id == id } } ?: fallback.id
        return remaining to selected
    }
}
