// SPDX-License-Identifier: MIT
package de.faserf.updater.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CalendarToday
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import de.faserf.designsystem.tokens.FaserfMonoFontFamily
import de.faserf.designsystem.tokens.FaserfSansFontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mikepenz.markdown.m3.Markdown
import de.faserf.designsystem.dpad.faserfFocus
import de.faserf.updater.ChangelogParser
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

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
            androidx.compose.runtime.withFrameNanos { }
            kotlinx.coroutines.delay(80L)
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

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color(0xB8030712))
            .focusProperties { canFocus = false }
            .then(if (!isTv) Modifier.clickable(enabled = !isBusy, onClick = onDismissLater) else Modifier),
        contentAlignment = if (isTv) Alignment.Center else Alignment.BottomCenter,
    ) {
        if (isTv) {
            Surface(
                shape = RoundedCornerShape(30.dp),
                color = Color(0xEC0F172A),
                modifier = Modifier
                    .fillMaxWidth(0.88f)
                    .fillMaxHeight(0.84f)
                    .border(1.dp, Color(0x3838BDF8), RoundedCornerShape(30.dp))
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
                            UpdateMetadataChips(model, formattedDate)
                            model.statusMessage?.takeIf { it.isNotBlank() }?.let { msg ->
                                Text(msg, style = MaterialTheme.typography.bodySmall, color = Color(0xFFFCA5A5))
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
                            .background(Color(0x66020617))
                            .border(1.dp, Color(0x22FFFFFF), RoundedCornerShape(22.dp))
                            .padding(18.dp),
                    ) {
                        UpdateModalBodyContent(model, parsedEntries, isTv = true)
                    }
                }
            }
        } else {
            Surface(
                shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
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
                            .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)),
                    )
                    UpdateModalHeader(model.currentVersion, targetVersion, isTv = false)
                    UpdateMetadataChips(model, formattedDate)
                    if (model.fleetPendingCount > 0) {
                        FleetPendingBanner(model.fleetPendingCount, isTv = false, onClick = onOpenFleetUpdates)
                    }
                    model.statusMessage?.takeIf { it.isNotBlank() }?.let { msg ->
                        Text(msg, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false)
                            .heightIn(min = 120.dp, max = 320.dp)
                            .clip(RoundedCornerShape(20.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainer)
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

@Composable
private fun UpdateModalHeader(currentVersion: String, targetVersion: String, isTv: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(if (isTv) 52.dp else 46.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(Brush.linearGradient(listOf(Color(0xFF0EA5E9), Color(0xFF6366F1)))),
        ) {
            Icon(Icons.Rounded.SystemUpdate, contentDescription = null, tint = Color.White, modifier = Modifier.size(28.dp))
        }
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = stringResource(R.string.update_modal_available_title),
                style = if (isTv) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = if (isTv) Color.White else MaterialTheme.colorScheme.onSurface,
            )
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    "v${currentVersion.removePrefix("v")}",
                    fontSize = 12.sp,
                    color = if (isTv) Color(0xFF94A3B8) else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Icon(
                    Icons.AutoMirrored.Rounded.ArrowForward,
                    contentDescription = null,
                    tint = Color(0xFF38BDF8),
                    modifier = Modifier.size(14.dp),
                )
                Text(
                    "v$targetVersion",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFF38BDF8),
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(Color(0x2838BDF8))
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun UpdateMetadataChips(model: OtaUpdateUiModel, formattedDate: String?) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        formattedDate?.let { MetaChip(Icons.Rounded.CalendarToday, it, Color(0xFF94A3B8)) }
        model.downloadSizeLabel?.let { MetaChip(Icons.Rounded.Download, it, Color(0xFF60A5FA)) }
        model.channelLabel?.takeIf { it.isNotBlank() }?.let { MetaChip(Icons.Rounded.Info, it.uppercase(), Color(0xFFA78BFA)) }
        if (model.buildLabel.isNotBlank()) MetaChip(null, model.buildLabel, Color(0xFF94A3B8))
        model.availableSha256Short?.takeIf { it.isNotBlank() }?.let { sha ->
            MetaChip(Icons.Rounded.VerifiedUser, "SHA-256 ${sha.take(8)}…", Color(0xFF34D399), mono = true)
        }
        model.silentInstallEngine?.takeIf { it.isNotBlank() }?.let { eng ->
            MetaChip(Icons.Rounded.Bolt, stringResource(R.string.update_modal_silent_install_fmt, eng), Color(0xFFFBBF24))
        }
    }
}

@Composable
private fun MetaChip(icon: ImageVector?, text: String, color: Color, mono: Boolean = false) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(color.copy(alpha = 0.16f))
            .border(1.dp, color.copy(alpha = 0.35f), RoundedCornerShape(999.dp))
            .padding(horizontal = 9.dp, vertical = 4.dp),
    ) {
        icon?.let { Icon(it, contentDescription = null, tint = color, modifier = Modifier.size(13.dp)) }
        Text(
            text = text,
            color = color,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            fontFamily = if (mono) FaserfMonoFontFamily else FaserfSansFontFamily,
        )
    }
}

