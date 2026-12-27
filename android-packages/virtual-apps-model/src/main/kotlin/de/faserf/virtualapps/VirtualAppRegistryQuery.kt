// SPDX-License-Identifier: MIT
package de.faserf.virtualapps

/** Extracted query and availability resolution helpers for [VirtualAppRegistry]. */
internal object VirtualAppRegistryQuery {
    fun resolveAvailability(
        app: VirtualAppManifest,
        availableCapabilities: Set<String>,
        isOnline: Boolean,
    ): VirtualAppAvailability {
        val required = app.requiredCapability
        if (required != null && availableCapabilities.none { it.equals(required, ignoreCase = true) }) {
            return VirtualAppAvailability.MissingCapability(
                capability = required,
                reason = "Requires '$required' capability on the connected host",
            )
        }
        if (!isOnline && !app.supportsOffline) {
            return VirtualAppAvailability.OfflineLimited(
                reason = "Requires an active connection to the connected host",
            )
        }
        if (!isOnline) {
            return VirtualAppAvailability.OfflineLimited(
                reason = "Offline cache active — queued actions sync when online",
            )
        }
        return VirtualAppAvailability.Available
    }

    fun search(
        apps: List<VirtualAppManifest>,
        query: String,
    ): List<VirtualAppManifest> {
        val clean = query.trim().lowercase()
        return apps.filter { app ->
            clean.isEmpty() ||
                app.title.lowercase().contains(clean) ||
                app.subtitle.lowercase().contains(clean) ||
                app.id.lowercase().contains(clean)
        }
    }
}
