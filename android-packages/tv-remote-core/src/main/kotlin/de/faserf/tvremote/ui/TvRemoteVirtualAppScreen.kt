// SPDX-License-Identifier: MIT
package de.faserf.tvremote.ui

import de.faserf.tvremote.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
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

/**
 * Universal adaptive TV Remote virtual app screen for both Smartphone (portrait/landscape touch)
 * and Android TV (10-ft D-Pad side rail with `TV_TONAL_GLASS` zero live blur).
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
    var activeTab by remember { mutableStateOf(TvRemoteTab.REMOTE) }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(FaserfDarkColors.Bg),
    ) {
        if (isTv) {
            Row(modifier = Modifier.fillMaxSize().padding(20.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                TvNavRail(activeTab = activeTab, onSelect = { activeTab = it }, state = state, tier = effectiveTier)
                Column(modifier = Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    HeaderStrip(state, effectiveTier)
                    Box(modifier = Modifier.weight(1f)) {
                        ActiveTabContent(activeTab, state, callbacks, effectiveTier, isTv = true)
                    }
                }
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .displayCutoutPadding()
                    .navigationBarsPadding()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                HeaderStrip(state, effectiveTier)
                Box(modifier = Modifier.weight(1f)) {
                    ActiveTabContent(activeTab, state, callbacks, effectiveTier, isTv = false)
                }
                PhoneTabStrip(activeTab = activeTab, onSelect = { activeTab = it }, tier = effectiveTier)
            }
        }
    }
}

@Composable
private fun HeaderStrip(state: TvRemoteUiState, tier: FaserfGlassTier) {
    val statusColor = when (state.connectionState) {
        ConnectionState.CONNECTED -> FaserfDarkColors.Ok
        ConnectionState.AWAITING_AUTH, ConnectionState.CONNECTING, ConnectionState.RECONNECTING -> FaserfDarkColors.Warn
        ConnectionState.ERROR -> FaserfDarkColors.Err
        ConnectionState.DISCONNECTED -> FaserfDarkColors.TextSubtle
    }
    val statusLabel = state.statusMessage.ifBlank {
        when (state.connectionState) {
            ConnectionState.CONNECTED -> "Connected"
            ConnectionState.CONNECTING -> "Connecting…"
            ConnectionState.RECONNECTING -> "Reconnecting…"
            ConnectionState.AWAITING_AUTH -> "Awaiting Auth"
            ConnectionState.ERROR -> "Connection Error"
            ConnectionState.DISCONNECTED -> "Disconnected"
        }
    }
    GlassSurface(tier = tier, shape = RoundedCornerShape(14.dp), fill = FaserfDarkColors.Surface) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(state.activeDevice?.name ?: "TV Remote", color = FaserfDarkColors.Text, fontWeight = FontWeight.Bold, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(statusLabel, color = statusColor, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Box(
                modifier = Modifier.background(FaserfDarkColors.Surface3, RoundedCornerShape(999.dp)).padding(horizontal = 10.dp, vertical = 4.dp),
            ) {
                Text(stringResource(R.string.tvr_tv_control), color = FaserfEcoAccents.App.accentTextDark, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
            }
        }
    }
}

@Composable
private fun TvNavRail(activeTab: TvRemoteTab, onSelect: (TvRemoteTab) -> Unit, state: TvRemoteUiState, tier: FaserfGlassTier) {
    GlassSurface(modifier = Modifier.width(190.dp).fillMaxHeight(), tier = tier, shape = RoundedCornerShape(20.dp), fill = FaserfDarkColors.Surface) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                if (state.activeDevice?.isLoopback == true) "This TV" else "TV Remote",
                color = FaserfDarkColors.Text,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
            )
            TvRemoteTab.entries.forEach { tab ->
                val selected = tab == activeTab
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .faserfFocus(shape = RoundedCornerShape(12.dp))
                        .background(if (selected) FaserfTvTokens.FocusFill else Color.Transparent, RoundedCornerShape(12.dp))
                        .clickable { onSelect(tab) }
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                ) {
                    Text(
                        tab.label,
                        color = if (selected) FaserfTvTokens.FocusInverseText else FaserfDarkColors.Text,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        fontSize = 14.sp,
                    )
                }
            }
        }
    }
}

@Composable
private fun PhoneTabStrip(activeTab: TvRemoteTab, onSelect: (TvRemoteTab) -> Unit, tier: FaserfGlassTier) {
    GlassSurface(tier = tier, shape = RoundedCornerShape(18.dp), fill = FaserfDarkColors.Surface) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 6.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TvRemoteTab.entries.forEach { tab ->
                val selected = tab == activeTab
                Box(
                    modifier = Modifier
                        .background(if (selected) FaserfDarkColors.Surface3 else Color.Transparent, RoundedCornerShape(12.dp))
                        .clickable { onSelect(tab) }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(tab.label, color = if (selected) FaserfEcoAccents.App.accentTextDark else FaserfDarkColors.TextMuted, fontSize = 12.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium, maxLines = 1, softWrap = false)
                }
            }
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
) {
    when (tab) {
        TvRemoteTab.REMOTE -> RemoteTabUi(state, callbacks, tier)
        TvRemoteTab.DEBLOAT -> DebloatTabUi(state, callbacks, tier)
        TvRemoteTab.APPS -> AppsAndLaunchersTabUi(state, callbacks, tier)
        TvRemoteTab.FILES -> FilesTabUi(state, callbacks, tier)
        TvRemoteTab.MONITOR -> MonitorTabUi(state, tier)
        TvRemoteTab.TWEAKS -> TweaksAndShellTabUi(state, callbacks, tier)
        TvRemoteTab.DEVICES -> DevicesAndCastTabUi(state, callbacks, tier, isTv)
    }
}
