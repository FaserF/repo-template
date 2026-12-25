// SPDX-License-Identifier: MIT
package de.faserf.tvremote.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.MonitorHeart
import androidx.compose.material.icons.rounded.SettingsRemote
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.designsystem.dpad.faserfFocus
import de.faserf.designsystem.glass.FaserfGlassTier
import de.faserf.designsystem.glass.GlassSurface
import de.faserf.designsystem.tokens.FaserfDarkColors
import de.faserf.designsystem.tokens.FaserfEcoAccents
import de.faserf.designsystem.tokens.FaserfTvTokens
import de.faserf.tvremote.R
import de.faserf.tvremote.transport.ConnectionState

@Composable
internal fun DeviceSwitcherPill(
    state: TvRemoteUiState,
    tier: FaserfGlassTier,
    onClick: () -> Unit,
) {
    val dotColor = when (state.connectionState) {
        ConnectionState.CONNECTED -> FaserfDarkColors.Ok
        ConnectionState.AWAITING_AUTH, ConnectionState.CONNECTING, ConnectionState.RECONNECTING -> FaserfDarkColors.Warn
        ConnectionState.ERROR -> FaserfDarkColors.Err
        ConnectionState.DISCONNECTED -> FaserfDarkColors.TextSubtle
    }
    val statusLabel = state.statusMessage.ifBlank {
        when (state.connectionState) {
            ConnectionState.CONNECTED -> stringResource(R.string.tvr_conn_connected)
            ConnectionState.CONNECTING -> stringResource(R.string.tvr_conn_connecting)
            ConnectionState.RECONNECTING -> stringResource(R.string.tvr_conn_reconnecting)
            ConnectionState.AWAITING_AUTH -> stringResource(R.string.tvr_conn_awaiting)
            ConnectionState.ERROR -> stringResource(R.string.tvr_conn_error)
            ConnectionState.DISCONNECTED -> stringResource(R.string.tvr_conn_disconnected)
        }
    }
    val title = state.activeDevice?.name?.ifBlank { null } ?: stringResource(R.string.tvr_tv_remote_title)

    GlassSurface(
        modifier = Modifier
            .fillMaxWidth()
            .faserfFocus(RoundedCornerShape(TvRemoteDesignTokens.PillRadius))
            .clickable(onClick = onClick),
        tier = tier,
        shape = RoundedCornerShape(TvRemoteDesignTokens.PillRadius),
        fill = FaserfDarkColors.Surface2,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier.size(34.dp).background(FaserfEcoAccents.App.accent.copy(alpha = 0.16f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Rounded.Tv, contentDescription = null, tint = FaserfEcoAccents.App.accentTextDark, modifier = Modifier.size(20.dp))
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    color = FaserfDarkColors.Text,
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box(modifier = Modifier.size(7.dp).background(dotColor, CircleShape))
                    Text(
                        text = statusLabel,
                        color = dotColor,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Icon(
                imageVector = Icons.Rounded.KeyboardArrowDown,
                contentDescription = stringResource(R.string.tvr_switch_device),
                tint = FaserfDarkColors.TextMuted,
                modifier = Modifier.size(22.dp),
            )
        }
    }
}

@Composable
internal fun PhoneNavigationBar(
    activeTab: TvRemoteTab,
    onSelect: (TvRemoteTab) -> Unit,
) {
    NavigationBar(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(topStart = TvRemoteDesignTokens.CardRadius, topEnd = TvRemoteDesignTokens.CardRadius)),
        containerColor = FaserfDarkColors.Surface,
        tonalElevation = 0.dp,
    ) {
        PhonePrimaryTabs.forEach { tab ->
            val selected = tab == activeTab
            NavigationBarItem(
                selected = selected,
                onClick = { onSelect(tab) },
                icon = {
                    Icon(
                        imageVector = tabIcon(tab),
                        contentDescription = tabLabel(tab),
                        modifier = Modifier.size(22.dp),
                    )
                },
                label = {
                    Text(
                        text = tabLabel(tab),
                        fontSize = 11.sp,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                colors = NavigationBarItemDefaults.colors(
                    selectedIconColor = FaserfEcoAccents.App.accentTextDark,
                    selectedTextColor = FaserfEcoAccents.App.accentTextDark,
                    indicatorColor = FaserfEcoAccents.App.accent.copy(alpha = 0.22f),
                    unselectedIconColor = FaserfDarkColors.TextMuted,
                    unselectedTextColor = FaserfDarkColors.TextMuted,
                ),
            )
        }
    }
}

@Composable
internal fun TvNavRail(
    activeTab: TvRemoteTab,
    onSelect: (TvRemoteTab) -> Unit,
    state: TvRemoteUiState,
    tier: FaserfGlassTier,
) {
    GlassSurface(
        modifier = Modifier.width(204.dp).fillMaxHeight(),
        tier = tier,
        shape = RoundedCornerShape(TvRemoteDesignTokens.CardRadius),
        fill = FaserfDarkColors.Surface,
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = if (state.activeDevice?.isLoopback == true) stringResource(R.string.tvr_this_tv) else stringResource(R.string.tvr_tv_remote_title),
                color = FaserfDarkColors.Text,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            )
            TvRemoteTab.entries.forEach { tab ->
                val selected = tab == activeTab
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .faserfFocus(RoundedCornerShape(TvRemoteDesignTokens.GroupRadius))
                        .background(if (selected) FaserfTvTokens.FocusFill else Color.Transparent, RoundedCornerShape(TvRemoteDesignTokens.GroupRadius))
                        .clickable { onSelect(tab) }
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        imageVector = tabIcon(tab),
                        contentDescription = null,
                        tint = if (selected) FaserfTvTokens.FocusInverseText else FaserfDarkColors.TextMuted,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = tabLabel(tab),
                        color = if (selected) FaserfTvTokens.FocusInverseText else FaserfDarkColors.Text,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        fontSize = 14.sp,
                        maxLines = 1,
                    )
                }
            }
            Spacer(Modifier.weight(1f))
        }
    }
}

internal fun tabIcon(tab: TvRemoteTab): ImageVector = when (tab) {
    TvRemoteTab.HUB -> Icons.Rounded.Tv
    TvRemoteTab.REMOTE -> Icons.Rounded.SettingsRemote
    TvRemoteTab.DEBLOAT -> Icons.Rounded.CleaningServices
    TvRemoteTab.APPS -> Icons.Rounded.Apps
    TvRemoteTab.FILES -> Icons.Rounded.FolderOpen
    TvRemoteTab.MONITOR -> Icons.Rounded.MonitorHeart
    TvRemoteTab.TWEAKS -> Icons.Rounded.Tune
    TvRemoteTab.DEVICES -> Icons.Rounded.Devices
}

@Composable
internal fun tabLabel(tab: TvRemoteTab): String = when (tab) {
    TvRemoteTab.HUB -> stringResource(R.string.tvr_tab_hub)
    TvRemoteTab.REMOTE -> stringResource(R.string.tvr_tab_remote)
    TvRemoteTab.DEBLOAT -> stringResource(R.string.tvr_tab_debloat)
    TvRemoteTab.APPS -> stringResource(R.string.tvr_tab_apps)
    TvRemoteTab.FILES -> stringResource(R.string.tvr_tab_files)
    TvRemoteTab.MONITOR -> stringResource(R.string.tvr_tab_monitor)
    TvRemoteTab.TWEAKS -> stringResource(R.string.tvr_tab_tweaks)
    TvRemoteTab.DEVICES -> stringResource(R.string.tvr_tab_devices)
}
