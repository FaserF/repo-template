// SPDX-License-Identifier: MIT
package de.faserf.hermes.apps

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier

/**
 * Single universal entrypoint routing any virtual app ID to its native adaptive Compose screen
 * on both Smartphone (M3 Expressive touch) and Android TV (10-ft D-Pad focus).
 *
 * When [onOpenAntigravity] is supplied, `agy_headless`, `coding_fleet`, `agents`, `agy`, and
 * `antigravity` redirect straight to the unified Antigravity virtual app.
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
    if (onOpenAntigravity != null && (app == HermesVirtualAppId.AGY || app == HermesVirtualAppId.CODING_FLEET)) {
        LaunchedEffect(app) { onOpenAntigravity() }
        return
    }
    when (app) {
        HermesVirtualAppId.CHATS -> HermesChatsApp(env = env, modifier = modifier)
        HermesVirtualAppId.MONITOR -> FleetMonitorApp(env = env, modifier = modifier)
        HermesVirtualAppId.AGY -> AgyHeadlessApp(env = env, modifier = modifier)
        HermesVirtualAppId.AUTOMATIONS -> AutomationsApp(env = env, modifier = modifier)
        HermesVirtualAppId.NEWS -> NewsBriefingsApp(env = env, modifier = modifier)
        HermesVirtualAppId.CODING_FLEET -> CodingFleetApp(env = env, modifier = modifier)
        HermesVirtualAppId.TEAM_AGORA -> TeamAgoraApp(env = env, modifier = modifier)
        HermesVirtualAppId.KNOWLEDGE_MEMORY -> KnowledgeMemoryApp(env = env, modifier = modifier)
        HermesVirtualAppId.FINANCE -> WealthFinanceApp(env = env, modifier = modifier)
        HermesVirtualAppId.GAMESEERR -> GameSeerrApp(env = env, modifier = modifier)
        HermesVirtualAppId.SHOP_STUDIO -> ShopStudioApp(env = env, modifier = modifier)
        HermesVirtualAppId.OMNIDESK -> OmniDeskApp(env = env, modifier = modifier)
        HermesVirtualAppId.PWA_HOST -> PwaHostApp(env = env, modifier = modifier)
    }
}

private val UNIFIED_ANTIGRAVITY_IDS = setOf("agy_headless", "coding_fleet", "agents", "agy", "antigravity")
