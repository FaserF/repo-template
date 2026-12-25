// SPDX-License-Identifier: MIT
package de.faserf.tvremote.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import de.faserf.tvremote.apps.TvAppInfo
import de.faserf.tvremote.apps.TvLauncherPreset
import de.faserf.tvremote.cast.CastSessionState
import de.faserf.tvremote.debloat.CatalogDeviceEntry
import de.faserf.tvremote.debloat.DebloatAppEntry
import de.faserf.tvremote.debloat.HistoryEntry
import de.faserf.tvremote.devices.SavedTvDevice
import de.faserf.tvremote.input.InputPadMode
import de.faserf.tvremote.input.StreamingPreset
import de.faserf.tvremote.monitor.NetworkSample
import de.faserf.tvremote.monitor.TvHardwareFacts
import de.faserf.tvremote.transport.AdbAuthorizedKey
import de.faserf.tvremote.transport.ConnectionState
import de.faserf.tvremote.transport.DiscoveredTvEndpoint
import de.faserf.tvremote.transport.NowPlayingState
import de.faserf.tvremote.transport.RemoteKey
import de.faserf.tvremote.transport.TransferProgress
import de.faserf.tvremote.transport.TvFileEntry
import de.faserf.tvremote.transport.TvVitals

enum class TvRemoteTab(val label: String) {
    HUB("TV Hub"),
    REMOTE("Remote"),
    DEBLOAT("Debloat"),
    APPS("Apps"),
    FILES("Files"),
    MONITOR("Monitor"),
    TWEAKS("Tweaks"),
    DEVICES("Devices"),
}

data class TvRemoteUiState(
    val activeDevice: SavedTvDevice? = null,
    val connectionState: ConnectionState = ConnectionState.DISCONNECTED,
    val statusMessage: String = "",
    val inputMode: InputPadMode = InputPadMode.DPAD,
    val nowPlaying: NowPlayingState = NowPlayingState(),
    val pinnedStreaming: List<StreamingPreset> = emptyList(),
    val discoveredEndpoints: List<DiscoveredTvEndpoint> = emptyList(),
    val savedDevices: List<SavedTvDevice> = emptyList(),
    val isScanning: Boolean = false,
    val authorizedKeys: List<AdbAuthorizedKey> = emptyList(),
    val castState: CastSessionState = CastSessionState(),
    val matchedCatalog: CatalogDeviceEntry? = null,
    val catalogSuggestions: List<CatalogDeviceEntry> = emptyList(),
    val debloatApps: List<DebloatAppEntry> = emptyList(),
    val protectedPackages: Set<String> = emptySet(),
    val hiddenGroups: Set<String> = emptySet(),
    val history: List<HistoryEntry> = emptyList(),
    val installedApps: List<TvAppInfo> = emptyList(),
    val launcherPresets: List<TvLauncherPreset> = emptyList(),
    val currentDir: String = "/sdcard/Download",
    val files: List<TvFileEntry> = emptyList(),
    val transferProgress: TransferProgress? = null,
    val vitals: TvVitals = TvVitals(),
    val sparkline: List<NetworkSample> = emptyList(),
    val hardwareFacts: TvHardwareFacts = TvHardwareFacts(),
    val shellOutput: String = "",
)

