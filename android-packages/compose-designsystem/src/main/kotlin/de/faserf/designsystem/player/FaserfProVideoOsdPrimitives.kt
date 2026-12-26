// SPDX-License-Identifier: MIT
package de.faserf.designsystem.player

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.ui.res.stringResource
import de.faserf.designsystem.R
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.designsystem.dpad.faserfFocus
import de.faserf.designsystem.tokens.FaserfDarkColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Immutable
data class ProTrackOption(
    val id: String,
    val label: String,
    val detail: String = "",
    val selected: Boolean = false,
)

@Immutable
data class ProContentStripItem(
    val id: String,
    val title: String,
    val subtitle: String = "",
    val badge: String = "",
    val active: Boolean = false,
)

object ProOsdFormatters {
    fun formatEndsAt(nowMs: Long, positionMs: Long, durationMs: Long, speed: Float = 1f): String? {
        if (durationMs <= 0L || positionMs >= durationMs) return null
        val safeSpeed = speed.coerceIn(0.25f, 8f)
        val remainingMs = ((durationMs - positionMs).coerceAtLeast(0L) / safeSpeed).toLong()
        val finishDate = Date(nowMs + remainingMs)
        return SimpleDateFormat("HH:mm", Locale.getDefault()).format(finishDate)
    }

    fun formatOffsetMs(offsetMs: Int): String = when {
        offsetMs == 0 -> "0 ms"
        offsetMs > 0 -> "+$offsetMs ms"
        else -> "$offsetMs ms"
    }
}

/**
 * Top header bar for Pro Video Player OSD showing title/episode subtitle,
 * live clock, `Ends at HH:MM` pill, active Sleep Timer badge, and trailing action slot.
 */
@Composable
fun ProOsdTopHeader(
    title: String,
    subtitle: String,
    endsAtLabel: String?,
    modifier: Modifier = Modifier,
    clockLabel: String? = null,
    sleepTimerLabel: String? = null,
    speedBoostActive: Boolean = false,
    trailingActions: @Composable () -> Unit = {},
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = title,
                color = Color.White,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle.isNotBlank()) {
                Text(
                    text = subtitle,
                    color = Color(0xCCFFFFFF),
                    fontSize = 12.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (speedBoostActive) {
            ProMetaPill(icon = Icons.Rounded.FastForward, text = "2.0x", tint = Color(0xFF38BDF8))
        }
        if (!sleepTimerLabel.isNullOrBlank()) {
            ProMetaPill(icon = Icons.Rounded.Bedtime, text = sleepTimerLabel, tint = Color(0xFFA78BFA))
        }
        if (!endsAtLabel.isNullOrBlank()) {
            ProMetaPill(icon = Icons.Rounded.Schedule, text = "Ends $endsAtLabel", tint = Color(0xFFE2E8F0))
        }
        if (!clockLabel.isNullOrBlank()) {
            Text(clockLabel, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        }
        trailingActions()
    }
}

@Composable
private fun ProMetaPill(icon: androidx.compose.ui.graphics.vector.ImageVector, text: String, tint: Color) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        modifier = Modifier
            .background(Color(0x99070B14), RoundedCornerShape(999.dp))
            .border(0.75.dp, tint.copy(alpha = 0.45f), RoundedCornerShape(999.dp))
            .padding(horizontal = 9.dp, vertical = 4.dp),
    ) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(13.dp))
        Text(text, color = Color.White, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

/** Skip Intro / Credits pill with optional auto-skip countdown and Dismiss button. */
@Composable
fun ProSkipSegmentButton(
    label: String,
    autoSkipSeconds: Int?,
    onSkip: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(modifier = modifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(
            onClick = onSkip,
            shape = RoundedCornerShape(999.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color(0xFF070B14)),
            modifier = Modifier.faserfFocus(RoundedCornerShape(999.dp), accent = Color(0xFF38BDF8)),
        ) {
            val suffix = autoSkipSeconds?.takeIf { it > 0 }?.let { " (${it}s)" }.orEmpty()
            Text("$label$suffix", fontWeight = FontWeight.Bold)
        }
        Surface(
            onClick = onDismiss,
            shape = RoundedCornerShape(999.dp),
            color = Color(0xAA0F172A),
            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.28f)),
            modifier = Modifier.faserfFocus(RoundedCornerShape(999.dp)),
        ) {
            Text(
                "Dismiss",
                color = Color.White,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            )
        }
    }
}