@Composable
private fun FleetPendingBanner(count: Int, isTv: Boolean, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(Color(0x286366F1))
            .border(1.dp, Color(0x55818CF8), RoundedCornerShape(14.dp))
            .let { if (isTv) it.faserfFocus(RoundedCornerShape(14.dp)) else it }
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 9.dp),
    ) {
        Icon(Icons.Rounded.Apps, contentDescription = null, tint = Color(0xFFA5B4FC), modifier = Modifier.size(18.dp))
        Text(
            stringResource(R.string.update_modal_fleet_pill_fmt, count),
            color = if (isTv) Color.White else MaterialTheme.colorScheme.onSurface,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(1f),
        )
        Icon(Icons.AutoMirrored.Rounded.ArrowForward, contentDescription = null, tint = Color(0xFFA5B4FC), modifier = Modifier.size(16.dp))
    }
}

@Composable
private fun UpdateModalBodyContent(
    model: OtaUpdateUiModel,
    parsedEntries: List<de.faserf.updater.ChangelogEntry>,
    isTv: Boolean,
) {
    val expanded = remember { mutableStateMapOf<String, Boolean>() }
    AnimatedContent(
        targetState = model.phase,
        transitionSpec = { fadeIn() togetherWith fadeOut() },
        label = "update_modal_phase",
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
            OtaUiPhase.Verifying, OtaUiPhase.Installing -> Column(
                modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                CircularProgressIndicator(modifier = Modifier.size(44.dp))
                Text(
                    if (phase == OtaUiPhase.Verifying) stringResource(R.string.update_verifying_title)
                    else stringResource(R.string.update_installing_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = if (isTv) Color.White else MaterialTheme.colorScheme.onSurface,
                )
                if (phase == OtaUiPhase.Verifying) {
                    Text(
                        stringResource(R.string.update_verifying_subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (isTv) Color(0xFF94A3B8) else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            else -> Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (parsedEntries.isNotEmpty() && model.availableVersion != null) {
                    ChangelogUpdateSummaryCard(
                        fromVersion = model.currentVersion,
                        toVersion = model.availableVersion,
                        entries = parsedEntries,
                    )
                    parsedEntries.forEachIndexed { idx, entry ->
                        val isExpanded = expanded[entry.version] ?: (idx == 0)
                        ChangelogReleaseRow(
                            entry = entry,
                            badge = if (entry.isPrerelease) ChangelogBadge.PRERELEASE else ChangelogBadge.LATEST,
                            isFirst = idx == 0,
                            isLast = idx == parsedEntries.lastIndex,
                            expanded = isExpanded,
                            onToggle = { expanded[entry.version] = !isExpanded },
                        )
                    }
                } else if (!model.changelogMarkdown.isNullOrBlank()) {
                    Markdown(content = model.changelogMarkdown)
                } else {
                    Text(
                        stringResource(R.string.update_no_release_notes),
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (isTv) Color(0xFFCBD5E1) else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun UpdateModalActions(
    model: OtaUpdateUiModel,
    isTv: Boolean,
    primaryFocus: FocusRequester,
    onUpdateNow: () -> Unit,
    onInstallNow: () -> Unit,
    onCancel: () -> Unit,
    onRequestPermission: () -> Unit,
    onMoreDetails: () -> Unit,
    onDismissLater: () -> Unit,
    onIgnoreVersion: () -> Unit,
) {
    val isBusy = model.phase == OtaUiPhase.Downloading || model.phase == OtaUiPhase.Verifying || model.phase == OtaUiPhase.Installing
    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        val (primaryText, primaryAction) = when {
            isBusy -> stringResource(R.string.update_action_cancel) to onCancel
            model.permissionNeeded -> stringResource(R.string.update_allow_app_installs) to onRequestPermission
            model.phase == OtaUiPhase.Ready -> stringResource(R.string.update_install_now) to onInstallNow
            else -> stringResource(R.string.update_modal_update_now) to onUpdateNow
        }
        Button(
            onClick = primaryAction,
            shape = RoundedCornerShape(999.dp),
            modifier = Modifier
                .fillMaxWidth()
                .focusRequester(primaryFocus)
                .let { if (isTv) it.faserfFocus(RoundedCornerShape(999.dp)) else it },
        ) {
            Text(primaryText, fontWeight = FontWeight.Bold, modifier = Modifier.padding(vertical = 4.dp))
        }
        OutlinedButton(
            onClick = onMoreDetails,
            shape = RoundedCornerShape(999.dp),
            modifier = Modifier
                .fillMaxWidth()
                .let { if (isTv) it.faserfFocus(RoundedCornerShape(999.dp)) else it },
        ) {
            Text(stringResource(R.string.update_modal_more_details))
        }
        if (!isBusy) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                TextButton(
                    onClick = onDismissLater,
                    modifier = if (isTv) Modifier.faserfFocus(RoundedCornerShape(999.dp)) else Modifier,
                ) {
                    Text(stringResource(R.string.update_action_later))
                }
                TextButton(
                    onClick = onIgnoreVersion,
                    modifier = if (isTv) Modifier.faserfFocus(RoundedCornerShape(999.dp)) else Modifier,
                ) {
                    Text(stringResource(R.string.update_action_skip_version))
                }
            }
        }
    }
}

internal fun formatIsoReleaseDate(raw: String?): String? {
    val iso = raw?.trim()?.take(10)?.takeIf { it.matches(Regex("""\d{4}-\d{2}-\d{2}""")) } ?: return null
    return runCatching {
        LocalDate.parse(iso).format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM))
    }.getOrDefault(iso)
}
