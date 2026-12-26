// SPDX-License-Identifier: MIT
package de.faserf.settingsui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Sorts local first, then online alphabetically, then offline dimmed at the end. */
fun sortSettingsDevices(devices: List<SettingsDeviceTarget>): List<SettingsDeviceTarget> =
    devices.sortedWith(
        compareBy<SettingsDeviceTarget>(
            { !it.isLocal },
            { !it.online },
            { it.name.lowercase() },
        ),
    )

private fun platformIcon(platform: String): ImageVector = when (platform.lowercase()) {
    "android_tv", "tv", "google_tv", "leanback" -> Icons.Rounded.Tv
    "windows_desktop", "windows", "desktop", "pc" -> Icons.Rounded.Computer
    "web_pwa", "web", "pwa" -> Icons.Rounded.Language
    else -> Icons.Rounded.PhoneAndroid
}

private val OnlineDotColor = Color(0xFF34D399)
private val OfflineDotColor = Color(0xFF9CA3AF)

/**
 * Shared cross-device switcher chip bar rendered on Phone, 2-Pane Tablet/Foldable,
 * and Google TV Streamer settings shells.
 */
@Composable
fun SettingsDeviceSwitcherBar(
    deviceSwitcher: SettingsDeviceSwitcher,
    modifier: Modifier = Modifier,
    isTv: Boolean = false,
) {
    val ordered = remember(deviceSwitcher.devices) { sortSettingsDevices(deviceSwitcher.devices) }
    Column(
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = modifier.fillMaxWidth(),
    ) {
        if (!deviceSwitcher.statusLabel.isNullOrBlank()) {
            Text(
                text = deviceSwitcher.statusLabel,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                color = if (isTv) TvSettingsColors.MutedText else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
        ) {
            ordered.forEach { dev ->
                val selected = dev.id == deviceSwitcher.selectedDeviceId
                val bg = when {
                    isTv && selected -> TvSettingsColors.FocusPillBg
                    isTv -> TvSettingsColors.IdlePillBg
                    selected -> MaterialTheme.colorScheme.primaryContainer
                    else -> MaterialTheme.colorScheme.surfaceContainerHigh
                }
                val fg = when {
                    isTv && selected -> TvSettingsColors.FocusPillText
                    isTv -> TvSettingsColors.IdleText
                    selected -> MaterialTheme.colorScheme.onPrimaryContainer
                    else -> MaterialTheme.colorScheme.onSurface
                }
                val border = if (selected) {
                    BorderStroke(1.dp, if (isTv) TvSettingsColors.FocusPillBg else MaterialTheme.colorScheme.primary)
                } else {
                    null
                }
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = bg,
                    border = border,
                    modifier = Modifier
                        .alpha(if (dev.online || dev.isLocal) 1f else 0.45f)
                        .clickable { deviceSwitcher.onSelectDevice(dev.id) },
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = if (isTv) 6.dp else 8.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(if (dev.online || dev.isLocal) OnlineDotColor else OfflineDotColor),
                        )
                        Icon(
                            imageVector = platformIcon(dev.platform),
                            contentDescription = dev.platform,
                            tint = fg,
                            modifier = Modifier.size(14.dp),
                        )
                        Text(
                            text = if (dev.isLocal) "${dev.name} (This device)" else dev.name,
                            color = fg,
                            fontSize = if (isTv) 11.sp else 12.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (!dev.online && !dev.isLocal) {
                            Text(
                                text = dev.lastSeenLabel?.let { "Offline · $it" } ?: "Offline",
                                color = fg.copy(alpha = 0.7f),
                                fontSize = 10.sp,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }
    }
}
