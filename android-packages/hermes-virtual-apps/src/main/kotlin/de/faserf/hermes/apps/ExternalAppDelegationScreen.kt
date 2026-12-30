// SPDX-License-Identifier: MIT
package de.faserf.hermes.apps

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/**
 * Minimal placeholder shown when a virtual app delegates to an external Home Assistant panel
 * or self-hosted PWA and the host has not wired `haPanelSlot` / `externalAppSlot`.
 */
@Composable
internal fun ExternalAppDelegationScreen(
    title: String,
    detail: String,
    env: HermesVirtualAppEnv,
    modifier: Modifier = Modifier,
) {
    VirtualAppScaffold(
        title = title,
        subtitle = "External HA Panel / PWA",
        env = env,
        modifier = modifier,
    ) {
        EmptyStateCard(
            title = title,
            detail = detail,
        )
    }
}
