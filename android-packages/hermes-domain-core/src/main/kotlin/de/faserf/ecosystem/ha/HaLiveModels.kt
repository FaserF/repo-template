// SPDX-License-Identifier: MIT
package de.faserf.ecosystem.ha

/** Filtered Home Assistant entity model shared across TV Home tab, Smart Feed & Automations. */
data class HaLiveEntity(
    val entityId: String,
    val domain: String,
    val name: String,
    val state: String,
    val detail: String,
    val brightness: Int = -1,
    val currentTemp: String = "",
    val areaName: String = "",
    val targetTemp: Double? = null,
    val coverPosition: Int = -1,
    val mediaTitle: String = "",
    val isMuted: Boolean = false,
    val hiddenBy: String = "",
    val disabledBy: String = "",
    val entityCategory: String = "",
    val restored: Boolean = false,
    val groupMembers: List<String> = emptyList(),
    val isOnOffOnly: Boolean = false,
)

data class HaLiveSnapshot(
    val entities: List<HaLiveEntity> = emptyList(),
    val isConnected: Boolean = false,
    val isSyncing: Boolean = false,
    val fromCache: Boolean = false,
    val lastUpdatedMs: Long = 0L,
    val error: String? = null,
)