data class TvRemoteCallbacks(
    val onSendKey: (RemoteKey) -> Unit = {},
    val onSendText: (String) -> Unit = {},
    val onModeChange: (InputPadMode) -> Unit = {},
    val onLaunchStreaming: (StreamingPreset) -> Unit = {},
    val onSearchYouTube: (String) -> Unit = {},
    val onOpenInMediaHub: (NowPlayingState) -> Unit = {},
    val onDisableDebloatApp: (DebloatAppEntry) -> Unit = {},
    val onToggleGroupHidden: (String, Boolean) -> Unit = { _, _ -> },
    val onUndoHistory: (HistoryEntry) -> Unit = {},
    val onRestoreEverything: () -> Unit = {},
    val onReturnToShipped: () -> Unit = {},
    val onSelectCatalog: (CatalogDeviceEntry) -> Unit = {},
    val onLaunchApp: (TvAppInfo) -> Unit = {},
    val onForceStopApp: (TvAppInfo) -> Unit = {},
    val onUninstallUserApp: (TvAppInfo) -> Unit = {},
    val onSwitchLauncher: (TvLauncherPreset) -> Unit = {},
    val onBrowseDir: (String) -> Unit = {},
    val onFileClick: (TvFileEntry) -> Unit = {},
    val onCancelTransfer: () -> Unit = {},
    val onUndoTransfer: () -> Unit = {},
    val onApplyDns: (String) -> Unit = {},
    val onSetAnimationScale: (Float) -> Unit = {},
    val onTrimCaches: () -> Unit = {},
    val onScreenOffAudio: () -> Unit = {},
    val onRestartTv: () -> Unit = {},
    val onScreenshot: () -> Unit = {},
    val onRunShell: (String, Boolean) -> Unit = { _, _ -> },
    val onRescan: () -> Unit = {},
    val onConnectEndpoint: (DiscoveredTvEndpoint) -> Unit = {},
    val onConnectSaved: (SavedTvDevice) -> Unit = {},
    val onPairCode: (String, Int, String) -> Unit = { _, _, _ -> },
    val onToggleCast: (Boolean, Boolean) -> Unit = { _, _ -> },
    val onMarkKeyMine: (AdbAuthorizedKey) -> Unit = {},
    val onRevokeOthers: () -> Unit = {},
)

private val PhonePrimaryTabs = listOf(
    TvRemoteTab.HUB,
    TvRemoteTab.REMOTE,
    TvRemoteTab.APPS,
    TvRemoteTab.FILES,
    TvRemoteTab.TWEAKS,
)

/**
 * Universal adaptive TV Remote virtual app screen with Tellyscope 1:1 parity:
 * - Phone: 5-tab Material 3 Expressive NavigationBar + Top Device Switcher Pill opening Devices/Pairing sheet
 * - TV: 10-ft D-Pad side rail with `TV_TONAL_GLASS` zero live blur
 */
@Composable
fun TvRemoteVirtualAppScreen(
    state: TvRemoteUiState,
    callbacks: TvRemoteCallbacks,
    isTv: Boolean,
    modifier: Modifier = Modifier,
    glassTier: FaserfGlassTier = if (isTv) FaserfGlassTier.TV_TONAL_GLASS else FaserfGlassTier.FROST_BLUR,
) {
    val effectiveTier = if (isTv) FaserfGlassTier.TV_TONAL_GLASS else glassTier
    var activeTab by remember { mutableStateOf(TvRemoteTab.HUB) }
    var appsSegmentIndex by remember { mutableIntStateOf(0) }
    var showDevicesSheet by remember { mutableStateOf(false) }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(FaserfDarkColors.Bg),
    ) {
        if (isTv) {
            Row(
                modifier = Modifier.fillMaxSize().padding(20.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                TvNavRail(activeTab = activeTab, onSelect = { activeTab = it }, state = state, tier = effectiveTier)
                Column(modifier = Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    DeviceSwitcherPill(state = state, tier = effectiveTier, onClick = { showDevicesSheet = true })
                    Box(modifier = Modifier.weight(1f)) {
                        ActiveTabContent(
                            tab = activeTab,
                            state = state,
                            callbacks = callbacks,
                            tier = effectiveTier,
                            isTv = true,
                            appsSegmentIndex = appsSegmentIndex,
                            onAppsSegmentChange = { appsSegmentIndex = it },
                            onSelectTab = { activeTab = it },
                            onOpenDevicesSheet = { showDevicesSheet = true },
                        )
                    }
                }
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .displayCutoutPadding()
                    .navigationBarsPadding(),
            ) {
                Box(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                    DeviceSwitcherPill(state = state, tier = effectiveTier, onClick = { showDevicesSheet = true })
                }
                Box(modifier = Modifier.weight(1f).padding(horizontal = 14.dp)) {
                    ActiveTabContent(
                        tab = activeTab,
                        state = state,
                        callbacks = callbacks,
                        tier = effectiveTier,
                        isTv = false,
                        appsSegmentIndex = appsSegmentIndex,
                        onAppsSegmentChange = { appsSegmentIndex = it },
                        onSelectTab = { activeTab = it },
                        onOpenDevicesSheet = { showDevicesSheet = true },
                    )
                }
                PhoneNavigationBar(
                    activeTab = if (activeTab in PhonePrimaryTabs) activeTab else TvRemoteTab.APPS,
                    onSelect = { activeTab = it },
                )
            }
        }
    }

    if (showDevicesSheet) {
        DevicesBottomSheet(
            state = state,
            callbacks = callbacks,
            tier = effectiveTier,
            isTv = isTv,
            onDismiss = { showDevicesSheet = false },
        )
    }
}

