// SPDX-License-Identifier: MIT
package de.faserf.desktop.shell

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.StopCircle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.mesh.SharedParticipantStatus
import de.faserf.mesh.SharedPlaybackMode
import de.faserf.mesh.SharedQueueMode
import de.faserf.mesh.SharedSessionAppKind
import de.faserf.mesh.SharedSessionConfig
import de.faserf.mesh.SharedSessionParticipant
import de.faserf.mesh.SharedSessionPermissions
import de.faserf.mesh.SharedSessionState
import kotlin.math.roundToInt

private val SessionOnlineGreen = Color(0xFF22C55E)
private val SessionPendingAmber = Color(0xFFF59E0B)

/** Dialog for creating and configuring a shareable multi-guest session on Desktop. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DesktopCreateSessionDialog(
    initialTitle: String = "Shared Session",
    initialConfig: SharedSessionConfig = SharedSessionConfig(),
    onDismiss: () -> Unit,
    onCreate: (title: String, config: SharedSessionConfig, password: String?) -> Unit,
) {
    var title by remember { mutableStateOf(initialTitle) }
    var appKind by remember { mutableStateOf(initialConfig.appKind) }
    var playbackMode by remember { mutableStateOf(initialConfig.playbackMode) }
    var queueMode by remember { mutableStateOf(initialConfig.queueMode) }
    var password by remember { mutableStateOf("") }
    var maxParticipants by remember { mutableFloatStateOf(initialConfig.maxParticipants.toFloat()) }
    var knockToJoin by remember { mutableStateOf(initialConfig.knockToJoin) }
    var voteToSkip by remember { mutableFloatStateOf(initialConfig.voteToSkipThreshold.toFloat()) }
    var rateLimit by remember { mutableFloatStateOf(initialConfig.guestRateLimitPerMin.toFloat()) }
    var permissions by remember { mutableStateOf(initialConfig.permissions) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Create Shared Session", fontWeight = FontWeight.SemiBold) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Session title") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text("App", style = MaterialTheme.typography.labelMedium)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    SharedSessionAppKind.entries.forEach { kind ->
                        FilterChip(
                            selected = appKind == kind,
                            onClick = { appKind = kind },
                            label = { Text(kind.displayLabel, fontSize = 12.sp) },
                        )
                    }
                }
                Text("Playback mode", style = MaterialTheme.typography.labelMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SharedPlaybackMode.entries.forEach { mode ->
                        FilterChip(
                            selected = playbackMode == mode,
                            onClick = { playbackMode = mode },
                            label = { Text(mode.displayLabel, fontSize = 12.sp) },
                        )
                    }
                }
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("Password / PIN (optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                LabeledSliderRow(
                    label = "Max participants",
                    valueText = maxParticipants.roundToInt().toString(),
                    value = maxParticipants,
                    valueRange = 2f..50f,
                    onValueChange = { maxParticipants = it },
                )
                ToggleSettingRow("Knock to join (host approves)", knockToJoin) { knockToJoin = it }
                ToggleSettingRow("Fair round-robin queue", queueMode == SharedQueueMode.ROUND_ROBIN) { enabled ->
                    queueMode = if (enabled) SharedQueueMode.ROUND_ROBIN else SharedQueueMode.FIFO
                }
                LabeledSliderRow(
                    label = "Vote-to-skip threshold",
                    valueText = "${(voteToSkip * 100f).roundToInt()}%",
                    value = voteToSkip,
                    valueRange = 0f..1f,
                    onValueChange = { voteToSkip = it },
                )
                LabeledSliderRow(
                    label = "Guest rate limit",
                    valueText = "${rateLimit.roundToInt()}/min",
                    value = rateLimit,
                    valueRange = 1f..60f,
                    onValueChange = { rateLimit = it },
                )
                HorizontalDivider()
                Text("Guest permissions", style = MaterialTheme.typography.labelMedium)
                PermissionSwitches(permissions) { permissions = it }
            }
        },
        dismissButton = {
            OutlinedButton(onClick = onDismiss) { Text("Cancel") }
        },
        confirmButton = {
            Button(
                onClick = {
                    val trimmedPassword = password.trim().ifEmpty { null }
                    val config = initialConfig.copy(
                        appKind = appKind,
                        playbackMode = playbackMode,
                        queueMode = queueMode,
                        maxParticipants = maxParticipants.roundToInt().coerceIn(2, 50),
                        passwordRequired = trimmedPassword != null,
                        knockToJoin = knockToJoin,
                        voteToSkipThreshold = voteToSkip.toDouble().coerceIn(0.0, 1.0),
                        guestRateLimitPerMin = rateLimit.roundToInt().coerceIn(1, 60),
                        permissions = permissions,
                    )
                    onCreate(title.trim().ifEmpty { initialTitle }, config, trimmedPassword)
                },
            ) {
                Text("Create")
            }
        },
    )
}

/** Compact live banner showing share link, pending/online guests, rotate link, and end session. */
@Composable
fun DesktopActiveSessionBanner(
    state: SharedSessionState,
    shareUrl: String,
    onCopyLink: (String) -> Unit,
    onApproveGuest: (String) -> Unit,
    onKickGuest: (String) -> Unit,
    onRotateLink: () -> Unit,
    onEndSession: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val activeGuests = state.participants.filter { it.status == SharedParticipantStatus.ACTIVE }
    val pendingGuests = state.participants.filter { it.status == SharedParticipantStatus.PENDING }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "${state.title} · ${state.config.appKind.displayLabel}",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "${activeGuests.size}/${state.config.maxParticipants} online · ${pendingGuests.size} pending",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedButton(onClick = onRotateLink) {
                        Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                        Text(" Rotate Link", fontSize = 12.sp)
                    }
                    Button(
                        onClick = onEndSession,
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    ) {
                        Icon(Icons.Default.StopCircle, contentDescription = null, modifier = Modifier.size(16.dp))
                        Text(" End Session", fontSize = 12.sp)
                    }
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(MaterialTheme.colorScheme.surface)
                    .padding(horizontal = 10.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = shareUrl,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = { onCopyLink(shareUrl) }) {
                    Icon(Icons.Default.ContentCopy, contentDescription = "Copy share link", modifier = Modifier.size(18.dp))
                }
            }
            val visibleGuests = (pendingGuests + activeGuests)
            if (visibleGuests.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    visibleGuests.forEach { participant ->
                        ParticipantRow(
                            participant = participant,
                            onApprove = { onApproveGuest(participant.guestId) },
                            onKick = { onKickGuest(participant.guestId) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PermissionSwitches(
    permissions: SharedSessionPermissions,
    onChange: (SharedSessionPermissions) -> Unit,
) {
    ToggleSettingRow("View queue", permissions.queueView) { onChange(permissions.copy(queueView = it)) }
    ToggleSettingRow("Add to queue", permissions.queueAdd) { onChange(permissions.copy(queueAdd = it)) }
    ToggleSettingRow("Remove own items", permissions.queueRemoveOwn) { onChange(permissions.copy(queueRemoveOwn = it)) }
    ToggleSettingRow("Remove any item", permissions.queueRemoveAny) { onChange(permissions.copy(queueRemoveAny = it)) }
    ToggleSettingRow("Reorder queue", permissions.queueReorder) { onChange(permissions.copy(queueReorder = it)) }
    ToggleSettingRow("Play / pause", permissions.playbackPlayPause) { onChange(permissions.copy(playbackPlayPause = it)) }
    ToggleSettingRow("Skip track", permissions.playbackSkip) { onChange(permissions.copy(playbackSkip = it)) }
    ToggleSettingRow("Seek position", permissions.playbackSeek) { onChange(permissions.copy(playbackSeek = it)) }
    ToggleSettingRow("Volume control", permissions.volumeControl) { onChange(permissions.copy(volumeControl = it)) }
}

@Composable
private fun ToggleSettingRow(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text = label, fontSize = 13.sp, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun LabeledSliderRow(
    label: String,
    valueText: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(text = label, fontSize = 13.sp)
            Text(text = valueText, fontSize = 13.sp, fontWeight = FontWeight.Medium)
        }
        Slider(value = value, valueRange = valueRange, onValueChange = onValueChange)
    }
}

@Composable
private fun ParticipantRow(
    participant: SharedSessionParticipant,
    onApprove: () -> Unit,
    onKick: () -> Unit,
) {
    val isPending = participant.status == SharedParticipantStatus.PENDING
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(if (isPending) SessionPendingAmber else SessionOnlineGreen),
            )
            Text(
                text = buildString {
                    append(participant.displayName)
                    if (participant.isHost) append(" (Host)")
                    if (isPending) append(" · Waiting")
                },
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (!participant.isHost) {
            Row {
                if (isPending) {
                    IconButton(onClick = onApprove) {
                        Icon(Icons.Default.Check, contentDescription = "Approve guest", tint = SessionOnlineGreen, modifier = Modifier.size(18.dp))
                    }
                }
                IconButton(onClick = onKick) {
                    Icon(Icons.Default.Close, contentDescription = "Kick guest", tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(18.dp))
                }
            }
        }
    }
}
