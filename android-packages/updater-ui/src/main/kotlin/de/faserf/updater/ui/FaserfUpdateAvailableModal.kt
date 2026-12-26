// SPDX-License-Identifier: MIT
package de.faserf.updater.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.unit.dp
import de.faserf.designsystem.tokens.FaserfDarkColors
import de.faserf.updater.ChangelogParser
import kotlinx.coroutines.delay

/**
 * Morphe / Revera / MicroG-grade adaptive "App Update Available" Spatial Glass Modal:
 * - Android TV: 2-column centered Glass Dialog with initial D-Pad focus on the primary CTA.
 * - Android Mobile: Expressive Material 3 bottom Glass Sheet with safe insets & spring feel.
 * Supports inline Download (wavy ring, speed, ETA) -> SHA-256 Verify -> Silent Install / PackageInstaller.
 */
@Composable
fun FaserfUpdateAvailableModal(
    model: OtaUpdateUiModel,
    isTv: Boolean,
    onUpdateNow: () -> Unit,
    onInstallNow: () -> Unit,
    onCancel: () -> Unit,
    onRequestPermission: () -> Unit,
    onMoreDetails: () -> Unit,
    onOpenFleetUpdates: () -> Unit,
    onDismissLater: () -> Unit,
    onIgnoreVersion: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isBusy = model.phase == OtaUiPhase.Downloading || model.phase == OtaUiPhase.Verifying || model.phase == OtaUiPhase.Installing
    BackHandler {
        if (isBusy) onCancel() else onDismissLater()
    }

    val primaryFocus = remember { FocusRequester() }
    LaunchedEffect(isTv) {
        if (isTv) {
            withFrameNanos { }
            delay(80L)
            runCatching { primaryFocus.requestFocus() }
        }
    }

    val targetVersion = model.availableVersion.orEmpty().removePrefix("v")
    val parsedEntries = remember(model.changelogEntries, model.changelogMarkdown, targetVersion) {
        when {
            model.changelogEntries.isNotEmpty() -> model.changelogEntries
            !model.changelogMarkdown.isNullOrBlank() -> ChangelogParser.parseMarkdown(model.changelogMarkdown)
            else -> emptyList()
        }
    }
    val formattedDate = remember(model.availableReleaseDate) {
        formatIsoReleaseDate(model.availableReleaseDate)
    }

    val scheme = MaterialTheme.colorScheme
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(scheme.scrim)
            .focusProperties { canFocus = false }
            .then(if (!isTv) Modifier.clickable(enabled = !isBusy, onClick = onDismissLater) else Modifier),
        contentAlignment = if (isTv) Alignment.Center else Alignment.BottomCenter,
    ) {
        if (isTv) {
            Surface(
                shape = RoundedCornerShape(30.dp),
                color = FaserfDarkColors.Surface.copy(alpha = 0.94f),
                modifier = Modifier
                    .fillMaxWidth(0.88f)
                    .fillMaxHeight(0.84f)
                    .border(1.dp, FaserfDarkColors.Info.copy(alpha = 0.30f), RoundedCornerShape(30.dp))
                    .clickable(enabled = false) {},
            ) {
                Row(
                    modifier = Modifier.fillMaxSize().padding(28.dp),
                    horizontalArrangement = Arrangement.spacedBy(26.dp),
                ) {
                    Column(
                        modifier = Modifier.weight(0.44f).fillMaxHeight(),
                        verticalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                            UpdateModalHeader(model.currentVersion, targetVersion, isTv = true)
                            UpdateMetadataChips(model, formattedDate, isTv = true)
                            model.statusMessage?.takeIf { it.isNotBlank() }?.let { msg ->
                                Text(msg, style = MaterialTheme.typography.bodySmall, color = FaserfDarkColors.Err)
                            }
                            if (model.fleetPendingCount > 0) {
                                FleetPendingBanner(model.fleetPendingCount, isTv = true, onClick = onOpenFleetUpdates)
                            }
                        }
                        UpdateModalActions(
                            model = model,
                            isTv = true,
                            primaryFocus = primaryFocus,
                            onUpdateNow = onUpdateNow,
                            onInstallNow = onInstallNow,
                            onCancel = onCancel,
                            onRequestPermission = onRequestPermission,
                            onMoreDetails = onMoreDetails,
                            onDismissLater = onDismissLater,
                            onIgnoreVersion = onIgnoreVersion,
                        )
                    }
                    Box(
                        modifier = Modifier
                            .weight(0.56f)
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(22.dp))
                            .background(FaserfDarkColors.Bg.copy(alpha = 0.55f))
                            .border(1.dp, FaserfDarkColors.BorderStrong.copy(alpha = 0.32f), RoundedCornerShape(22.dp))
                            .padding(18.dp),
                    ) {
                        UpdateModalBodyContent(model, parsedEntries, isTv = true)
                    }
                }
            }
        } else {
            Surface(
                shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
                color = scheme.surfaceContainerLow,
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(top = 48.dp)
                    .heightIn(max = 720.dp)
                    .clickable(enabled = false) {},
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = 20.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.CenterHorizontally)
                            .width(38.dp)
                            .height(4.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(scheme.onSurfaceVariant.copy(alpha = 0.4f)),
                    )
                    UpdateModalHeader(model.currentVersion, targetVersion, isTv = false)
                    UpdateMetadataChips(model, formattedDate, isTv = false)
                    if (model.fleetPendingCount > 0) {
                        FleetPendingBanner(model.fleetPendingCount, isTv = false, onClick = onOpenFleetUpdates)
                    }
                    model.statusMessage?.takeIf { it.isNotBlank() }?.let { msg ->
                        Text(msg, style = MaterialTheme.typography.bodySmall, color = scheme.error)
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false)
                            .heightIn(min = 120.dp, max = 320.dp)
                            .clip(RoundedCornerShape(20.dp))
                            .background(scheme.surfaceContainer)
                            .padding(14.dp),
                    ) {
                        UpdateModalBodyContent(model, parsedEntries, isTv = false)
                    }
                    UpdateModalActions(
                        model = model,
                        isTv = false,
                        primaryFocus = primaryFocus,
                        onUpdateNow = onUpdateNow,
                        onInstallNow = onInstallNow,
                        onCancel = onCancel,
                        onRequestPermission = onRequestPermission,
                        onMoreDetails = onMoreDetails,
                        onDismissLater = onDismissLater,
                        onIgnoreVersion = onIgnoreVersion,
                    )
                }
            }
        }
    }
}