/**
 * Side-by-side 2-column Audio & Subtitle selector sheet with live ±50ms sync offset steppers.
 */
@Composable
fun ProSplitTrackSheet(
    audioTracks: List<ProTrackOption>,
    subtitleTracks: List<ProTrackOption>,
    audioOffsetMs: Int,
    subtitleOffsetMs: Int,
    onSelectAudio: (String) -> Unit,
    onSelectSubtitle: (String) -> Unit,
    onAudioOffsetChange: (Int) -> Unit,
    onSubtitleOffsetChange: (Int) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    extraFooter: (@Composable () -> Unit)? = null,
) {
    val shape = RoundedCornerShape(24.dp)
    Surface(
        modifier = modifier
            .widthIn(max = 760.dp)
            .fillMaxWidth(),
        shape = shape,
        color = Color(0xF00B1220),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.14f)),
    ) {
        Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.ds_audio_and_subtitles), color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                Text(
                    "Done",
                    color = MaterialTheme.colorScheme.primary,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.clip(RoundedCornerShape(999.dp)).clickable(onClick = onDismiss).padding(horizontal = 12.dp, vertical = 6.dp),
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth().height(250.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                TrackColumn(
                    header = "Audio",
                    tracks = audioTracks,
                    offsetMs = audioOffsetMs,
                    onSelect = onSelectAudio,
                    onOffsetChange = onAudioOffsetChange,
                    modifier = Modifier.weight(1f),
                )
                VerticalDivider(color = Color.White.copy(alpha = 0.12f))
                TrackColumn(
                    header = "Subtitles",
                    tracks = subtitleTracks,
                    offsetMs = subtitleOffsetMs,
                    onSelect = onSelectSubtitle,
                    onOffsetChange = onSubtitleOffsetChange,
                    modifier = Modifier.weight(1f),
                )
            }
            extraFooter?.invoke()
        }
    }
}

@Composable
private fun TrackColumn(
    header: String,
    tracks: List<ProTrackOption>,
    offsetMs: Int,
    onSelect: (String) -> Unit,
    onOffsetChange: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(header, color = FaserfDarkColors.TextMuted, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            IconButton(onClick = { onOffsetChange(offsetMs - 50) }, modifier = Modifier.size(28.dp)) {
                Icon(Icons.Rounded.Remove, "Delay -50ms", tint = Color.White, modifier = Modifier.size(16.dp))
            }
            Text(ProOsdFormatters.formatOffsetMs(offsetMs), color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
            IconButton(onClick = { onOffsetChange(offsetMs + 50) }, modifier = Modifier.size(28.dp)) {
                Icon(Icons.Rounded.Add, "Delay +50ms", tint = Color.White, modifier = Modifier.size(16.dp))
            }
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            items(tracks, key = { it.id }) { track ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (track.selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.22f) else Color.White.copy(alpha = 0.04f))
                        .faserfFocus(RoundedCornerShape(12.dp))
                        .clickable { onSelect(track.id) }
                        .padding(horizontal = 10.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(track.label, color = Color.White, fontSize = 13.sp, fontWeight = if (track.selected) FontWeight.Bold else FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (track.detail.isNotBlank()) {
                            Text(track.detail, color = FaserfDarkColors.TextMuted, fontSize = 10.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    if (track.selected) {
                        Icon(Icons.Rounded.Check, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
                    }
                }
            }
        }
    }
}

/** Pull-up horizontal content strip inside the player for Episodes / Chapters / Queue. */
@Composable
fun ProContentStripDrawer(
    title: String,
    items: List<ProContentStripItem>,
    onSelect: (ProContentStripItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (items.isEmpty()) return
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = title,
            color = Color(0xCCFFFFFF),
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            items(items, key = { it.id }) { item ->
                val shape = RoundedCornerShape(14.dp)
                Surface(
                    onClick = { onSelect(item) },
                    shape = shape,
                    color = if (item.active) MaterialTheme.colorScheme.primary.copy(alpha = 0.25f) else Color(0xCC0B1220),
                    border = BorderStroke(
                        1.dp,
                        if (item.active) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.14f),
                    ),
                    modifier = Modifier.widthIn(min = 150.dp, max = 220.dp).faserfFocus(shape),
                ) {
                    Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        if (item.badge.isNotBlank()) {
                            Text(item.badge, color = MaterialTheme.colorScheme.primary, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                        }
                        Text(item.title, color = Color.White, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (item.subtitle.isNotBlank()) {
                            Text(item.subtitle, color = FaserfDarkColors.TextMuted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
}
