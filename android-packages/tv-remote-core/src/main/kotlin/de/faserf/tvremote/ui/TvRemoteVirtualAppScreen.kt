// SPDX-License-Identifier: MIT
package de.faserf.tvremote.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.SettingsRemote
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import de.faserf.designsystem.glass.FaserfGlassTier
import de.faserf.designsystem.shell.FaserfVirtualAppShell
import de.faserf.designsystem.shell.FaserfVirtualTab
import de.faserf.designsystem.stage.FaserfGlassAmbientStage
import de.faserf.tvremote.apps.TvAppInfo
import de.faserf.tvremote.apps.TvLauncherPreset
import de.faserf.tvremote.cast.CastSessionState
import de.faserf.tvremote.debloat.CatalogDeviceEntry
import de.faserf.tvremote.debloat.DebloatAppEntry
import de.faserf.tvremote.debloat.HistoryEntry
import de.faserf.tvremote.devices.SavedTvDevice
import de.faserf.tvremote.input.InputPadMode
import de.faserf.tvremote.input.RemoteNowPlayingBar
import de.faserf.tvremote.input.StreamingPreset
import de.faserf.tvremote.monitor.NetworkSample
import de.faserf.tvremote.monitor.TvHardwareFacts
import de.faserf.tvremote.transport.AdbAuthorizedKey
import de.faserf.tvremote.transport.AppProcessStat
import de.faserf.tvremote.transport.ConnectionState
import de.faserf.tvremote.transport.DiscoveredTvEndpoint
import de.faserf.tvremote.transport.GamepadEvent
import de.faserf.tvremote.transport.NowPlayingState
import de.faserf.tvremote.transport.PointerEvent
import de.faserf.tvremote.transport.RemoteKey
import de.faserf.tvremote.transport.TransferProgress
import de.faserf.tvremote.transport.TvFileEntry
import de.faserf.tvremote.transport.TvVitals
import de.faserf.tvremote.tweaks.TclAuditItem
import de.faserf.tvremote.tweaks.TclTvState

enum class TvRemoteTab(val label: String) {
    HUB("TV Hub"),
    REMOTE("Control"),
    DEBLOAT("Debloat"),
    APPS("Apps"),
    FILES("Cast"),
    MONITOR("Monitor"),
    TWEAKS("Care"),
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
    val currentHomePackage: String = "",
    val currentDir: String = "/sdcard/Download",
    val files: List<TvFileEntry> = emptyList(),
    val transferProgress: TransferProgress? = null,
    val vitals: TvVitals = TvVitals(),
    val appStats: List<AppProcessStat> = emptyList(),
    val sparkline: List<NetworkSample> = emptyList(),
    val hardwareFacts: TvHardwareFacts = TvHardwareFacts(),
    val shellOutput: String = "",
    val debloatProgress: Int = 0,
    val debloatTotal: Int = 0,
    val tclState: TclTvState = TclTvState(supported = false),
    val tclAuditItems: List<TclAuditItem> = emptyList(),
    val tclAuditLoading: Boolean = false,
)

