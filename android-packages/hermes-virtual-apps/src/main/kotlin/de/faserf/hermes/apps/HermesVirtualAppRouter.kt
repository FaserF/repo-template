// SPDX-License-Identifier: MIT
package de.faserf.hermes.apps

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/**
 * Single universal entrypoint routing any virtual app ID to its native adaptive Compose screen
 * on both Smartphone (M3 Expressive touch) and Android TV (10-ft D-Pad focus).
 */
@Composable
fun HermesVirtualAppRouter(
    appId: String,
    env: HermesVirtualAppEnv,
    modifier: Modifier = Modifier,
) {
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
    HermesVirtualAppRouter(app = resolved, env = env, modifier = modifier)
}

@Composable
fun HermesVirtualAppRouter(
    app: HermesVirtualAppId,
    env: HermesVirtualAppEnv,
    modifier: Modifier = Modifier,
) {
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