@Composable
private fun DeviceSwitcherPill(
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
private fun PhoneNavigationBar(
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
private fun TvNavRail(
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

@Composable
private fun ActiveTabContent(
    tab: TvRemoteTab,
    state: TvRemoteUiState,
    callbacks: TvRemoteCallbacks,
    tier: FaserfGlassTier,
    isTv: Boolean,
    appsSegmentIndex: Int,
    onAppsSegmentChange: (Int) -> Unit,
    onSelectTab: (TvRemoteTab) -> Unit,
    onOpenDevicesSheet: () -> Unit,
) {
    when (tab) {
        TvRemoteTab.HUB -> TvHubTabUi(
            state = state,
            callbacks = callbacks,
            tier = tier,
            onNavigateToApps = {
                onAppsSegmentChange(0)
                onSelectTab(TvRemoteTab.APPS)
            },
            onNavigateToDebloat = {
                onAppsSegmentChange(1)
                onSelectTab(if (isTv) TvRemoteTab.DEBLOAT else TvRemoteTab.APPS)
            },
            onOpenCastSheet = onOpenDevicesSheet,
            onNavigateToTweaks = { onSelectTab(TvRemoteTab.TWEAKS) },
        )
        TvRemoteTab.REMOTE -> RemoteTabUi(state, callbacks, tier)
        TvRemoteTab.DEBLOAT -> DebloatTabUi(state, callbacks, tier)
        TvRemoteTab.APPS -> AppsUnifiedTabUi(
            state = state,
            callbacks = callbacks,
            tier = tier,
            selectedSegment = appsSegmentIndex,
            onSegmentChange = onAppsSegmentChange,
        )
        TvRemoteTab.FILES -> FilesTabUi(state, callbacks, tier)
        TvRemoteTab.MONITOR -> MonitorTabUi(state, tier)
        TvRemoteTab.TWEAKS -> TweaksAndShellTabUi(state, callbacks, tier)
        TvRemoteTab.DEVICES -> DevicesAndCastTabUi(state, callbacks, tier, isTv)
    }
}

private fun tabIcon(tab: TvRemoteTab): ImageVector = when (tab) {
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
private fun tabLabel(tab: TvRemoteTab): String = when (tab) {
    TvRemoteTab.HUB -> stringResource(R.string.tvr_tab_hub)
    TvRemoteTab.REMOTE -> stringResource(R.string.tvr_tab_remote)
    TvRemoteTab.DEBLOAT -> stringResource(R.string.tvr_tab_debloat)
    TvRemoteTab.APPS -> stringResource(R.string.tvr_tab_apps)
    TvRemoteTab.FILES -> stringResource(R.string.tvr_tab_files)
    TvRemoteTab.MONITOR -> stringResource(R.string.tvr_tab_monitor)
    TvRemoteTab.TWEAKS -> stringResource(R.string.tvr_tab_tweaks)
    TvRemoteTab.DEVICES -> stringResource(R.string.tvr_tab_devices)
}
