// SPDX-License-Identifier: MIT
package de.faserf.agy.model

/**
 * Execution and relay modes shared across `faserf-agy-suite`, Android, Desktop, and Web UIs.
 * Canonical SSoT: `shared/agy/execution-modes.json`.
 */
enum class AgyExecutionMode(
    val id: String,
    val slashPrefix: String,
    val labelEn: String,
    val labelDe: String,
    val category: String = "core",
) {
    STANDARD("standard", "", "Standard", "Standard", "core"),
    PLAN("plan", "/plan", "Plan", "Plan", "planning"),
    SUITE_PLAN("suite-plan", "/suite-plan", "Suite Plan", "Suite-Plan", "planning"),
    GRILL_ME("grill-me", "/grill-me", "Grill Me", "Interview", "planning"),
    FSWARM("fswarm", "/fswarm", "FSwarm", "FSwarm", "orchestration"),
    SWARM_REVIEW("swarm-review", "/swarm-review", "Swarm Review", "Swarm-Review", "review"),
    UI_REVIEW("ui-review", "/swarm-review ui", "UI/UX Review", "UI/UX-Review", "review"),
    DEEP_SHARDED("deep-sharded", "/deep-review", "Deep Sharded", "Tief-Sharded", "review"),
    BUG_FIX("bug-fix", "/bug-fix", "Bug Fix", "Fehlerbehebung", "execution"),
    INVESTIGATE("investigate", "/investigate", "Investigate", "Analyse", "execution"),
    BOOST("boost", "/boost", "Boost", "Boost", "orchestration"),
    TEAMWORK("teamwork", "/teamwork", "Teamwork", "Teamwork", "orchestration"),
    GOAL("goal", "/goal", "Goal", "Ziel", "orchestration"),
    RELAY_OMNIROUTE("relay-omniroute", "/relay-omniroute", "Relay: OmniRoute", "Relay: OmniRoute", "relay"),
    RELAY_AGX("relay-agx", "/relay-agx", "Relay: AGX", "Relay: AGX", "relay"),
    RELAY_PASEO("relay-paseo", "/relay-paseo", "Relay: Paseo", "Relay: Paseo", "relay");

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
        private val ALIASES: Map<String, AgyExecutionMode> = mapOf(
            "deep-review" to DEEP_SHARDED,
            "ui-ux-review" to UI_REVIEW,
        )

        fun fromId(raw: String?): AgyExecutionMode {
            val norm = raw?.trim()?.lowercase()?.replace('_', '-').orEmpty()
            ALIASES[norm]?.let { return it }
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
            if (norm == "auto" || norm == "none") return OFF
            return entries.firstOrNull { it.id == norm } ?: OFF
        }
    }
}

/**
 * Persisted Hub execution mode and relay fallback configuration (`/api/agy/modes`).
 */
data class AgyModesConfig(
    val defaultMode: AgyExecutionMode = AgyExecutionMode.STANDARD,
    val relayFallback: AgyRelayFallback = AgyRelayFallback.OFF,
    val swarmReviewModes: List<String> = emptyList(),
)
