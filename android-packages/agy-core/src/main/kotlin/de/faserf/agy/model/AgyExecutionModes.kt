// SPDX-License-Identifier: MIT
package de.faserf.agy.model

/**
 * Execution and relay modes shared across `faserf-agy-suite`, Android, Desktop, and Web UIs.
 */
enum class AgyExecutionMode(
    val id: String,
    val slashPrefix: String,
    val labelEn: String,
    val labelDe: String,
) {
    STANDARD("standard", "", "Standard", "Standard"),
    PLAN("plan", "/plan", "Plan", "Plan"),
    FSWARM("fswarm", "/fswarm", "FSwarm", "FSwarm"),
    SWARM_REVIEW("swarm-review", "/swarm-review", "Swarm Review", "Swarm-Review"),
    DEEP_SHARDED("deep-sharded", "/deep-review", "Deep Sharded", "Tief-Sharded"),
    GOAL("goal", "/goal", "Goal", "Ziel"),
    RELAY_OMNIROUTE("relay-omniroute", "/relay-omniroute", "Relay: OmniRoute", "Relay: OmniRoute"),
    RELAY_AGX("relay-agx", "/relay-agx", "Relay: AGX", "Relay: AGX"),
    RELAY_PASEO("relay-paseo", "/relay-paseo", "Relay: Paseo", "Relay: Paseo");

    fun label(lang: String): String =
        if (lang.startsWith("de", ignoreCase = true)) labelDe else labelEn

    /**
     * Prepends [slashPrefix] cleanly without double-prefixing prompts that already start with `/`.
     */
    fun formatPrompt(rawPrompt: String): String {
        val clean = rawPrompt.trim()
        if (slashPrefix.isEmpty()) return clean
        if (clean.isEmpty()) return slashPrefix
        if (clean.startsWith("/")) return clean
        return "$slashPrefix $clean"
    }

    companion object {
        fun fromId(raw: String?): AgyExecutionMode {
            val norm = raw?.trim()?.lowercase().orEmpty()
            return entries.firstOrNull { it.id == norm } ?: STANDARD
        }
    }
}

/**
 * Emergency quota fallback relay target aligned with `faserf-agy-suite` `modules.relay.mode`.
 */
enum class AgyRelayFallback(val id: String) {
    OFF("off"),
    OMNIROUTE("omniroute"),
    AGX("agx"),
    PASEO("paseo");

    companion object {
        fun fromId(raw: String?): AgyRelayFallback {
            val norm = raw?.trim()?.lowercase().orEmpty()
            return entries.firstOrNull { it.id == norm } ?: OFF
        }
    }
}
