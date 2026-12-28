// SPDX-License-Identifier: MIT
package de.faserf.search

import de.faserf.ecosystem.ha.HaLiveEntity
import de.faserf.ecosystem.ha.HaLiveServiceActions
import java.util.Locale

/**
 * Shared Home Assistant noise filter used across Android Phone, Android TV, and Desktop.
 * Blocks restored/disabled/hidden/user-excluded entities and auto-hides technical/infra
 * `switch` entities (e.g., `Infisical (prod:/homeassistant...)`, update/reboot/backup/sync)
 * unless the user explicitly queries `/ha` or enables `includeTechnical`.
 */
object HaEntityNoiseFilter {
    val TECHNICAL_SWITCH_TOKENS: Set<String> = setOf(
        "infisical",
        "update",
        "auto_update",
        "pre_release",
        "pre-release",
        "firmware",
        "reboot",
        "restart",
        "backup",
        "sync",
        "debug",
        "telemetry",
        "diagnostic",
        "watchdog",
        "heartbeat",
        "healthcheck",
        "docker",
        "container",
        "addon",
        "add-on",
        "supervisor",
        "hassio",
        "permit_join",
        "identify",
        "child_lock",
        "led_indicator",
        "beta",
        "webhook",
        "api_token",
    )

    private val TECHNICAL_PATH_MARKERS = listOf(":/", "prod:", "staging:", "dev:")
    private val TOKEN_SPLIT = Regex("[^a-z0-9äöüß_]+")

    fun isTechnicalSwitch(entity: HaLiveEntity): Boolean {
        if (entity.domain != "switch") return false
        val nameLower = entity.name.lowercase(Locale.ROOT)
        val idLower = entity.entityId.lowercase(Locale.ROOT)
        if (TECHNICAL_PATH_MARKERS.any { nameLower.contains(it) }) return true
        val combined = "$nameLower $idLower"
        return TECHNICAL_SWITCH_TOKENS.any { token ->
            if ('_' in token || '-' in token) {
                combined.contains(token)
            } else {
                TOKEN_SPLIT.split(combined).any { part ->
                    part == token || (part.contains('_') && part.split('_').contains(token))
                }
            }
        }
    }

    fun filterSearchable(
        entities: List<HaLiveEntity>,
        excludedPatterns: Set<String> = emptySet(),
        includeTechnical: Boolean = false,
        includeScenesAndScripts: Boolean = true,
    ): List<HaLiveEntity> = entities.filter { entity ->
        val domainAllowed = entity.domain in HaLiveServiceActions.INTERACTIVE_DEVICE_DOMAINS ||
            (includeScenesAndScripts && (entity.domain == "scene" || entity.domain == "script"))
        if (!domainAllowed) return@filter false
        // Strict HA Registry parity: hidden, disabled, restored, config, and diagnostic entities NEVER appear in search.
        if (entity.restored || entity.disabledBy.isNotBlank() || entity.hiddenBy.isNotBlank()) return@filter false
        val cat = entity.entityCategory.lowercase(Locale.ROOT)
        if (cat == "config" || cat == "diagnostic") return@filter false
        if (HaLiveServiceActions.matchesExclusionPattern(entity.entityId, excludedPatterns)) return@filter false
        if (!includeTechnical && isTechnicalSwitch(entity)) return@filter false
        true
    }
}
