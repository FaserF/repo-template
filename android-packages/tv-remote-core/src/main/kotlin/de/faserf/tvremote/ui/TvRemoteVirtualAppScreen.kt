// SPDX-License-Identifier: MIT
package de.faserf.tvremote.ui

import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import de.faserf.designsystem.dpad.ProvideFaserfTvPivotScroll
import de.faserf.designsystem.glass.FaserfGlassTier
import de.faserf.designsystem.tokens.FaserfDarkColors
import kotlinx.coroutines.CancellationException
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

internal val PhonePrimaryTabs = listOf(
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
    var backProgress by remember { mutableFloatStateOf(0f) }

    PredictiveBackHandler(enabled = showDevicesSheet || activeTab != TvRemoteTab.HUB) { progressFlow ->
        try {
            progressFlow.collect { event -> backProgress = event.progress }
            if (showDevicesSheet) {
                showDevicesSheet = false
            } else {
                activeTab = TvRemoteTab.HUB
            }
        } catch (cancel: CancellationException) {
            backProgress = 0f
            throw cancel
        } finally {
            backProgress = 0f
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .graphicsLayer {
                val scale = 1f - (backProgress * 0.04f)
                scaleX = scale
                scaleY = scale
            }
            .background(FaserfDarkColors.Bg),
    ) {
        if (isTv) {
            ProvideFaserfTvPivotScroll {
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
