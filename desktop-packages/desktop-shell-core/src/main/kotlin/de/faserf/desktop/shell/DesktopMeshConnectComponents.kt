// SPDX-License-Identifier: MIT
package de.faserf.desktop.shell

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.mesh.MeshConnectAction
import de.faserf.mesh.MeshDevice
import de.faserf.mesh.MeshPlatform
import de.faserf.mesh.MeshPlaybackState
import de.faserf.mesh.sortMeshDevices

/** Reusable Spotify-Connect device strip for Desktop shells. */
@Composable
fun DesktopMeshDeviceStrip(
    devices: List<MeshDevice>,
    selectedDeviceId: String?,
    onSelectDevice: (MeshDevice) -> Unit,
    modifier: Modifier = Modifier,
) {
    val ordered = sortMeshDevices(devices)
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ordered.forEach { dev ->
            val selected = dev.deviceId == selectedDeviceId
            val icon = when (dev.platform) {
                MeshPlatform.ANDROID_PHONE -> Icons.Default.PhoneAndroid
                MeshPlatform.ANDROID_TV -> Icons.Default.Tv
                MeshPlatform.WINDOWS_DESKTOP -> Icons.Default.Computer
                MeshPlatform.WEB_PWA -> Icons.Default.Language
            }
            Surface(
                modifier = Modifier
                    .alpha(if (dev.online) 1f else 0.45f)
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(enabled = dev.online) { onSelectDevice(dev) },
                shape = RoundedCornerShape(10.dp),
                color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                border = if (selected) BorderStroke(1.dp, MaterialTheme.colorScheme.primary) else null,
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(if (dev.online) Color(0xFF22C55E) else Color(0xFF6B7280)),
                    )
                    Icon(icon, contentDescription = null, modifier = Modifier.size(15.dp))
                    Text(
                        text = if (dev.isLocal) "${dev.name} (This)" else dev.name,
                        fontSize = 12.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/** Reusable remote playback mini-bar for controlling another fleet device. */
@Composable
fun DesktopMeshConnectMiniBar(
    targetDevice: MeshDevice,
    playback: MeshPlaybackState,
    onCommand: (MeshConnectAction, Double?, Boolean?, String?) -> Unit,
    onTransferHere: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)),
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Playing on ${targetDevice.name}",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        text = playback.title.ifBlank { "Untitled" },
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (playback.artist.isNotBlank()) {
                        Text(text = playback.artist, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { onCommand(MeshConnectAction.SHUFFLE, null, !playback.shuffle, null) }) {
                        Icon(
                            Icons.Default.Shuffle,
                            contentDescription = "Shuffle",
                            tint = if (playback.shuffle) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    IconButton(onClick = { onCommand(MeshConnectAction.PREVIOUS, null, null, null) }) {
                        Icon(Icons.Default.SkipPrevious, contentDescription = "Previous")
                    }
                    IconButton(onClick = { onCommand(MeshConnectAction.TOGGLE, null, null, null) }) {
                        Icon(
                            if (playback.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                            contentDescription = "Play or pause",
                        )
                    }
                    IconButton(onClick = { onCommand(MeshConnectAction.NEXT, null, null, null) }) {
                        Icon(Icons.Default.SkipNext, contentDescription = "Next")
                    }
                    val nextRepeat = when (playback.repeatMode) {
                        "off" -> "all"
                        "all" -> "one"
                        else -> "off"
                    }
                    IconButton(onClick = { onCommand(MeshConnectAction.REPEAT, null, null, nextRepeat) }) {
                        Icon(
                            Icons.Default.Repeat,
                            contentDescription = "Repeat",
                            tint = if (playback.repeatMode != "off") MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Button(onClick = onTransferHere) {
                        Icon(Icons.Default.SwapHoriz, contentDescription = null, modifier = Modifier.size(16.dp))
                        Text(" Move here", fontSize = 12.sp)
                    }
                }
            }
            if (playback.durationMs > 0L) {
                Slider(
                    value = (playback.positionMs.toFloat() / playback.durationMs.toFloat()).coerceIn(0f, 1f),
                    onValueChangeFinished = null,
                    onValueChange = { frac ->
                        onCommand(MeshConnectAction.SEEK, (frac * playback.durationMs).toDouble(), null, null)
                    },
                )
            }
        }
    }
}

/** Compact "Continue here" bar showing online sibling devices with live activities. */
@Composable
fun DesktopContinueHereBar(
    devices: List<MeshDevice>,
    onPullHere: (MeshDevice) -> Unit,
    modifier: Modifier = Modifier,
) {
    val active = devices.filter { !it.isLocal && it.online && it.activeActivity != null }
    if (active.isEmpty()) return
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        active.forEach { dev ->
            val act = dev.activeActivity ?: return@forEach
            Surface(
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .clickable { onPullHere(dev) },
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.secondaryContainer,
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Default.SwapHoriz, contentDescription = null, modifier = Modifier.size(15.dp))
                    Text(
                        text = "Continue ${act.title.ifBlank { act.appId }} from ${dev.name}",
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
