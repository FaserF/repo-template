// SPDX-License-Identifier: MIT
package de.faserf.updater.ui

import android.app.UiModeManager
import android.content.Context
import android.content.res.Configuration
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.NotificationsOff
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mikepenz.markdown.m3.Markdown
import de.faserf.designsystem.components.LocalBottomBarInsetDp
import de.faserf.designsystem.dpad.faserfFocus
import de.faserf.designsystem.glass.GlassSurface
import de.faserf.designsystem.motion.FaserfTransitions
import de.faserf.designsystem.shell.FaserfVirtualAppShell
import de.faserf.designsystem.shell.FaserfVirtualTab
import de.faserf.updater.ChangelogEntry
import de.faserf.updater.ChangelogParser
import de.faserf.updater.UpdateScheduleInterval
import kotlinx.coroutines.launch

enum class OtaUiPhase {
    Idle,
    Checking,
    Current,
    Available,
    Downloading,
    Verifying,
    Ready,
    Installing,
}

data class OtaUpdateUiModel(
    val currentVersion: String,
    val buildLabel: String = "",
    val phase: OtaUiPhase = OtaUiPhase.Idle,
    val availableVersion: String? = null,
    val downloadSizeLabel: String? = null,
    val progressPercent: Int = 0,
    val statusMessage: String? = null,
    val changelogMarkdown: String? = null,
    val permissionNeeded: Boolean = false,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val speedBytesPerSec: Long = 0L,
    val etaSeconds: Long? = null,
    val waitingForNetwork: Boolean = false,
    val includePrerelease: Boolean = false,
    val isDevBuild: Boolean = false,
    val changelogEntries: List<ChangelogEntry> = emptyList(),
    val abiWarningMessage: String? = null,
    val ignoredVersion: String? = null,
    val fleetPendingCount: Int = 0,
    val availableReleaseDate: String? = null,
    val availableSha256Short: String? = null,
    val silentInstallEngine: String? = null,
    val channelLabel: String? = null,
)

/**
 * Unified 3-tab Glass Updater Hub built on [FaserfVirtualAppShell]:
 * - Phone Portrait: Floating Glass Pill (Haze 2.3.0 backdrop blur) + swipeable HorizontalPager
 * - Android TV & Landscape: Vertical Glass Sidebar with D-Pad focus + edge-to-edge content
 * Tabs:
 *   0 — This Device (OTA hero, wavy download ring, pulsing installer, structured changelog timeline)
 *   1 — Fleet & Apps (Morphe, catalog, plugins & HA fleet — available on both Phone and TV)
 *   2 — Sources & Settings (Schedule interval, notifications, channel, metered guard, Local Network)
 */