data class TvRemoteCallbacks(
    val onSendKey: (RemoteKey) -> Unit = {},
    val onSendText: (String) -> Unit = {},
    val onBackspace: () -> Unit = {},
    val onClearText: () -> Unit = {},
    val onPointerEvent: (PointerEvent) -> Unit = {},
    val onGamepadEvent: (GamepadEvent) -> Unit = {},
    val onModeChange: (InputPadMode) -> Unit = {},
    val onLaunchStreaming: (StreamingPreset) -> Unit = {},
    val onToggleStreamingPin: (String) -> Unit = {},
    val onSearchYouTube: (String) -> Unit = {},
    val onOpenInMediaHub: (NowPlayingState) -> Unit = {},
    val onDisableDebloatApp: (DebloatAppEntry) -> Unit = {},
    val onCancelDebloat: () -> Unit = {},
    val onToggleGroupHidden: (String, Boolean) -> Unit = { _, _ -> },
    val onUndoHistory: (HistoryEntry) -> Unit = {},
    val onRestoreEverything: () -> Unit = {},
    val onReturnToShipped: () -> Unit = {},
    val onSelectCatalog: (CatalogDeviceEntry) -> Unit = {},
    val onLaunchApp: (TvAppInfo) -> Unit = {},
    val onForceStopApp: (TvAppInfo) -> Unit = {},
    val onUninstallUserApp: (TvAppInfo) -> Unit = {},
    val onSwitchLauncher: (TvLauncherPreset) -> Unit = {},
    val onInstallSmartHomeDefault: () -> Unit = {},
    val onBrowseDir: (String) -> Unit = {},
    val onFileClick: (TvFileEntry) -> Unit = {},
    val onSaveFileToPhone: (TvFileEntry) -> Unit = {},
    val onUploadFileToTv: () -> Unit = {},
    val onOpenMediaOnTv: (TvFileEntry, Boolean) -> Unit = { _, _ -> },
    val onCancelTransfer: () -> Unit = {},
    val onUndoTransfer: () -> Unit = {},
    val onApplyDns: (String) -> Unit = {},
    val onSetAnimationScale: (Float) -> Unit = {},
    val onTrimCaches: () -> Unit = {},
    val onScreenOffAudio: () -> Unit = {},
    val onRestartTv: () -> Unit = {},
    val onScreenshot: () -> Unit = {},
    val onRunShell: (String, Boolean) -> Unit = { _, _ -> },
    val onStopShell: () -> Unit = {},
    val onCopyShell: (String) -> Unit = {},
    val onReportIssue: () -> Unit = {},
    val onRescan: () -> Unit = {},
    val onConnectEndpoint: (DiscoveredTvEndpoint) -> Unit = {},
    val onConnectSaved: (SavedTvDevice) -> Unit = {},
    val onManualConnect: (String, Int) -> Unit = { _, _ -> },
    val onRenameDevice: (SavedTvDevice, String) -> Unit = { _, _ -> },
    val onForgetDevice: (SavedTvDevice) -> Unit = {},
    val onWakeDevice: (SavedTvDevice) -> Unit = {},
    val onPairCode: (String, Int, String) -> Unit = { _, _, _ -> },
    val onPairCompanionPin: (String, Int, String) -> Unit = { _, _, _ -> },
    val onToggleCast: (Boolean, Boolean) -> Unit = { _, _ -> },
    val onMarkKeyMine: (AdbAuthorizedKey) -> Unit = {},
    val onRevokeOthers: () -> Unit = {},
    val onToggleTclAudioOnly: () -> Unit = {},
    val onSetTclAudioOutput: (String) -> Unit = {},
    val onOpenTclSettings: (String) -> Unit = {},
    val onRunTclAudit: () -> Unit = {},
    val onApplyTclOptimization: (String) -> Unit = {},
    val onApplyAllTclOptimizations: () -> Unit = {},
)

internal val PhonePrimaryTabs = listOf(
    TvRemoteTab.REMOTE,
    TvRemoteTab.APPS,
    TvRemoteTab.FILES,
    TvRemoteTab.TWEAKS,
)

/**
 * Unified adaptive TV Companion & Remote virtual app screen powered by `FaserfVirtualAppShell`
 * Floating Liquid-Glass Pill navigation (4 tabs: Control, Apps, Cast & Files, Toolkit & Care)
 * over `FaserfGlassAmbientStage`.
 */
