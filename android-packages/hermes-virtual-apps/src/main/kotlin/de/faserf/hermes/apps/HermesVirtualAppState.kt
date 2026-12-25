// SPDX-License-Identifier: MIT
package de.faserf.hermes.apps

import androidx.compose.runtime.Composable
import de.faserf.designsystem.glass.FaserfGlassTier
import de.faserf.ecosystem.hermes.HermesCapabilities
import de.faserf.ecosystem.hermes.HermesDomainClient
import de.faserf.ecosystem.hermes.HermesEnergyPolicy
import de.faserf.virtualapps.VirtualAppManifest
import de.faserf.virtualapps.VirtualAppRegistry

/** Canonical identifiers for all 13 native adaptive Hermes Virtual Apps. */
enum class HermesVirtualAppId(
    val id: String,
    val title: String,
    val subtitle: String,
    val requiredCapability: String? = null,
    val aliases: List<String> = emptyList(),
) {
    CHATS("chats", "Chats", "Specialist threads & synced messages"),
    MONITOR("monitor", "Monitor", "Fleet health, containers & schedules", aliases = listOf("control_center")),
    AGY("agy", "Agents", "Antigravity fleet, chat, quota & Android node", requiredCapability = "home_assistant", aliases = listOf("agy_headless", "agents", "antigravity")),
    AUTOMATIONS("automations", "Automations", "Routines, scenes & timers"),
    NEWS("news", "News & Briefings", "Category feed, Reader & daily briefing", aliases = listOf("briefings_news")),
    CODING_FLEET("coding_fleet", "Code Agents", "Paseo sessions & PR checks", requiredCapability = "paseo"),
    TEAM_AGORA("team_agora", "Team Agora", "Specialists, Council & Kanban", aliases = listOf("agora")),
    KNOWLEDGE_MEMORY("knowledge_memory", "Knowledge", "Hybrid RAG search, notes & receipts", aliases = listOf("memory")),
    FINANCE("finance", "Wealth & Finance", "Net worth, X-Ray & cashflow", aliases = listOf("wealth_finance")),
    GAMESEERR("gameseerr", "GameSeerr", "PC & Switch discovery and requests", requiredCapability = "gameseerr", aliases = listOf("game_seerr")),
    SHOP_STUDIO("shop_studio", "Shop Studio", "Digital product drafts & publish queue", requiredCapability = "shop_studio", aliases = listOf("shop")),
    OMNIDESK("omnidesk", "OmniDesk", "8000 Hz keyboard, Desk Glow & Ambilight", requiredCapability = "omnidesk"),
    PWA_HOST("pwa_host", "Web & PWA", "Self-hosted panels & Home Assistant views", aliases = listOf("pwa")),
    ;

    /** Resolves this enum entry to its canonical [VirtualAppManifest] in [VirtualAppRegistry]. */
    fun toManifest(): VirtualAppManifest? = VirtualAppRegistry.findById(id)

    companion object {
        fun fromId(rawId: String): HermesVirtualAppId? {
            val normalized = rawId.trim().lowercase()
            val manifestId = VirtualAppRegistry.findById(normalized)?.id
            return entries.firstOrNull {
                it.id == normalized || normalized in it.aliases || (manifestId != null && it.id == manifestId)
            }
        }
    }
}

/** Capability check outcome for a virtual app. */
enum class CapabilityGateState {
    AVAILABLE,
    MISSING_CAPABILITY,
}

fun HermesVirtualAppId.evaluateCapability(capabilities: HermesCapabilities): CapabilityGateState {
    val req = requiredCapability ?: return CapabilityGateState.AVAILABLE
    return if (capabilities.has(req)) CapabilityGateState.AVAILABLE else CapabilityGateState.MISSING_CAPABILITY
}

/** Shared host environment passed into every adaptive virtual app composable. */
data class HermesVirtualAppEnv(
    val client: HermesDomainClient,
    val capabilities: HermesCapabilities = HermesCapabilities(),
    val isTv: Boolean = false,
    val glassTier: FaserfGlassTier = if (isTv) FaserfGlassTier.TV_TONAL_GLASS else FaserfGlassTier.FROST_BLUR,
    val isOnline: Boolean = true,
    val isForeground: Boolean = true,
    val isScreenOn: Boolean = true,
    val powerSave: Boolean = false,
    val pendingOutboxCount: Int = 0,
    val onBack: () -> Unit = {},
    val onOutboxChanged: (Int) -> Unit = {},
    val onPinShortcut: (appId: String, title: String, url: String?) -> Unit = { _, _, _ -> },
    val onOpenExternalUrl: (url: String, title: String) -> Unit = { _, _ -> },
    val onSpeakText: (text: String, enabled: Boolean) -> Unit = { _, _ -> },
    val onRequestVoiceInput: (onResult: (String) -> Unit) -> Unit = { _ -> },
    val openNativeAgentsCenter: (() -> Unit)? = null,
    val nativeAgentsContent: (@Composable () -> Unit)? = null,
) {
    fun canLiveSync(): Boolean =
        HermesEnergyPolicy.shouldKeepLiveSyncConnected(isForeground, isScreenOn, powerSave)

    fun refreshOutboxCount() {
        onOutboxChanged(client.hub.pendingOfflineCount())
    }
}