@Deprecated(
    message = "Use de.faserf.pluginhub.UnifiedPluginAndUpdateHub instead. Retained as a temporary strangler-migration delegate.",
)
@Composable
fun FaserfOtaUpdateScreen(
    model: OtaUpdateUiModel,
    onBack: () -> Unit,
    onCheck: () -> Unit,
    onDownload: () -> Unit,
    onInstall: () -> Unit,
    onCancel: () -> Unit,
    onRequestPermission: () -> Unit,
    onOpenReleasePage: (() -> Unit)? = null,
    fleetTabContent: (@Composable () -> Unit)? = null,
    onIgnoreVersion: (() -> Unit)? = null,
    onTogglePrerelease: ((Boolean) -> Unit)? = null,
    settingsModel: UpdateSettingsUiModel? = null,
    onSelectInterval: ((UpdateScheduleInterval) -> Unit)? = null,
    onToggleBackgroundNotifications: ((Boolean) -> Unit)? = null,
    onRequestNotificationPermission: (() -> Unit)? = null,
    onToggleMeteredGuard: ((Boolean) -> Unit)? = null,
    onRequestLocalNetworkPermission: (() -> Unit)? = null,
    onResetIgnoredVersion: (() -> Unit)? = null,
    initialTabIndex: Int = 0,
    focusChangelog: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val isTv = remember(context) {
        (context.getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager)?.currentModeType ==
            Configuration.UI_MODE_TYPE_TELEVISION
    }
    val scope = rememberCoroutineScope()
    val hasFleet = fleetTabContent != null
    val hasSettings = settingsModel != null
    val tabIds = remember(hasFleet, hasSettings) {
        buildList {
            add("device")
            if (hasFleet) add("fleet")
            if (hasSettings) add("sources")
        }
    }
    val devicePending = if (model.phase == OtaUiPhase.Available || model.phase == OtaUiPhase.Ready) 1 else 0
    val tabs = listOfNotNull(
        FaserfVirtualTab("device", stringResource(R.string.update_tab_device), Icons.Rounded.SystemUpdate, badgeCount = devicePending),
        if (hasFleet) FaserfVirtualTab("fleet", stringResource(R.string.update_tab_fleet), Icons.Rounded.Apps, badgeCount = model.fleetPendingCount) else null,
        if (hasSettings) FaserfVirtualTab("sources", stringResource(R.string.update_tab_sources), Icons.Rounded.Tune) else null,
    )
    val safeInitial = initialTabIndex.coerceIn(0, (tabIds.size - 1).coerceAtLeast(0))
    val pagerState = rememberPagerState(initialPage = safeInitial) { tabIds.size }
    val selectedTabId = tabIds.getOrElse(pagerState.currentPage) { "device" }

    FaserfVirtualAppShell(
        title = stringResource(R.string.update_system_and_updates),
        subtitle = "v${model.currentVersion}${model.buildLabel.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty()}",
        accentColor = MaterialTheme.colorScheme.primary,
        isTv = isTv,
        onBack = onBack,
        modifier = modifier,
        tabs = tabs,
        selectedTabId = selectedTabId,
        onSelectTab = { id ->
            val idx = tabIds.indexOf(id)
            if (idx >= 0) scope.launch { pagerState.animateScrollToPage(idx) }
        },
        isSyncing = model.phase == OtaUiPhase.Checking || model.phase == OtaUiPhase.Downloading,
        applySafeInsets = true,
    ) {
        HorizontalPager(
            state = pagerState,
            modifier = Modifier.fillMaxSize(),
            userScrollEnabled = !isTv && tabIds.size > 1,
            key = { idx -> tabIds[idx] },
        ) { pageIdx ->
            val isCurrentPage = pageIdx == pagerState.currentPage
            when (tabIds[pageIdx]) {
                "fleet" -> Box(Modifier.fillMaxSize().focusProperties { canFocus = isCurrentPage }) { fleetTabContent?.invoke() }
                "sources" -> if (settingsModel != null) {
                    UpdateSourcesSettingsTab(
                        settings = settingsModel,
                        onSelectInterval = { onSelectInterval?.invoke(it) },
                        onToggleBackgroundNotifications = { onToggleBackgroundNotifications?.invoke(it) },
                        onRequestNotificationPermission = { onRequestNotificationPermission?.invoke() },
                        onToggleMeteredGuard = { onToggleMeteredGuard?.invoke(it) },
                        onTogglePrerelease = { onTogglePrerelease?.invoke(it) },
                        onRequestLocalNetworkPermission = { onRequestLocalNetworkPermission?.invoke() },
                        onResetIgnoredVersion = onResetIgnoredVersion,
                        ignoredVersion = model.ignoredVersion,
                        isTv = isTv,
                        modifier = Modifier.focusProperties { canFocus = isCurrentPage },
                    )
                }
                else -> Box(Modifier.fillMaxSize().focusProperties { canFocus = isCurrentPage }) {
                    DeviceUpdateTabContent(
                        model = model,
                        isTv = isTv,
                        isActivePage = isCurrentPage,
                        focusChangelog = focusChangelog,
                        onCheck = onCheck,
                        onDownload = onDownload,
                        onInstall = onInstall,
                        onCancel = onCancel,
                        onRequestPermission = onRequestPermission,
                        onIgnoreVersion = onIgnoreVersion,
                        onOpenReleasePage = onOpenReleasePage,
                    )
                }
            }
        }
    }
}

