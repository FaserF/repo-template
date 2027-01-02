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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CalendarToday
import androidx.compose.material.icons.rounded.Celebration
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.automation.AutomationPermissionId
import de.faserf.automation.PermissionDeltaReport
import de.faserf.designsystem.dpad.faserfFocus
import de.faserf.designsystem.motion.PredictiveBackSlideHandler
import de.faserf.designsystem.motion.predictiveBackSlide
import de.faserf.settingsui.FaserfPermissionGuideCard
import de.faserf.updater.ChangelogEntry
import de.faserf.updater.VersionPrecedence

/**
 * Adaptive "App Updated / What's New" modal displaying version jump, localized release date,
 * categorized Changelog, and a Permission Delta Audit highlighting newly required and missing
 * permissions with direct Grant, expandable How-To-Grant guides, and 1-Tap Auto-Grant.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun FaserfAppUpdatedModal(
    previousVersion: String,
    currentVersion: String,
    releaseDate: String?,
    changelogEntries: List<ChangelogEntry>,
    fallbackSummary: String,
    deltaReport: PermissionDeltaReport,
    packageName: String,
    isTv: Boolean,
    onGrantPermission: (AutomationPermissionId) -> Unit,
    onMoreDetails: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    onAutoGrantAll: (() -> Unit)? = null,
    autoGrantBusy: Boolean = false,
    autoGrantEnabled: Boolean = true,
    autoGrantDisabledReason: String = "",
    autoGrantError: Boolean = false,
    autoGrantStatus: String = "",
    accessibilityComponent: String = "",
    notificationListenerComponent: String = "",
) {
    val backSlide = remember { Animatable(0f) }
    PredictiveBackSlideHandler(progress = backSlide, enabled = true, onBack = onDismiss)
    val primaryFocus = remember { FocusRequester() }
    LaunchedEffect(isTv) {
        if (isTv) {
            androidx.compose.runtime.withFrameNanos { }
            kotlinx.coroutines.delay(80L)
            runCatching { primaryFocus.requestFocus() }
        }
    }
    val formattedDate = remember(releaseDate) { formatIsoReleaseDate(releaseDate) }
    val expanded = remember { mutableStateMapOf<String, Boolean>() }

    if (isTv) {
        val scrimInteraction = remember { MutableInteractionSource() }
        Box(
            modifier = modifier
                .fillMaxSize()
                .background(Color(0xB8030712))
                .clickable(interactionSource = scrimInteraction, indication = null, onClick = {})
                .focusProperties { exit = { FocusRequester.Cancel } }
                .focusGroup(),
            contentAlignment = Alignment.Center,
        ) {
            Surface(
                shape = RoundedCornerShape(30.dp),
                color = Color(0xEC0F172A),
                modifier = Modifier
                    .fillMaxWidth(0.90f)
                    .fillMaxHeight(0.86f)
                    .border(1.dp, Color(0x3834D399), RoundedCornerShape(30.dp)),
            ) {
                Column(modifier = Modifier.fillMaxSize().padding(26.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    UpdatedModalHeader(previousVersion, currentVersion, formattedDate, isTv = true)
                    val rightPaneFocus = remember { FocusRequester() }
                    val rightScroll = rememberScrollState()
                    val rightCanScrollDown by remember { derivedStateOf { rightScroll.canScrollForward } }
                    Row(modifier = Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(22.dp)) {
                        Box(
                            modifier = Modifier.weight(0.46f).fillMaxHeight()
                                .clip(RoundedCornerShape(22.dp)).background(Color(0x66020617))
                                .padding(start = 14.dp, top = 14.dp, end = 14.dp, bottom = 6.dp)
                                .focusProperties { right = rightPaneFocus },
                        ) {
                            val currentNorm = VersionPrecedence.normalize(currentVersion)
                            ChangelogTvColumn(
                                fromVersion = previousVersion, toVersion = currentVersion,
                                entries = changelogEntries, expanded = expanded,
                                badgeFor = { _, entry ->
                                    val isInstalled = currentNorm.isNotEmpty() &&
                                        VersionPrecedence.normalize(entry.version).equals(currentNorm, ignoreCase = true)
                                    if (isInstalled) ChangelogBadge.INSTALLED else null
                                },
                                fallbackSummary = fallbackSummary, maxEntries = 3,
                            )
                        }
                        Box(
                            modifier = Modifier.weight(0.54f).fillMaxHeight()
                                .clip(RoundedCornerShape(22.dp)).background(Color(0x66020617))
                                .focusRequester(rightPaneFocus).focusGroup(),
                        ) {
                            Column(
                                modifier = Modifier.fillMaxSize().tvBottomScrollFade(rightCanScrollDown)
                                    .verticalScroll(rightScroll)
                                    .padding(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 28.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                PermissionDeltaSection(
                                    deltaReport = deltaReport, packageName = packageName, isTv = true,
                                    onGrantPermission = onGrantPermission, onAutoGrantAll = onAutoGrantAll,
                                    autoGrantBusy = autoGrantBusy, autoGrantEnabled = autoGrantEnabled,
                                    autoGrantDisabledReason = autoGrantDisabledReason,
                                    autoGrantError = autoGrantError, autoGrantStatus = autoGrantStatus,
                                    accessibilityComponent = accessibilityComponent,
                                    notificationListenerComponent = notificationListenerComponent,
                                )
                            }
                            if (rightCanScrollDown) {
                                TvScrollMorePill(Modifier.align(Alignment.BottomCenter).padding(bottom = 4.dp))
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Button(
                            onClick = onDismiss,
                            shape = RoundedCornerShape(999.dp),
                            modifier = Modifier.focusRequester(primaryFocus).faserfFocus(RoundedCornerShape(999.dp)),
                        ) {
                            Text(stringResource(R.string.update_modal_continue), fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 16.dp))
                        }
                        OutlinedButton(
                            onClick = onMoreDetails,
                            shape = RoundedCornerShape(999.dp),
                            modifier = Modifier.faserfFocus(RoundedCornerShape(999.dp)),
                        ) {
                            Text(stringResource(R.string.update_modal_more_details))
                        }
                    }
                }
            }
        }
    } else {
        FaserfUpdateBottomSheet(
            canDismiss = true,
            onDismiss = onDismiss,
            modifier = modifier.predictiveBackSlide(backSlide),
            topPeekPadding = 56.dp,
            maxHeight = 760.dp,
            headerContent = {
                UpdatedModalHeader(previousVersion, currentVersion, formattedDate, isTv = false)
            },
            scrollContent = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    ChangelogSectionBody(previousVersion, currentVersion, changelogEntries, fallbackSummary, expanded, isTv = false)
                    PermissionDeltaSection(
                        deltaReport = deltaReport,
                        packageName = packageName,
                        isTv = false,
                        onGrantPermission = onGrantPermission,
                        onAutoGrantAll = onAutoGrantAll,
                        autoGrantBusy = autoGrantBusy,
                        autoGrantEnabled = autoGrantEnabled,
                        autoGrantDisabledReason = autoGrantDisabledReason,
                        autoGrantError = autoGrantError,
                        autoGrantStatus = autoGrantStatus,
                        accessibilityComponent = accessibilityComponent,
                        notificationListenerComponent = notificationListenerComponent,
                    )
                }
            },
            footerContent = {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    OutlinedButton(
                        onClick = onMoreDetails,
                        shape = RoundedCornerShape(999.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(stringResource(R.string.update_modal_more_details))
                    }
                    Button(
                        onClick = onDismiss,
                        shape = RoundedCornerShape(999.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(stringResource(R.string.update_modal_continue), fontWeight = FontWeight.Bold)
                    }
                }
            },
        )
    }
}

@Composable
private fun UpdatedModalHeader(
    previousVersion: String,
    currentVersion: String,
    formattedDate: String?,
    isTv: Boolean,
) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(48.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(Brush.linearGradient(listOf(Color(0xFF10B981), Color(0xFF0EA5E9)))),
        ) {
            Icon(Icons.Rounded.Celebration, contentDescription = null, tint = Color.White, modifier = Modifier.size(26.dp))
        }
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                stringResource(R.string.update_modal_updated_title),
                style = if (isTv) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                color = if (isTv) Color.White else MaterialTheme.colorScheme.onSurface,
            )
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val showUpgradeJump = VersionPrecedence.isNewer(currentVersion, previousVersion)
                if (showUpgradeJump) {
                    Text(
                        "v${previousVersion.removePrefix("v")}",
                        fontSize = 12.sp,
                        color = if (isTv) Color(0xFF94A3B8) else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Icon(Icons.AutoMirrored.Rounded.ArrowForward, contentDescription = null, tint = Color(0xFF34D399), modifier = Modifier.size(13.dp))
                }
                Text(
                    "v${currentVersion.removePrefix("v")}",
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFF34D399),
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(Color(0x2810B981))
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                )
                formattedDate?.let { d ->
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Icon(Icons.Rounded.CalendarToday, contentDescription = null, tint = Color(0xFF94A3B8), modifier = Modifier.size(12.dp))
                        Text(d, fontSize = 11.5.sp, color = Color(0xFF94A3B8))
                    }
                }
            }
        }
    }
}

@Composable
private fun ChangelogSectionBody(
    previousVersion: String,
    currentVersion: String,
    entries: List<ChangelogEntry>,
    fallbackSummary: String,
    expanded: androidx.compose.runtime.snapshots.SnapshotStateMap<String, Boolean>,
    isTv: Boolean,
) {
    if (entries.isNotEmpty()) {
        val currentNorm = VersionPrecedence.normalize(currentVersion)
        val showJump = VersionPrecedence.isNewer(currentVersion, previousVersion)
        if (showJump) {
            ChangelogUpdateSummaryCard(fromVersion = previousVersion, toVersion = currentVersion, entries = entries)
        }
        val shown = entries.take(3)
        shown.forEachIndexed { idx, entry ->
            val isExpanded = expanded[entry.version] ?: (idx == 0)
            val isInstalledEntry = currentNorm.isNotEmpty() &&
                VersionPrecedence.normalize(entry.version).equals(currentNorm, ignoreCase = true)
            ChangelogReleaseRow(
                entry = entry,
                badge = if (isInstalledEntry) ChangelogBadge.INSTALLED else null,
                isFirst = idx == 0,
                isLast = idx == shown.lastIndex,
                expanded = isExpanded,
                onToggle = { expanded[entry.version] = !isExpanded },
            )
        }
    } else if (fallbackSummary.isNotBlank()) {
        Text(
            stringResource(R.string.update_whats_new_heading),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            color = if (isTv) Color.White else MaterialTheme.colorScheme.onSurface,
        )
        Text(
            fallbackSummary,
            style = MaterialTheme.typography.bodySmall,
            color = if (isTv) Color(0xFFCBD5E1) else MaterialTheme.colorScheme.onSurfaceVariant,
            lineHeight = 19.sp,
        )
    }
}

@Composable
private fun PermissionDeltaSection(
    deltaReport: PermissionDeltaReport,
    packageName: String,
    isTv: Boolean,
    onGrantPermission: (AutomationPermissionId) -> Unit,
    onAutoGrantAll: (() -> Unit)?,
    autoGrantBusy: Boolean,
    autoGrantEnabled: Boolean,
    autoGrantDisabledReason: String,
    autoGrantError: Boolean,
    autoGrantStatus: String,
    accessibilityComponent: String,
    notificationListenerComponent: String,
) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(Icons.Rounded.Security, contentDescription = null, tint = Color(0xFF38BDF8), modifier = Modifier.size(18.dp))
        Text(
            stringResource(R.string.update_modal_perms_heading),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            color = if (isTv) Color.White else MaterialTheme.colorScheme.onSurface,
        )
    }

    if (deltaReport.allHealthy) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(Color(0x2810B981))
                .padding(14.dp),
        ) {
            Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = Color(0xFF34D399), modifier = Modifier.size(20.dp))
            Text(
                stringResource(R.string.update_modal_perms_all_ok),
                style = MaterialTheme.typography.bodySmall,
                color = if (isTv) Color(0xFFD1FAE5) else MaterialTheme.colorScheme.onSurface,
            )
        }
        if (autoGrantStatus.isNotBlank()) {
            Text(
                autoGrantStatus,
                style = MaterialTheme.typography.bodySmall,
                color = if (isTv) Color(0xFF7DD3FC) else MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color(0x2238BDF8))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
            )
        }
        return
    }

    if (onAutoGrantAll != null) {
        Button(
            onClick = onAutoGrantAll,
            enabled = autoGrantEnabled && !autoGrantBusy,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth().let { if (isTv) it.faserfFocus(RoundedCornerShape(14.dp)) else it },
        ) {
            if (autoGrantBusy) {
                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
            } else {
                Icon(Icons.Rounded.Bolt, contentDescription = null, modifier = Modifier.size(17.dp))
            }
            Text(
                if (autoGrantBusy) stringResource(R.string.update_modal_auto_granting)
                else stringResource(R.string.update_modal_auto_grant),
                modifier = Modifier.padding(start = 6.dp),
            )
        }
        if (!autoGrantEnabled && autoGrantDisabledReason.isNotBlank()) {
            Text(
                autoGrantDisabledReason,
                style = MaterialTheme.typography.bodySmall,
                color = if (isTv) Color(0xFF94A3B8) else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
    if (autoGrantStatus.isNotBlank()) {
        val isZeroOrErr = autoGrantError ||
            autoGrantStatus.contains("0/") ||
            autoGrantStatus.contains("denied", ignoreCase = true) ||
            autoGrantStatus.contains("abgelehnt", ignoreCase = true) ||
            autoGrantStatus.contains("not active", ignoreCase = true) ||
            autoGrantStatus.contains("nicht aktiv", ignoreCase = true)
        Text(
            autoGrantStatus,
            style = MaterialTheme.typography.bodySmall,
            color = if (isZeroOrErr) Color(0xFFFCA5A5) else Color(0xFF7DD3FC),
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(if (isZeroOrErr) Color(0x28EF4444) else Color(0x2238BDF8))
                .padding(horizontal = 12.dp, vertical = 8.dp),
        )
    }

    if (deltaReport.newlyRequiredMissing.isNotEmpty()) {
        Text(
            stringResource(R.string.update_modal_perms_new_fmt, deltaReport.newlyRequiredMissing.size),
            fontSize = 11.5.sp,
            fontWeight = FontWeight.Bold,
            color = Color(0xFF38BDF8),
        )
        deltaReport.newlyRequiredMissing.forEach { item ->
            FaserfPermissionGuideCard(
                item = item,
                packageName = packageName,
                isTv = isTv,
                onGrant = { onGrantPermission(item.id) },
                isNewlyRequired = true,
                initiallyExpanded = true,
                accessibilityComponent = accessibilityComponent,
                notificationListenerComponent = notificationListenerComponent,
            )
        }
    }

    val otherMissing = deltaReport.otherMissingEssential + deltaReport.otherMissingOptional
    if (otherMissing.isNotEmpty()) {
        Spacer(Modifier.height(2.dp))
        Text(
            stringResource(R.string.update_modal_perms_missing_fmt, otherMissing.size),
            fontSize = 11.5.sp,
            fontWeight = FontWeight.Bold,
            color = Color(0xFFFBBF24),
        )
        otherMissing.forEach { item ->
            FaserfPermissionGuideCard(
                item = item,
                packageName = packageName,
                isTv = isTv,
                onGrant = { onGrantPermission(item.id) },
                accessibilityComponent = accessibilityComponent,
                notificationListenerComponent = notificationListenerComponent,
            )
        }
    }
}
