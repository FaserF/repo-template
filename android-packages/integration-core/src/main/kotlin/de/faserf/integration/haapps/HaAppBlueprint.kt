// SPDX-License-Identifier: MIT
package de.faserf.integration.haapps

import de.faserf.integration.IntegrationMetric
import de.faserf.integration.companion.CompanionCategory

/** Backing UI/data strategy for a modular Home Assistant / PWA app. */
enum class HaAppSource(val wireName: String, val label: String) {
    HA_PANEL("ha_panel", "HA Panel"),
    HA_INGRESS("ha_ingress", "HA Ingress"),
    HA_NATIVE_ONLY("ha_native_only", "HA Entities Only"),
    PWA_WITH_HA_SENSORS("pwa_with_ha_sensors", "PWA + HA Sensors");

    companion object {
        fun fromWire(value: String?): HaAppSource =
            entries.firstOrNull { it.wireName.equals(value?.trim(), ignoreCase = true) || it.name.equals(value?.trim(), ignoreCase = true) }
                ?: HA_PANEL
    }
}

/** Declares which Home Assistant entities populate an app's native KPI cards. */
data class HaEntityMapping(
    val entityPrefix: String = "",
    val explicitEntityIds: List<String> = emptyList(),
    val domainFilter: Set<String> = emptySet(),
    val maxKpis: Int = 6,
)

/** Quick service call surfaced on an app's Native Overview screen. */
data class HaAppServiceAction(
    val id: String,
    val label: String,
    val domain: String,
    val service: String,
    val entityId: String = "",
    val iconKey: String = "bolt",
)

/** Declarative blueprint for any HA Ingress, HA Custom Panel, HA Native, or PWA-backed app. */
data class HaAppBlueprint(
    val id: String,
    val title: String,
    val subtitle: String,
    val category: CompanionCategory,
    val source: HaAppSource,
    val iconKey: String,
    val haPanelPath: String? = null,
    val ingressSlug: String? = null,
    val entityMapping: HaEntityMapping = HaEntityMapping(),
    val serviceActions: List<HaAppServiceAction> = emptyList(),
    val pwaKeywords: List<String> = emptyList(),
    val isUserDefined: Boolean = false,
)

/** Live KPI + control snapshot rendered by the Native-First Hybrid Shell. */
data class HaAppLiveSnapshot(
    val blueprint: HaAppBlueprint,
    val kpis: List<IntegrationMetric>,
    val controls: List<HaAppServiceAction>,
    val webUrl: String?,
    val isOnline: Boolean,
)
