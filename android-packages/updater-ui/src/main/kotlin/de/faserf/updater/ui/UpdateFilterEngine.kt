// SPDX-License-Identifier: MIT
package de.faserf.updater.ui

import de.faserf.updater.DetectionState
import de.faserf.updater.ManagedUpdateItem
import de.faserf.updater.UpdateCategory

enum class UpdateStatusFilter(val label: String) {
    ALL("All"),
    AVAILABLE("Available"),
    IN_PROGRESS("In Progress"),
}

data class UpdateFilterState(
    val selectedDeviceId: String = DEVICE_THIS,
    val selectedCategory: UpdateCategory? = null,
    val statusFilter: UpdateStatusFilter = UpdateStatusFilter.ALL,
    val searchQuery: String = "",
    val showAllHaUpToDate: Boolean = false,
) {
    companion object {
        const val DEVICE_THIS = "__this__"
        const val DEVICE_ALL = "__all__"
    }
}

data class PartitionedUpdates(
    val active: List<ManagedUpdateItem>,
    val undetected: List<ManagedUpdateItem>,
    val availableCount: Int,
    val hiddenHaUpToDateCount: Int,
    val devices: List<Pair<String, String>>,
)

/**
 * Pure-JVM filtering, Smart Fleet Grouping, and bottom grey-out partitioning
 * shared by both Phone M3 Expressive and Google TV 2-pane Update UIs.
 */
object UpdateFilterEngine {
    fun filterAndPartition(
        items: List<ManagedUpdateItem>,
        localDeviceId: String,
        filter: UpdateFilterState,
    ): PartitionedUpdates {
        val deviceList = items
            .map { it.deviceId to it.deviceName.ifBlank { it.deviceId } }
            .distinctBy { it.first }
            .sortedWith(compareBy({ it.first != localDeviceId }, { it.second.lowercase() }))

        val q = filter.searchQuery.trim().lowercase()
        val scopedByDevice = items.filter { item ->
            when (filter.selectedDeviceId) {
                UpdateFilterState.DEVICE_THIS -> item.deviceId == localDeviceId
                UpdateFilterState.DEVICE_ALL -> true
                else -> item.deviceId == filter.selectedDeviceId
            }
        }

        val availableCount = scopedByDevice.count { it.isDetected() && it.hasUpdate }
        var hiddenHaCount = 0

        val filtered = scopedByDevice.filter { item ->
            if (filter.selectedCategory != null && item.category != filter.selectedCategory) {
                return@filter false
            }
            val matchesStatus = when (filter.statusFilter) {
                UpdateStatusFilter.ALL -> true
                UpdateStatusFilter.AVAILABLE -> item.isDetected() && item.hasUpdate
                UpdateStatusFilter.IN_PROGRESS -> item.isInProgress()
            }
            if (!matchesStatus) return@filter false

            if (q.isNotBlank()) {
                val hay = "${item.title} ${item.subtitle} ${item.packageName} ${item.sourceLabel} ${item.deviceName} ${item.fleetGroup}".lowercase()
                if (!hay.contains(q)) return@filter false
            }

            // Smart Fleet Grouping: hide up-to-date non-core HA entities unless toggled or searched
            if (item.category == UpdateCategory.FLEET_HA &&
                !item.hasUpdate &&
                !item.isInProgress() &&
                !filter.showAllHaUpToDate &&
                q.isBlank() &&
                filter.selectedCategory != UpdateCategory.FLEET_HA
            ) {
                hiddenHaCount += 1
                return@filter false
            }
            true
        }

        val (detected, undetected) = filtered.partition { it.detectionState == DetectionState.DETECTED }
        val sortedActive = detected.sortedWith(
            compareByDescending<ManagedUpdateItem> { it.isInProgress() }
                .thenByDescending { it.hasUpdate }
                .thenBy { it.category.ordinal }
                .thenBy { it.title.lowercase() },
        )
        val sortedUndetected = undetected.sortedWith(
            compareBy<ManagedUpdateItem> { it.detectionState.ordinal }
                .thenBy { it.title.lowercase() },
        )
        return PartitionedUpdates(
            active = sortedActive,
            undetected = sortedUndetected,
            availableCount = availableCount,
            hiddenHaUpToDateCount = hiddenHaCount,
            devices = deviceList,
        )
    }
}