@Composable
fun TvRemoteVirtualAppScreen(
    state: TvRemoteUiState,
    callbacks: TvRemoteCallbacks,
    isTv: Boolean,
    modifier: Modifier = Modifier,
    glassTier: FaserfGlassTier = if (isTv) FaserfGlassTier.TV_TONAL_GLASS else FaserfGlassTier.FROST_BLUR,
    onBack: () -> Unit = {},
) {
    val effectiveTier = if (isTv) FaserfGlassTier.TV_TONAL_GLASS else glassTier
    var activeTab by remember { mutableStateOf(TvRemoteTab.REMOTE) }
    var appsSegmentIndex by remember { mutableIntStateOf(0) }
    var showDevicesSheet by remember { mutableStateOf(false) }

    val shellTabs = remember {
        listOf(
            FaserfVirtualTab(TvRemoteTab.REMOTE.name, "Control", Icons.Rounded.SettingsRemote),
            FaserfVirtualTab(TvRemoteTab.APPS.name, "Apps", Icons.Rounded.Apps),
            FaserfVirtualTab(TvRemoteTab.FILES.name, "Cast", Icons.Rounded.Cast),
            FaserfVirtualTab(TvRemoteTab.TWEAKS.name, "Care", Icons.Rounded.Build),
        )
    }
    val selectedShellId = when (activeTab) {
        TvRemoteTab.HUB, TvRemoteTab.REMOTE -> TvRemoteTab.REMOTE.name
        TvRemoteTab.APPS -> TvRemoteTab.APPS.name
        TvRemoteTab.FILES, TvRemoteTab.DEVICES -> TvRemoteTab.FILES.name
        TvRemoteTab.TWEAKS, TvRemoteTab.MONITOR, TvRemoteTab.DEBLOAT -> TvRemoteTab.TWEAKS.name
    }

    FaserfGlassAmbientStage(
        modifier = modifier.fillMaxSize(),
        accentPrimary = Color(0xFF38BDF8),
        accentSecondary = Color(0xFF6366F1),
    ) {
        FaserfVirtualAppShell(
            title = "TV Remote",
            accentColor = Color(0xFF38BDF8),
            isTv = isTv,
            onBack = {
                when {
                    showDevicesSheet -> showDevicesSheet = false
                    activeTab != TvRemoteTab.REMOTE -> activeTab = TvRemoteTab.REMOTE
                    else -> onBack()
                }
            },
            tabs = shellTabs,
            selectedTabId = selectedShellId,
            onSelectTab = { id ->
                activeTab = TvRemoteTab.entries.firstOrNull { it.name == id } ?: TvRemoteTab.REMOTE
            },
            headerPill = {
                if (state.activeDevice != null) {
                    DeviceSwitcherPill(
                        state = state,
                        tier = effectiveTier,
                        onClick = { showDevicesSheet = true },
                    )
                }
            },
            transparentBackground = true,
            aboveBottomBarSlot = if (state.nowPlaying.title.isNotBlank() && activeTab != TvRemoteTab.REMOTE) {
                {
                    RemoteNowPlayingBar(
                        state = state.nowPlaying,
                        glassTier = effectiveTier,
                        onSendKey = callbacks.onSendKey,
                        onSearchYouTube = callbacks.onSearchYouTube,
                        onOpenInMediaHub = callbacks.onOpenInMediaHub,
                    )
                }
            } else null,
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = if (isTv) 36.dp else 14.dp, vertical = 6.dp),
            ) {
                ActiveTabContent(
                    tab = activeTab,
                    state = state,
                    callbacks = callbacks,
                    tier = effectiveTier,
                    isTv = isTv,
                    appsSegmentIndex = appsSegmentIndex,
                    onAppsSegmentChange = { appsSegmentIndex = it },
                    onSelectTab = { activeTab = it },
                    onOpenDevicesSheet = { showDevicesSheet = true },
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
                onSelectTab(TvRemoteTab.TWEAKS)
            },
            onOpenCastSheet = onOpenDevicesSheet,
            onNavigateToTweaks = {
                onAppsSegmentChange(0)
                onSelectTab(TvRemoteTab.TWEAKS)
            },
        )
        TvRemoteTab.REMOTE -> RemoteTabUi(state, callbacks, tier)
        TvRemoteTab.DEBLOAT -> DebloatTabUi(state, callbacks, tier)
        TvRemoteTab.APPS -> AppsInstalledTabUi(state, callbacks, tier)
        TvRemoteTab.FILES -> FilesTabUi(state, callbacks, tier)
        TvRemoteTab.MONITOR -> MonitorTabUi(state, tier)
        TvRemoteTab.TWEAKS -> TweaksAndShellTabUi(
            state = state,
            callbacks = callbacks,
            tier = tier,
            selectedSegment = appsSegmentIndex,
            onSegmentChange = onAppsSegmentChange,
        )
        TvRemoteTab.DEVICES -> DevicesAndCastTabUi(state, callbacks, tier, isTv)
    }
}