@Composable
private fun DeviceUpdateTabContent(
    model: OtaUpdateUiModel,
    isTv: Boolean,
    isActivePage: Boolean = true,
    focusChangelog: Boolean,
    onCheck: () -> Unit,
    onDownload: () -> Unit,
    onInstall: () -> Unit,
    onCancel: () -> Unit,
    onRequestPermission: () -> Unit,
    onIgnoreVersion: (() -> Unit)?,
    onOpenReleasePage: (() -> Unit)?,
) {
    val primaryActionFocus = remember { FocusRequester() }
    LaunchedEffect(isTv, isActivePage, model.phase) {
        if (isTv && isActivePage) {
            androidx.compose.runtime.withFrameNanos { }
            kotlinx.coroutines.delay(80L)
            runCatching { primaryActionFocus.requestFocus() }
        }
    }
    val bottomInset = LocalBottomBarInsetDp.current
    val hPad = if (isTv) 32.dp else 16.dp
    val listState = rememberLazyListState()
    val parsedEntries = remember(model.changelogEntries, model.changelogMarkdown, model.availableVersion) {
        when {
            model.changelogEntries.isNotEmpty() -> model.changelogEntries
            !model.changelogMarkdown.isNullOrBlank() -> ChangelogParser.parseMarkdown(model.changelogMarkdown)
            else -> emptyList()
        }
    }
    val expandedMap = remember { mutableStateMapOf<String, Boolean>() }

    LaunchedEffect(focusChangelog, parsedEntries.size) {
        if (focusChangelog && parsedEntries.isNotEmpty()) {
            listState.animateScrollToItem(index = 1)
        }
    }

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = hPad, end = hPad, top = 12.dp, bottom = bottomInset + 28.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (!model.abiWarningMessage.isNullOrBlank()) {
            item(key = "abi_warn") {
                val colorScheme = MaterialTheme.colorScheme
                GlassSurface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp),
                    fill = colorScheme.errorContainer.copy(alpha = 0.85f),
                    borderColor = colorScheme.error.copy(alpha = 0.55f),
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Rounded.Warning, contentDescription = null, tint = colorScheme.error)
                        Text(model.abiWarningMessage.orEmpty(), style = MaterialTheme.typography.bodySmall, color = colorScheme.onErrorContainer)
                    }
                }
            }
        }

        item(key = "hero") {
            DeviceOtaHeroCard(
                model = model,
                isTv = isTv,
                primaryActionFocus = primaryActionFocus,
                onCheck = onCheck,
                onDownload = onDownload,
                onInstall = onInstall,
                onCancel = onCancel,
                onRequestPermission = onRequestPermission,
                onIgnoreVersion = onIgnoreVersion,
            )
        }

        if (model.phase == OtaUiPhase.Checking && parsedEntries.isEmpty()) {
            item(key = "skeleton") { ChangelogTimelineSkeleton() }
        } else if (parsedEntries.isNotEmpty()) {
            val targetVer = model.availableVersion?.removePrefix("v")
            if (model.phase == OtaUiPhase.Available && targetVer != null) {
                item(key = "summary") {
                    ChangelogUpdateSummaryCard(
                        fromVersion = model.currentVersion,
                        toVersion = targetVer,
                        entries = parsedEntries,
                    )
                }
            }
            itemsIndexed(parsedEntries, key = { idx, e -> "${e.version}_$idx" }) { idx, entry ->
                val badge = when {
                    entry.version.removePrefix("v") == model.currentVersion.removePrefix("v") -> ChangelogBadge.INSTALLED
                    entry.isPrerelease -> ChangelogBadge.PRERELEASE
                    idx == 0 && model.phase == OtaUiPhase.Available -> ChangelogBadge.LATEST
                    else -> null
                }
                val isExpanded = expandedMap[entry.version] ?: (idx == 0)
                ChangelogReleaseRow(
                    entry = entry,
                    badge = badge,
                    isFirst = idx == 0,
                    isLast = idx == parsedEntries.lastIndex,
                    expanded = isExpanded,
                    onToggle = { expandedMap[entry.version] = !isExpanded },
                )
            }
        } else if (!model.changelogMarkdown.isNullOrBlank()) {
            item(key = "fallback_md") {
                GlassSurface(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp)) {
                    Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(stringResource(R.string.update_whats_new_heading), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                        Markdown(content = model.changelogMarkdown)
                    }
                }
            }
        }

        if (onOpenReleasePage != null) {
            item(key = "github_link") {
                Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    TextButton(onClick = onOpenReleasePage, modifier = if (isTv) Modifier.faserfFocus(CircleShape) else Modifier) {
                        Text(stringResource(R.string.update_view_on_github))
                    }
                }
            }
        }
    }
}

