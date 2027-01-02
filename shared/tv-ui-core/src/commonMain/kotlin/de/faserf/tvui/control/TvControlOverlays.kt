// SPDX-License-Identifier: MIT
package de.faserf.tvui.control

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.tvui.TvFocusSurface

private val OVERLAY_SCRIM = Color(0xC2020617)
private val OVERLAY_SURFACE = Color(0xF20F172A)
private val CARD_BG = Color(0xFF172236)
private val CARD_FOCUSED_BG = Color(0xFF253554)
private val ACCENT_WARM = Color(0xFFFBBF24)
private val ACCENT_BLUE = Color(0xFF38BDF8)
private val ACCENT_GREEN = Color(0xFF34D399)
private val TEXT_MUTED = Color(0xFF94A3B8)

/**
 * Focus-trapped modal shell usable in both Android TV and Desktop/Linux TV `commonMain`.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun TvControlModalFrame(
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(OVERLAY_SCRIM)
            .onPreviewKeyEvent { ev ->
                if (ev.type == KeyEventType.KeyUp && (ev.key == Key.Back || ev.key == Key.Escape)) {
                    onDismiss()
                    true
                } else {
                    false
                }
            }
            .focusProperties { exit = { FocusRequester.Cancel } }
            .focusGroup()
            .padding(horizontal = 24.dp, vertical = 20.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth(0.76f)
                .clip(RoundedCornerShape(24.dp))
                .background(OVERLAY_SURFACE)
                .border(1.dp, Color(0x3894A3B8), RoundedCornerShape(24.dp))
                .padding(horizontal = 24.dp, vertical = 20.dp),
        ) {
            content()
        }
    }
}

@Composable
fun TvControlDetailOverlay(
    tile: TvControlTileModel,
    presets: List<TvControlLightPreset> = DEFAULT_TV_LIGHT_PRESETS,
    onToggle: () -> Unit,
    onAdjustBrightness: (Int) -> Unit,
    onApplyPreset: (TvControlLightPreset) -> Unit,
    onAdjustTemperature: (Float) -> Unit,
    onTogglePin: () -> Unit,
    onToggleHidden: () -> Unit,
    onDismiss: () -> Unit,
) {
    val initialFocus = remember { FocusRequester() }
    LaunchedEffect(tile.id) {
        runCatching { initialFocus.requestFocus() }
    }
    TvControlModalFrame(onDismiss = onDismiss) {
        Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background((if (tile.isOn) ACCENT_WARM else ACCENT_BLUE).copy(alpha = 0.20f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(tvControlIcon(tile.iconKey), null, tint = if (tile.isOn) ACCENT_WARM else Color.White, modifier = Modifier.size(26.dp))
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(tile.name, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        listOf(tile.roomName, tile.stateLabel).filter { it.isNotBlank() }.joinToString(" · "),
                        color = TEXT_MUTED,
                        fontSize = 13.sp,
                    )
                }
                TvControlPillButton(
                    label = if (tile.isOn) "Turn Off" else "Turn On",
                    accent = if (tile.isOn) ACCENT_WARM else ACCENT_GREEN,
                    modifier = Modifier.focusRequester(initialFocus),
                    onClick = onToggle,
                )
            }

            if (tile.supportsBrightness || tile.domain == "light") {
                val pct = (tile.brightnessPct ?: if (tile.isOn) 100 else 0).coerceIn(0, 100)
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Brightness · $pct%", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        TvControlIconButton(Icons.Rounded.Remove, "Dim", onClick = { onAdjustBrightness(-10) })
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(12.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .background(Color(0xFF1E293B)),
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxHeight()
                                    .fillMaxWidth(pct / 100f)
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(ACCENT_WARM),
                            )
                        }
                        TvControlIconButton(Icons.Rounded.Add, "Brighten", onClick = { onAdjustBrightness(10) })
                    }
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(vertical = 2.dp)) {
                        items(presets, key = { it.id }) { preset ->
                            TvControlPillButton(
                                label = preset.label,
                                accent = ACCENT_WARM,
                                onClick = { onApplyPreset(preset) },
                            )
                        }
                    }
                }
            }

            if (tile.domain == "climate" || tile.targetTempC != null) {
                val curTemp = tile.targetTempC ?: tile.temperatureC ?: 20f
                val rounded = ((curTemp * 10f).toInt() / 10f)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Text("Target Temperature", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    TvControlIconButton(Icons.Rounded.Remove, "Cooler", onClick = { onAdjustTemperature(-0.5f) })
                    Text("${rounded}°C", color = ACCENT_BLUE, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                    TvControlIconButton(Icons.Rounded.Add, "Warmer", onClick = { onAdjustTemperature(0.5f) })
                }
            }

            LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                item(key = "pin") {
                    TvControlPillButton(if (tile.isPinned) "Unpin" else "Pin to Top", ACCENT_BLUE, onClick = onTogglePin)
                }
                item(key = "hide") {
                    TvControlPillButton(if (tile.isHidden) "Unhide" else "Hide", Color(0xFFF87171), onClick = onToggleHidden)
                }
                item(key = "close") {
                    TvControlPillButton("Close", Color(0xFF94A3B8), onClick = onDismiss)
                }
            }
        }
    }
}

@Composable
fun TvControlToolsSheet(
    title: String,
    tools: List<TvControlToolItem>,
    onInvokeTool: (TvControlToolItem) -> Unit,
    onDismiss: () -> Unit,
) {
    val visibleTools = remember(tools) { tools.filter { it.visible } }
    val listState = rememberLazyListState()
    val showBottomFade by remember { derivedStateOf { listState.canScrollForward } }
    val initialFocus = remember { FocusRequester() }
    LaunchedEffect(visibleTools.size) {
        runCatching { initialFocus.requestFocus() }
    }
    TvControlModalFrame(onDismiss = onDismiss) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(title, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                TvControlPillButton("Close", Color(0xFF94A3B8), onClick = onDismiss)
            }
            Box(modifier = Modifier.fillMaxWidth().weight(1f, fill = false).heightIn(max = 408.dp)) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(start = 4.dp, end = 4.dp, top = 4.dp, bottom = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(visibleTools.size, key = { idx -> visibleTools[idx].id }) { idx ->
                        val tool = visibleTools[idx]
                        TvFocusSurface(
                            onClick = { onInvokeTool(tool) },
                            shape = RoundedCornerShape(14.dp),
                            containerColor = if (tool.active) ACCENT_BLUE.copy(alpha = 0.22f) else CARD_BG,
                            focusedContainerColor = CARD_FOCUSED_BG,
                            focusedContentColor = Color.White,
                            unfocusedContentColor = Color.White,
                            focusedBorderColor = Color.White,
                            focusedScale = 1.02f,
                            modifier = Modifier
                                .fillMaxWidth()
                                .let { if (idx == 0) it.focusRequester(initialFocus) else it },
                        ) { _ ->
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(14.dp),
                            ) {
                                Icon(tvControlIcon(tool.iconKey), null, tint = if (tool.active) ACCENT_GREEN else ACCENT_BLUE, modifier = Modifier.size(22.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(tool.title, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                                    if (tool.subtitle.isNotBlank()) {
                                        Text(tool.subtitle, color = TEXT_MUTED, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                                if (!tool.badge.isNullOrBlank()) {
                                    Text(tool.badge, color = ACCENT_GREEN, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                } else if (tool.active) {
                                    Icon(Icons.Rounded.CheckCircle, null, tint = ACCENT_GREEN, modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                    }
                }
                if (showBottomFade) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .height(28.dp)
                            .background(Brush.verticalGradient(listOf(Color.Transparent, OVERLAY_SURFACE))),
                    )
                }
            }
        }
    }
}

@Composable
internal fun TvControlPillButton(
    label: String,
    accent: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    TvFocusSurface(
        onClick = onClick,
        shape = RoundedCornerShape(999.dp),
        containerColor = accent.copy(alpha = 0.20f),
        focusedContainerColor = accent.copy(alpha = 0.42f),
        focusedContentColor = Color.White,
        unfocusedContentColor = Color.White,
        focusedBorderColor = Color.White,
        focusedScale = 1.04f,
        modifier = modifier,
    ) { _ ->
        Text(
            label,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
        )
    }
}

@Composable
private fun TvControlIconButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
) {
    TvFocusSurface(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        containerColor = CARD_BG,
        focusedContainerColor = CARD_FOCUSED_BG,
        focusedContentColor = Color.White,
        unfocusedContentColor = Color.White,
        focusedBorderColor = Color.White,
        focusedScale = 1.06f,
        modifier = Modifier.size(48.dp),
    ) { _ ->
        Icon(icon, contentDescription, modifier = Modifier.align(Alignment.Center).size(24.dp))
    }
}
