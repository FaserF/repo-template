// SPDX-License-Identifier: MIT
package de.faserf.appstore

/**
 * Contract implemented by each store backend driver (Play Market intents,
 * optional gplayapi power-user, F-Droid, GitHub Releases, WinGet, or Remote Fleet).
 */
interface AppStoreBackendDriver {
    val backend: StoreBackend
    val isAvailable: Boolean

    suspend fun search(query: String, limit: Int = 20): List<StoreAppListing>
    suspend fun featured(category: StoreCategory? = null, limit: Int = 20): List<StoreAppListing>
    suspend fun details(appId: String): StoreAppListing?
    suspend fun checkUpdates(installed: List<InstalledPackageInfo>): List<StoreUpdateNotice>
    suspend fun requestInstall(request: InstallRequest): InstallStatus
}
