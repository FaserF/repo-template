// SPDX-License-Identifier: MIT
package de.faserf.updater.ui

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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mikepenz.markdown.m3.Markdown
import de.faserf.designsystem.dpad.faserfFocus
import de.faserf.designsystem.tokens.FaserfDarkColors
import de.faserf.designsystem.tokens.FaserfEcoAccents
import de.faserf.designsystem.tokens.FaserfLightColors
import de.faserf.designsystem.tokens.FaserfMonoFontFamily
import de.faserf.designsystem.tokens.FaserfSansFontFamily
import de.faserf.designsystem.tokens.LocalFaserfIsDark
import de.faserf.updater.ChangelogEntry
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

@Composable
internal fun UpdateModalHeader(currentVersion: String, targetVersion: String, isTv: Boolean) {
    val isDark = isTv || LocalFaserfIsDark.current
    val scheme = MaterialTheme.colorScheme
    val versionAccent = if (isDark) FaserfDarkColors.Info else FaserfLightColors.Info
    val titleColor = if (isTv) FaserfDarkColors.Text else scheme.onSurface
    val oldVersionColor = if (isTv) FaserfDarkColors.TextMuted else scheme.onSurfaceVariant

    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(if (isTv) 52.dp else 46.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(
                    Brush.linearGradient(
                        listOf(FaserfEcoAccents.App.accent, FaserfEcoAccents.Jellyfin.accent),
                    ),
                ),
        ) {
            Icon(Icons.Rounded.SystemUpdate, contentDescription = null, tint = Color.White, modifier = Modifier.size(28.dp))
        }
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = stringResource(R.string.update_modal_available_title),
                style = if (isTv) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = titleColor,
            )
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    "v${currentVersion.removePrefix("v")}",
                    fontSize = 12.sp,
                    color = oldVersionColor,
                )
                Icon(
                    Icons.AutoMirrored.Rounded.ArrowForward,
                    contentDescription = null,
                    tint = versionAccent,
                    modifier = Modifier.size(14.dp),
                )
                Text(
                    "v$targetVersion",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    color = versionAccent,
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(versionAccent.copy(alpha = if (isDark) 0.18f else 0.12f))
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun UpdateMetadataChips(model: OtaUpdateUiModel, formattedDate: String?, isTv: Boolean) {
    val isDark = isTv || LocalFaserfIsDark.current
    val mutedColor = if (isDark) FaserfDarkColors.TextMuted else MaterialTheme.colorScheme.onSurfaceVariant
    val infoColor = if (isDark) FaserfDarkColors.Info else FaserfLightColors.Info
    val channelColor = if (isDark) FaserfEcoAccents.Jellyfin.accentTextDark else FaserfEcoAccents.Jellyfin.accentTextLight
    val okColor = if (isDark) FaserfDarkColors.Ok else FaserfLightColors.Ok
    val warnColor = if (isDark) FaserfDarkColors.Warn else FaserfLightColors.Warn

    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        formattedDate?.let { MetaChip(Icons.Rounded.CalendarToday, it, mutedColor, isDark = isDark) }
        model.downloadSizeLabel?.let { MetaChip(Icons.Rounded.Download, it, infoColor, isDark = isDark) }
        model.channelLabel?.takeIf { it.isNotBlank() }?.let { MetaChip(Icons.Rounded.Info, it.uppercase(), channelColor, isDark = isDark) }
        if (model.buildLabel.isNotBlank()) MetaChip(null, model.buildLabel, mutedColor, isDark = isDark)
        model.availableSha256Short?.takeIf { it.isNotBlank() }?.let { sha ->
            MetaChip(Icons.Rounded.VerifiedUser, "SHA-256 ${sha.take(8)}…", okColor, isDark = isDark, mono = true)
        }
        model.silentInstallEngine?.takeIf { it.isNotBlank() }?.let { eng ->
            MetaChip(Icons.Rounded.Bolt, stringResource(R.string.update_modal_silent_install_fmt, eng), warnColor, isDark = isDark)
        }
    }
}

@Composable
private fun MetaChip(
    icon: ImageVector?,
    text: String,
    color: Color,
    isDark: Boolean,
    mono: Boolean = false,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(color.copy(alpha = if (isDark) 0.16f else 0.10f))
            .border(1.dp, color.copy(alpha = if (isDark) 0.35f else 0.28f), RoundedCornerShape(999.dp))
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
internal fun FleetPendingBanner(count: Int, isTv: Boolean, onClick: () -> Unit) {
    val isDark = isTv || LocalFaserfIsDark.current
    val scheme = MaterialTheme.colorScheme
    val container = if (isDark) FaserfEcoAccents.App.accent.copy(alpha = 0.22f) else scheme.primaryContainer
    val border = if (isDark) FaserfEcoAccents.App.accentTextDark.copy(alpha = 0.42f) else scheme.outlineVariant
    val accent = if (isDark) FaserfEcoAccents.App.accentTextDark else scheme.onPrimaryContainer
    val textColor = if (isTv) FaserfDarkColors.Text else scheme.onPrimaryContainer

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(container)
            .border(1.dp, border, RoundedCornerShape(14.dp))
            .let { if (isTv) it.faserfFocus(RoundedCornerShape(14.dp)) else it }
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 9.dp),
    ) {
        Icon(Icons.Rounded.Apps, contentDescription = null, tint = accent, modifier = Modifier.size(18.dp))
        Text(
            stringResource(R.string.update_modal_fleet_pill_fmt, count),
            color = textColor,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(1f),
        )
        Icon(Icons.AutoMirrored.Rounded.ArrowForward, contentDescription = null, tint = accent, modifier = Modifier.size(16.dp))
    }
}

@Composable
internal fun UpdateModalBodyContent(
    model: OtaUpdateUiModel,
    parsedEntries: List<ChangelogEntry>,
    isTv: Boolean,
) {
    val scheme = MaterialTheme.colorScheme
    val primaryText = if (isTv) FaserfDarkColors.Text else scheme.onSurface
    val mutedText = if (isTv) FaserfDarkColors.TextMuted else scheme.onSurfaceVariant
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
                    color = primaryText,
                )
                if (phase == OtaUiPhase.Verifying) {
                    Text(
                        stringResource(R.string.update_verifying_subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = mutedText,
                    )
                }
            }
            else -> if (isTv && parsedEntries.isNotEmpty()) {
                ChangelogTvColumn(
                    fromVersion = model.currentVersion,
                    toVersion = model.availableVersion ?: model.currentVersion,
                    entries = parsedEntries,
                    expanded = expanded,
                    badgeFor = { _, entry ->
                        if (entry.isPrerelease) ChangelogBadge.PRERELEASE else ChangelogBadge.LATEST
                    },
                )
            } else {
                Column(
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
                            color = mutedText,
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun UpdateModalActions(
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
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(
                    onClick = onDismissLater,
                    modifier = if (isTv) Modifier.faserfFocus(RoundedCornerShape(999.dp)) else Modifier,
                ) { Text(stringResource(R.string.update_action_later)) }
                TextButton(
                    onClick = onIgnoreVersion,
                    modifier = if (isTv) Modifier.faserfFocus(RoundedCornerShape(999.dp)) else Modifier,
                ) { Text(stringResource(R.string.update_action_skip_version)) }
            }
        }
    }
}

internal fun formatIsoReleaseDate(raw: String?): String? {
    val iso = raw?.trim()?.take(10)?.takeIf { it.matches(Regex("""\d{4}-\d{2}-\d{2}""")) } ?: return null
    return runCatching { LocalDate.parse(iso).format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)) }.getOrDefault(iso)
}
