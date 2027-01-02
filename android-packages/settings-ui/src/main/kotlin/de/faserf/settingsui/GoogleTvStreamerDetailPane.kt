// SPDX-License-Identifier: MIT
package de.faserf.settingsui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.ecosystem.logging.FaserfLogger
import de.faserf.settingsui.sound.SoundCue

/**
 * 2-pane Google TV Streamer drill-down view:
 * - Left 300.dp pane: breadcrumb trail, section title, and live focused-item preview
 * - Right pane: inverse focus pill list with theme-token 3.dp focus border
 */
@Composable
internal fun TvTwoPaneDetailView(
    rootTitle: String,
    breadcrumbs: List<String>,
    frame: SettingsNavFrame,
    restoreFocusEntryId: String?,
    onFocusRestored: () -> Unit,
    onHorizontalControlFocused: (Boolean) -> Unit = {},
    onBack: () -> Unit,
    onPushSubPage: (SettingsEntry.SubPage) -> Unit,
    onSoundCue: (SoundCue) -> Unit = {},
    customSlotRenderer: @Composable (slotKey: String) -> Unit = {},
) {
    val entryPairs = remember(frame) {
        val raw = frame.groups.flatMap { group ->
            group.entries
                .filter { it.isVisibleOn(SettingsFormFactor.TV) }
                .map { it to group.isCommunityPlugin }
        }
        val (avail, unavail) = raw.partition { it.first.available }
        avail + unavail
    }
    val entries = remember(entryPairs) { entryPairs.map { it.first } }
    var focusedEntry by remember(frame.id) { mutableStateOf(entries.firstOrNull()) }
    var activeChoice by remember { mutableStateOf<SettingsEntry.SingleChoice?>(null) }
    var activeInputEntry by remember { mutableStateOf<SettingsEntry?>(null) }
    val itemRequesters = remember(frame.id) { mutableStateMapOf<String, FocusRequester>() }

    LaunchedEffect(frame.id, entries, restoreFocusEntryId) {
        val targetId = restoreFocusEntryId ?: entries.firstOrNull()?.id ?: return@LaunchedEffect
        val req = itemRequesters[targetId] ?: entries.firstOrNull()?.id?.let { itemRequesters[it] } ?: return@LaunchedEffect
        try {
            req.requestFocus()
        } catch (t: Throwable) {
            FaserfLogger.d("GoogleTvDetail", "Detail initial focus deferred: ${t.message}")
        } finally {
            if (restoreFocusEntryId != null) onFocusRestored()
        }
    }

    Row(
        modifier = Modifier
            .fillMaxSize()
            .background(TvSettingsColors.OverlaySurface)
            .padding(horizontal = 48.dp, vertical = 32.dp),
    ) {
        Column(
            modifier = Modifier
                .width(300.dp)
                .fillMaxHeight()
                .padding(end = 28.dp),
            verticalArrangement = Arrangement.Center,
        ) {
            Text(
                text = (listOf(rootTitle) + breadcrumbs).joinToString("  ›  "),
                color = TvSettingsColors.MutedText,
                fontSize = 12.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(10.dp))
            Text(
                text = frame.title,
                style = MaterialTheme.typography.headlineMedium,
                color = TvSettingsColors.IdleText,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(22.dp))
            focusedEntry?.let { entry ->
                Icon(
                    imageVector = SettingsIconsAndPalette.iconFor(entry.iconKey),
                    contentDescription = null,
                    tint = TvSettingsColors.FocusPillBg,
                    modifier = Modifier.size(36.dp),
                )
                Spacer(Modifier.height(10.dp))
                Text(entry.title, color = TvSettingsColors.IdleText, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                val preview = when (entry) {
                    is SettingsEntry.Toggle -> entry.resolvedSummary()
                    is SettingsEntry.SingleChoice -> entry.selectedLabel()
                    is SettingsEntry.SliderStep -> entry.valueFormatter(entry.value)
                    else -> entry.summary
                }
                if (!preview.isNullOrBlank()) {
                    Spacer(Modifier.height(6.dp))
                    Text(preview, color = TvSettingsColors.MutedText, fontSize = 13.sp, lineHeight = 18.sp)
                }
            }
            Spacer(Modifier.height(28.dp))
            Text(
                text = "Press Back or Left to return",
                color = TvSettingsColors.MutedText.copy(alpha = 0.72f),
                fontSize = 12.sp,
                modifier = Modifier.clickable(onClick = onBack),
            )
        }

        val fullBleedSlot = (entries.singleOrNull() as? SettingsEntry.CustomSlot)?.takeIf { it.fullBleed }
        if (fullBleedSlot != null) {
            androidx.compose.foundation.layout.Box(
                modifier = Modifier.weight(1f).fillMaxHeight(),
            ) {
                customSlotRenderer(fullBleedSlot.slotKey)
            }
        } else {
            LazyColumn(
                contentPadding = PaddingValues(vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.weight(1f).fillMaxHeight(),
            ) {
                itemsIndexed(entryPairs, key = { _, pair -> pair.first.id }) { _, (entry, isCommunity) ->
                    val requester = itemRequesters.getOrPut(entry.id) { FocusRequester() }
                    TvInverseFocusPillRow(
                        entry = entry,
                        isCommunityPlugin = isCommunity,
                        modifier = Modifier.focusRequester(requester),
                        onFocused = {
                            if (focusedEntry?.id != entry.id) onSoundCue(SoundCue.NAV_MOVE)
                            focusedEntry = entry
                            onHorizontalControlFocused(entry is SettingsEntry.SliderStep || entry is SettingsEntry.Toggle)
                        },
                        onClick = {
                            when (entry) {
                                is SettingsEntry.OsSystemEntry -> { onSoundCue(SoundCue.CONFIRM_OPEN); entry.onOpen() }
                                is SettingsEntry.SubPage -> { onSoundCue(SoundCue.CONFIRM_OPEN); onPushSubPage(entry) }
                                is SettingsEntry.Toggle -> if (entry.enabled) { onSoundCue(SoundCue.TOGGLE_CHIME); entry.onCheckedChange(!entry.checked) }
                                is SettingsEntry.SingleChoice -> { onSoundCue(SoundCue.CONFIRM_OPEN); activeChoice = entry }
                                is SettingsEntry.Action -> { onSoundCue(SoundCue.CONFIRM_OPEN); entry.onClick() }
                                is SettingsEntry.SliderStep -> {
                                    onSoundCue(SoundCue.TOGGLE_CHIME)
                                    val next = (entry.value + (entry.valueRange.endInclusive - entry.valueRange.start) / 5f)
                                    val wrapped = if (next > entry.valueRange.endInclusive) entry.valueRange.start else next
                                    entry.onValueChange(wrapped)
                                }
                                is SettingsEntry.StatusPill -> { onSoundCue(SoundCue.CONFIRM_OPEN); entry.onClick?.invoke() }
                                is SettingsEntry.TextInput,
                                is SettingsEntry.SecretInput,
                                is SettingsEntry.ListInput -> { onSoundCue(SoundCue.CONFIRM_OPEN); activeInputEntry = entry }
                                is SettingsEntry.CustomSlot -> onSoundCue(SoundCue.NAV_MOVE)
                            }
                        },
                        customSlotRenderer = customSlotRenderer,
                    )
                }
            }
        }
    }

    activeChoice?.let { choice ->
        PixelSingleChoiceDialog(entry = choice, onDismiss = { activeChoice = null })
    }
    activeInputEntry?.let { inputEntry ->
        TvInputEditDialog(entry = inputEntry, onDismiss = { activeInputEntry = null })
    }
}

@Composable
private fun TvInverseFocusPillRow(
    entry: SettingsEntry,
    isCommunityPlugin: Boolean = false,
    modifier: Modifier = Modifier,
    onFocused: () -> Unit,
    onClick: () -> Unit,
    customSlotRenderer: @Composable (slotKey: String) -> Unit = {},
) {
    var focused by remember { mutableStateOf(false) }
    val bg = if (focused) TvSettingsColors.FocusPillBg else TvSettingsColors.IdlePillBg
    val fg = if (focused) TvSettingsColors.FocusPillText else TvSettingsColors.IdleText
    val subFg = if (focused) TvSettingsColors.FocusPillText.copy(alpha = 0.78f) else TvSettingsColors.MutedText

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .alpha(if (entry.available) 1f else 0.55f)
            .clip(RoundedCornerShape(18.dp))
            .background(bg)
            .border(
                width = if (focused) 3.dp else 1.dp,
                color = if (focused) TvSettingsColors.FocusBorder else Color.Transparent,
                shape = RoundedCornerShape(18.dp),
            )
            .onKeyEvent { ev ->
                if (ev.type != KeyEventType.KeyDown) return@onKeyEvent false
                when (entry) {
                    is SettingsEntry.SliderStep -> {
                        val step = (entry.valueRange.endInclusive - entry.valueRange.start) / 10f
                        when (ev.key) {
                            Key.DirectionLeft -> {
                                entry.onValueChange((entry.value - step).coerceAtLeast(entry.valueRange.start))
                                true
                            }
                            Key.DirectionRight -> {
                                entry.onValueChange((entry.value + step).coerceAtMost(entry.valueRange.endInclusive))
                                true
                            }
                            else -> false
                        }
                    }
                    is SettingsEntry.Toggle -> {
                        if (entry.enabled && (ev.key == Key.DirectionLeft || ev.key == Key.DirectionRight)) {
                            entry.onCheckedChange(ev.key == Key.DirectionRight)
                            true
                        } else {
                            false
                        }
                    }
                    else -> false
                }
            }
            .onFocusChanged {
                val now = it.isFocused || it.hasFocus
                if (now != focused) {
                    focused = now
                    if (now) onFocused()
                }
            }
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 14.dp),
    ) {
        Icon(
            imageVector = SettingsIconsAndPalette.iconFor(entry.iconKey),
            contentDescription = null,
            tint = fg,
            modifier = Modifier.size(22.dp),
        )
        Spacer(Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    entry.title,
                    color = fg,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (isCommunityPlugin) {
                    Spacer(Modifier.width(8.dp))
                    TvBadgePill(label = "Plugin", focused = focused)
                }
            }
            val summary = listOfNotNull(
                if (!entry.available) (entry.unavailableReason ?: "Not installed") else null,
                when (entry) {
                    is SettingsEntry.Toggle -> entry.resolvedSummary()
                    is SettingsEntry.SingleChoice -> entry.selectedLabel()
                    is SettingsEntry.SliderStep -> entry.summary ?: entry.valueFormatter(entry.value)
                    is SettingsEntry.TextInput -> entry.value.ifBlank { entry.placeholder }.ifBlank { entry.summary }
                    is SettingsEntry.SecretInput -> if (entry.isConfigured) "Configured" else "Not configured"
                    is SettingsEntry.ListInput -> if (entry.values.isEmpty()) "None" else entry.values.joinToString(", ")
                    else -> entry.summary
                },
            ).joinToString(" · ").ifBlank { null }
            if (!summary.isNullOrBlank()) {
                Text(summary, color = subFg, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (entry is SettingsEntry.CustomSlot) {
                Spacer(Modifier.height(6.dp))
                customSlotRenderer(entry.slotKey)
            }
        }
        Spacer(Modifier.width(12.dp))
        when (entry) {
            is SettingsEntry.Toggle -> Switch(checked = entry.checked, onCheckedChange = entry.onCheckedChange, enabled = entry.enabled)
            is SettingsEntry.StatusPill -> Text(entry.statusLabel, color = fg, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            is SettingsEntry.SliderStep -> Text(entry.valueFormatter(entry.value), color = fg, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            is SettingsEntry.SubPage -> {
                entry.badge?.let { TvBadgePill(label = it.label, focused = focused); Spacer(Modifier.width(6.dp)) }
                Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = fg)
            }
            is SettingsEntry.OsSystemEntry,
            is SettingsEntry.SingleChoice,
            is SettingsEntry.TextInput,
            is SettingsEntry.SecretInput,
            is SettingsEntry.ListInput -> Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = fg)
            is SettingsEntry.Action -> entry.badge?.let { Text(it.label, color = fg, fontSize = 12.sp, fontWeight = FontWeight.Medium) }
            is SettingsEntry.CustomSlot -> Unit
        }
    }
}
