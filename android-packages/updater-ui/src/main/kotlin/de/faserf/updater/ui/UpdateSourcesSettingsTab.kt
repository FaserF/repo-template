// SPDX-License-Identifier: MIT
package de.faserf.updater.ui

import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Science
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.faserf.designsystem.components.LocalBottomBarInsetDp
import de.faserf.designsystem.dpad.faserfFocus
import de.faserf.designsystem.glass.GlassSurface
import de.faserf.updater.UpdateScheduleInterval

/** Configuration model for Tab 3 (`Sources & Settings`) of the unified Updater Hub. */
data class UpdateSettingsUiModel(
    val scheduleInterval: UpdateScheduleInterval = UpdateScheduleInterval.DAILY,
    val backgroundNotificationsEnabled: Boolean = true,
    val notificationPermissionGranted: Boolean = true,
    val wifiOnlyMeteredGuard: Boolean = true,
    val includePrerelease: Boolean = false,
    val isDevBuild: Boolean = false,
    val localNetworkPermissionNeeded: Boolean = false,
    val isGerman: Boolean = false,
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun UpdateSourcesSettingsTab(
    settings: UpdateSettingsUiModel,
    onSelectInterval: (UpdateScheduleInterval) -> Unit,
    onToggleBackgroundNotifications: (Boolean) -> Unit,
    onRequestNotificationPermission: () -> Unit,
    onToggleMeteredGuard: (Boolean) -> Unit,
    onTogglePrerelease: (Boolean) -> Unit,
    onRequestLocalNetworkPermission: () -> Unit,
    onResetIgnoredVersion: (() -> Unit)? = null,
    ignoredVersion: String? = null,
    isTv: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val bottomInset = LocalBottomBarInsetDp.current
    val hPad = if (isTv) 32.dp else 16.dp

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = hPad, end = hPad, top = 12.dp, bottom = bottomInset + 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "schedule") {
            GlassSurface(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp)) {
                Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Icon(Icons.Rounded.Schedule, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Text(stringResource(R.string.update_settings_interval_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        UpdateScheduleInterval.entries.forEach { interval ->
                            val selected = interval == settings.scheduleInterval
                            FilterChip(
                                selected = selected,
                                onClick = { onSelectInterval(interval) },
                                label = { Text(if (settings.isGerman) interval.labelDe else interval.labelEn) },
                                modifier = if (isTv) Modifier.faserfFocus(RoundedCornerShape(10.dp)) else Modifier,
                            )
                        }
                    }
                }
            }
        }

        item(key = "notifications") {
            GlassSurface(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp)) {
                Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Icon(Icons.Rounded.NotificationsActive, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Column(modifier = Modifier.weight(1f)) {
                            Text(stringResource(R.string.update_settings_bg_notifs_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            Text(stringResource(R.string.update_settings_bg_notifs_summary), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Switch(
                            checked = settings.backgroundNotificationsEnabled,
                            onCheckedChange = onToggleBackgroundNotifications,
                            modifier = if (isTv) Modifier.faserfFocus(CircleShape) else Modifier,
                        )
                    }
                    if (!settings.notificationPermissionGranted) {
                        Button(
                            onClick = onRequestNotificationPermission,
                            modifier = Modifier.fillMaxWidth().let { if (isTv) it.faserfFocus(CircleShape) else it },
                        ) {
                            Text(stringResource(R.string.update_settings_enable_notifs_cta))
                        }
                    }
                }
            }
        }

        item(key = "channel") {
            GlassSurface(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp)) {
                Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Icon(Icons.Rounded.Science, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Column(modifier = Modifier.weight(1f)) {
                            Text(stringResource(R.string.update_settings_prerelease_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            Text(
                                text = if (settings.isDevBuild) stringResource(R.string.update_settings_prerelease_locked_dev)
                                else stringResource(R.string.update_settings_prerelease_summary),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = settings.includePrerelease || settings.isDevBuild,
                            enabled = !settings.isDevBuild,
                            onCheckedChange = onTogglePrerelease,
                            modifier = if (isTv) Modifier.faserfFocus(CircleShape) else Modifier,
                        )
                    }
                }
            }
        }

        item(key = "network") {
            GlassSurface(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp)) {
                Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Icon(Icons.Rounded.Wifi, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Column(modifier = Modifier.weight(1f)) {
                            Text(stringResource(R.string.update_settings_metered_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            Text(stringResource(R.string.update_settings_metered_summary), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Switch(
                            checked = settings.wifiOnlyMeteredGuard,
                            onCheckedChange = onToggleMeteredGuard,
                            modifier = if (isTv) Modifier.faserfFocus(CircleShape) else Modifier,
                        )
                    }
                    if (Build.VERSION.SDK_INT >= 37 && settings.localNetworkPermissionNeeded) {
                        Spacer(Modifier.height(2.dp))
                        Text(stringResource(R.string.update_settings_local_net_desc), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        OutlinedButton(
                            onClick = onRequestLocalNetworkPermission,
                            modifier = Modifier.fillMaxWidth().let { if (isTv) it.faserfFocus(CircleShape) else it },
                        ) {
                            Text(stringResource(R.string.update_settings_local_net_cta))
                        }
                    }
                }
            }
        }

        if (!ignoredVersion.isNullOrBlank() && onResetIgnoredVersion != null) {
            item(key = "ignored_version") {
                GlassSurface(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(18.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(stringResource(R.string.update_settings_ignored_title), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            Text("v${ignoredVersion.removePrefix("v")}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        OutlinedButton(
                            onClick = onResetIgnoredVersion,
                            modifier = if (isTv) Modifier.faserfFocus(CircleShape) else Modifier,
                        ) { Text(stringResource(R.string.update_settings_ignored_reset)) }
                    }
                }
            }
        }
    }
}
