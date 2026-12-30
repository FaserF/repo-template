// SPDX-License-Identifier: MIT
package de.faserf.hermes.apps

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier

/**
 * Single universal entrypoint routing any virtual app ID to its native adaptive Compose screen
 * on both Smartphone (M3 Expressive touch) and Android TV (10-ft D-Pad focus).
 *
 * Consolidates `agy_headless`, `coding_fleet`, `team_agora`, `agents`, `agy`, and `antigravity`
 * into the unified [AgentsSuperHubApp] with tab deep-linking.
 */
@Composable
fun HermesVirtualAppRouter(
    appId: String,
    env: HermesVirtualAppEnv,
    modifier: Modifier = Modifier,
    onOpenAntigravity: (() -> Unit)? = null,
) {
    val clean = appId.trim().lowercase()
    if (onOpenAntigravity != null && clean in UNIFIED_ANTIGRAVITY_IDS) {
        LaunchedEffect(clean) { onOpenAntigravity() }
        return
    }
    val resolved = HermesVirtualAppId.fromId(appId)
    if (resolved == null) {
        VirtualAppScaffold(
            title = "Unknown App",
            subtitle = appId,
            env = env,
            modifier = modifier,
        ) {
            EmptyStateCard(
                title = "Virtual App not found",
                detail = "No screen registered for '$appId'. Return to the hub to pick an installed app.",
            )
        }
        return
    }
    HermesVirtualAppRouter(
        app = resolved,
        env = env,
        modifier = modifier,
        onOpenAntigravity = onOpenAntigravity,
    )
}

@Composable
fun HermesVirtualAppRouter(
    app: HermesVirtualAppId,
    env: HermesVirtualAppEnv,
    modifier: Modifier = Modifier,
    onOpenAntigravity: (() -> Unit)? = null,
) {
    if (onOpenAntigravity != null && app == HermesVirtualAppId.AGY) {
        LaunchedEffect(app) { onOpenAntigravity() }
        return
    }
    val subTabIdx = when (env.initialSubTab?.trim()?.lowercase()) {
        "coding" -> 1
        "agora", "kanban" -> 2
        "zerog", "zero-g" -> 3
        else -> null
    }
    when (app) {
        HermesVirtualAppId.CHATS -> HermesChatsApp(env = env, modifier = modifier)
        HermesVirtualAppId.MONITOR ->
            env.externalAppSlot?.invoke("komodo_pwa", "Komodo")
                ?: ExternalAppDelegationScreen(
                    title = "Komodo Monitor",
                    detail = "Opens Komodo PWA.",
                    env = env,
                    modifier = modifier,
                )
        HermesVirtualAppId.AGY -> AgentsSuperHubApp(env = env, modifier = modifier, initialTab = subTabIdx ?: 0)
        HermesVirtualAppId.AUTOMATIONS -> AutomationsApp(env = env, modifier = modifier)
        HermesVirtualAppId.NEWS -> NewsBriefingsApp(env = env, modifier = modifier)
        HermesVirtualAppId.CODING_FLEET -> AgentsSuperHubApp(env = env, modifier = modifier, initialTab = 1)
        HermesVirtualAppId.TEAM_AGORA -> AgentsSuperHubApp(env = env, modifier = modifier, initialTab = 2)
        HermesVirtualAppId.KNOWLEDGE_MEMORY ->
            env.externalAppSlot?.invoke("wikijs_pwa", "Wiki.js")
                ?: ExternalAppDelegationScreen(
                    title = "Knowledge",
                    detail = "Opens Wiki.js / Paperless PWA.",
                    env = env,
                    modifier = modifier,
                )
        HermesVirtualAppId.FINANCE ->
            env.haPanelSlot?.invoke("finance-hub", "Finance Hub")
                ?: env.externalAppSlot?.invoke("finance_hub", "Finance Hub")
                ?: ExternalAppDelegationScreen(
                    title = "Finance Hub",
                    detail = "Opens Home Assistant /finance-hub panel.",
                    env = env,
                    modifier = modifier,
                )
        HermesVirtualAppId.OMNIDESK -> OmniDeskApp(env = env, modifier = modifier)
        HermesVirtualAppId.PWA_HOST -> PwaHostApp(env = env, modifier = modifier)
    }
}

private val UNIFIED_ANTIGRAVITY_IDS = setOf("agy_headless", "agents", "agy", "antigravity")