@Composable
private fun DeviceOtaHeroCard(
    model: OtaUpdateUiModel,
    isTv: Boolean,
    primaryActionFocus: FocusRequester = remember { FocusRequester() },
    onCheck: () -> Unit,
    onDownload: () -> Unit,
    onInstall: () -> Unit,
    onCancel: () -> Unit,
    onRequestPermission: () -> Unit,
    onIgnoreVersion: (() -> Unit)?,
) {
    GlassSurface(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(28.dp)) {
        Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            AnimatedContent(
                targetState = model.phase,
                transitionSpec = FaserfTransitions.fadeCrossfade(),
                label = "ota_hero_stage",
            ) { phase ->
                when (phase) {
                    OtaUiPhase.Downloading -> OtaDownloadingStage(
                        progressPercent = model.progressPercent,
                        downloadedBytes = model.downloadedBytes,
                        totalBytes = model.totalBytes,
                        speedBytesPerSec = model.speedBytesPerSec,
                        etaSeconds = model.etaSeconds,
                        waitingForNetwork = model.waitingForNetwork,
                    )
                    OtaUiPhase.Verifying -> OtaInstallingStage(
                        caption = stringResource(R.string.update_verifying_title),
                        subtitle = stringResource(R.string.update_verifying_subtitle),
                    )
                    OtaUiPhase.Installing -> OtaInstallingStage(
                        caption = stringResource(R.string.update_installing_title),
                        subtitle = model.availableVersion?.let { "v${it.removePrefix("v")}" },
                    )
                    OtaUiPhase.Checking -> OtaInstallingStage(
                        caption = stringResource(R.string.update_checking_title),
                    )
                    OtaUiPhase.Current -> OtaSuccessStage(version = model.currentVersion)
                    OtaUiPhase.Idle, OtaUiPhase.Available, OtaUiPhase.Ready -> {
                        val headerText = when (phase) {
                            OtaUiPhase.Available -> stringResource(R.string.update_available_title, "v${model.availableVersion.orEmpty().removePrefix("v")}")
                            OtaUiPhase.Ready -> stringResource(R.string.update_ready_title, "v${model.availableVersion.orEmpty().removePrefix("v")}")
                            else -> stringResource(R.string.update_installed_title, model.currentVersion)
                        }
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                            Surface(
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.primaryContainer,
                                modifier = Modifier.size(50.dp),
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = when {
                                            model.permissionNeeded -> Icons.Rounded.Warning
                                            phase == OtaUiPhase.Ready -> Icons.Rounded.CheckCircle
                                            phase == OtaUiPhase.Available -> Icons.Rounded.Download
                                            else -> Icons.Rounded.Refresh
                                        },
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                    )
                                }
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(headerText, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                                val meta = listOfNotNull("v${model.currentVersion}", model.buildLabel.takeIf { it.isNotBlank() }, model.downloadSizeLabel).joinToString(" · ")
                                Text(meta, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }

            if (!model.statusMessage.isNullOrBlank()) {
                Text(model.statusMessage.orEmpty(), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (model.permissionNeeded) {
                OutlinedButton(
                    onClick = onRequestPermission,
                    modifier = Modifier.fillMaxWidth().let { if (isTv) it.faserfFocus(CircleShape) else it },
                ) { Text(stringResource(R.string.update_allow_app_installs)) }
            }

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                val primaryMod = Modifier.weight(1f).let {
                    if (isTv) it.focusRequester(primaryActionFocus).faserfFocus(CircleShape) else it
                }
                when (model.phase) {
                    OtaUiPhase.Idle, OtaUiPhase.Current -> Button(
                        onClick = onCheck,
                        modifier = primaryMod,
                    ) { Text(stringResource(R.string.update_check_for_updates), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) }
                    OtaUiPhase.Available -> {
                        Button(
                            onClick = onDownload,
                            modifier = primaryMod,
                        ) { Text(stringResource(R.string.update_download_cta, model.downloadSizeLabel?.let { " ($it)" }.orEmpty()), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) }
                        if (onIgnoreVersion != null) {
                            OutlinedButton(
                                onClick = onIgnoreVersion,
                                modifier = if (isTv) Modifier.faserfFocus(CircleShape) else Modifier,
                            ) { Icon(Icons.Rounded.NotificationsOff, contentDescription = stringResource(R.string.update_action_skip_version), modifier = Modifier.size(18.dp)) }
                        }
                    }
                    OtaUiPhase.Ready -> Button(
                        onClick = onInstall,
                        modifier = primaryMod,
                    ) { Text(stringResource(R.string.update_install_now), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) }
                    OtaUiPhase.Checking, OtaUiPhase.Downloading, OtaUiPhase.Verifying, OtaUiPhase.Installing -> OutlinedButton(
                        onClick = onCancel,
                        modifier = primaryMod,
                    ) { Text(stringResource(R.string.update_action_cancel), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis) }
                }
            }
        }
    }
}
