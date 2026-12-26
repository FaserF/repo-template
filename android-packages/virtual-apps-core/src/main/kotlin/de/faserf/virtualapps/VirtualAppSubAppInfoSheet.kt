// SPDX-License-Identifier: MIT
package de.faserf.virtualapps

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.OpenInBrowser
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.res.stringResource
import de.faserf.virtualapps.R
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.faserf.designsystem.dpad.faserfFocus
import de.faserf.ecosystem.logging.FaserfLogger

/**
 * Reusable Material 3 / Android TV-focusable "Sub-App Info" sheet that gives every Virtual App
 * the native Android App Info experience: OS Notification Channel settings, System App Drawer
 * alias toggle (13 Core apps), Pin to Home, Open Subdomain PWA, and Clear Sub-App Cache.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VirtualAppSubAppInfoSheet(
    manifest: VirtualAppManifest,
    isTv: Boolean,
    aliasEnabled: Boolean = false,
    onToggleAlias: ((Boolean) -> Unit)? = null,
    onPinShortcut: (() -> Unit)? = null,
    pwaUrl: String? = null,
    onClearCache: (() -> Unit)? = null,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = Color(manifest.accentColorArgb),
                    modifier = Modifier.size(44.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Apps,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.padding(10.dp),
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = manifest.title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = "${manifest.virtualPackage} · ${manifest.notificationChannelId}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (manifest.subtitle.isNotBlank()) {
                Text(
                    text = manifest.subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))

            InfoActionRow(
                icon = Icons.Rounded.Notifications,
                title = "Notification Channel Settings",
                subtitle = "Configure sound, priority, badges & bubbles",
                isTv = isTv,
                onClick = {
                    openChannelNotificationSettings(context, manifest.notificationChannelId)
                    onDismiss()
                },
            )
            if (manifest.hasSystemAlias && onToggleAlias != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(if (isTv) Modifier.faserfFocus(RoundedCornerShape(12.dp)) else Modifier)
                        .clickable { onToggleAlias(!aliasEnabled) }
                        .padding(horizontal = 8.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Icon(Icons.Rounded.Apps, contentDescription = null)
                    Column(modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.vapp_show_in_app_drawer), style = MaterialTheme.typography.bodyLarge)
                        Text(
                            "Expose as standalone launcher icon",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(checked = aliasEnabled, onCheckedChange = onToggleAlias)
                }
            }
            if (onPinShortcut != null) {
                InfoActionRow(
                    icon = Icons.Rounded.PushPin,
                    title = "Pin to Home Screen",
                    subtitle = "Create a dedicated home shortcut",
                    isTv = isTv,
                    onClick = {
                        onPinShortcut()
                        onDismiss()
                    },
                )
            }
            if (!pwaUrl.isNullOrBlank()) {
                InfoActionRow(
                    icon = Icons.Rounded.OpenInBrowser,
                    title = "Open Subdomain PWA",
                    subtitle = pwaUrl,
                    isTv = isTv,
                    onClick = {
                        runCatching {
                            context.startActivity(
                                Intent(Intent.ACTION_VIEW, Uri.parse(pwaUrl)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                            )
                        }.onFailure { FaserfLogger.w("SubAppInfoSheet", "Failed opening PWA URL", it) }
                        onDismiss()
                    },
                )
            }
            if (onClearCache != null) {
                InfoActionRow(
                    icon = Icons.Rounded.DeleteSweep,
                    title = "Clear Sub-App Cache",
                    subtitle = "Reset temporary state without losing login",
                    isTv = isTv,
                    onClick = {
                        onClearCache()
                        onDismiss()
                    },
                )
            }
            Spacer(modifier = Modifier.height(20.dp))
        }
    }
}

@Composable
private fun InfoActionRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    isTv: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (isTv) Modifier.faserfFocus(RoundedCornerShape(12.dp)) else Modifier)
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(icon, contentDescription = null)
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Opens the OS Notification Channel settings screen for a specific Virtual App channel. */
fun openChannelNotificationSettings(context: Context, channelId: String) {
    val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS).apply {
            putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            putExtra(Settings.EXTRA_CHANNEL_ID, channelId)
        }
    } else {
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
    }.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { context.startActivity(intent) }
        .onFailure { FaserfLogger.w("SubAppInfoSheet", "Unable to open notification channel settings", it) }
}
