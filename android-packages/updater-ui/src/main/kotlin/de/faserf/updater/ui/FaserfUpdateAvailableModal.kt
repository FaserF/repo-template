// SPDX-License-Identifier: MIT
package de.faserf.updater.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.unit.dp
import de.faserf.designsystem.motion.PredictiveBackSlideHandler
import de.faserf.designsystem.motion.predictiveBackSlide
import de.faserf.designsystem.tokens.FaserfDarkColors
import de.faserf.updater.ChangelogParser
import kotlinx.coroutines.delay

/**
 * Morphe / Revera / MicroG-grade adaptive "App Update Available" Spatial Glass Modal:
 * - Android TV: 2-column centered Glass Dialog with initial D-Pad focus on the primary CTA.
 * - Android Mobile: Expressive Material 3 bottom Glass Sheet with safe insets & spring feel.
 * Supports inline Download (wavy ring, speed, ETA) -> SHA-256 Verify -> Silent Install / PackageInstaller.
 */
@OptIn(ExperimentalComposeUiApi::class)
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
    val backSlide = remember { Animatable(0f) }
    PredictiveBackSlideHandler(progress = backSlide, enabled = true) {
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
    if (isTv) {
        Box(
            modifier = modifier
                .fillMaxSize()
                .background(scheme.scrim)
                .focusProperties { exit = { FocusRequester.Cancel } }
                .focusGroup(),
            contentAlignment = Alignment.Center,
        ) {
            Surface(
                shape = RoundedCornerShape(30.dp),
                color = FaserfDarkColors.Surface.copy(alpha = 0.94f),
                modifier = Modifier
                    .fillMaxWidth(0.88f)
                    .fillMaxHeight(0.84f)
                    .border(1.dp, FaserfDarkColors.Info.copy(alpha = 0.30f), RoundedCornerShape(30.dp)),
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
                                val statusColor = if (isErrorStatusMessage(msg)) FaserfDarkColors.Err else FaserfDarkColors.TextMuted
                                Text(msg, style = MaterialTheme.typography.bodySmall, color = statusColor)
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
                            .padding(start = 18.dp, top = 18.dp, end = 18.dp, bottom = 10.dp),
                    ) {
                        UpdateModalBodyContent(model, parsedEntries, isTv = true)
                    }
                }
            }
        }
    } else {
        FaserfUpdateBottomSheet(
            canDismiss = !isBusy,
            onDismiss = onDismissLater,
            modifier = modifier.predictiveBackSlide(backSlide),
            topPeekPadding = 56.dp,
            maxHeight = 720.dp,
            headerContent = {
                UpdateModalHeader(model.currentVersion, targetVersion, isTv = false)
                UpdateMetadataChips(model, formattedDate, isTv = false)
                if (model.fleetPendingCount > 0) {
                    FleetPendingBanner(model.fleetPendingCount, isTv = false, onClick = onOpenFleetUpdates)
                }
                model.statusMessage?.takeIf { it.isNotBlank() }?.let { msg ->
                    val statusColor = if (isErrorStatusMessage(msg)) scheme.error else scheme.onSurfaceVariant
                    Text(msg, style = MaterialTheme.typography.bodySmall, color = statusColor)
                }
            },
            scrollContent = {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 120.dp, max = 360.dp)
                        .clip(RoundedCornerShape(20.dp))
                        .background(scheme.surfaceContainer)
                        .padding(14.dp),
                ) {
                    UpdateModalBodyContent(model, parsedEntries, isTv = false)
                }
            },
            footerContent = {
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
            },
        )
    }
}

private val ERROR_STATUS_REGEX = Regex(
    "\\b(error|failed|failure|fehler|could not|unable|timeout|timed out|denied|corrupt|invalid|mismatch|unavailable|exception)\\b",
    RegexOption.IGNORE_CASE,
)

private fun isErrorStatusMessage(message: String): Boolean = ERROR_STATUS_REGEX.containsMatchIn(message)
