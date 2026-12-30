// SPDX-License-Identifier: MIT
package de.faserf.tvui.control

import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.tvui.TvFocusSurface

private val RAIL_BG = Color(0x550F172A)
private val TILE_BG = Color(0xCC131E33)
private val TILE_ON_BG = Color(0xCC1E2D47)
private val TILE_FOCUSED_BG = Color(0xFF253759)
private val ACCENT_WARM = Color(0xFFFBBF24)
private val ACCENT_BLUE = Color(0xFF38BDF8)
private val ACCENT_GREEN = Color(0xFF34D399)
private val TEXT_MUTED = Color(0xFF94A3B8)

/**
 * Centralized 10-foot 2-zone TV Control Center:
 * - Compact header bar with status dots + single top-right "Tools" button.
 * - Slim left Room / Category rail.
 * - Spacious 3-column entity grid with zero nested clickables and zero Left/Right hijack:
 *   OK toggles instantly; Hold OK (or Menu/Info key) opens [TvControlDetailOverlay].
 */
@Composable
fun TvControlCenterScreen(
    state: TvControlUiState,
    onSelectCategory: (String) -> Unit,
    onToggleTile: (TvControlTileModel) -> Unit,
    onOpenTileDetail: (TvControlTileModel) -> Unit,
    onOpenTools: () -> Unit,
    modifier: Modifier = Modifier,
    topContentInset: Dp = 0.dp,
    controlsEnabled: Boolean = true,
    onMoveToHeader: (() -> Unit)? = null,
    onBindFocusAction: ((() -> Unit) -> Unit)? = null,
    toolsLabel: String = "Tools",
    emptyContent: (@Composable () -> Unit)? = null,
) {
    val entryFocus = remember { FocusRequester() }
    val firstTileFocus = remember { FocusRequester() }

    LaunchedEffect(onBindFocusAction, state.selectedCategoryId, state.tiles.size) {
        onBindFocusAction?.invoke {
            runCatching { entryFocus.requestFocus() }
                .onFailure { runCatching { firstTileFocus.requestFocus() } }
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(start = 44.dp, end = 44.dp, top = topContentInset + 10.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(state.title, color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Bold)
            if (state.sourceLabel.isNotBlank()) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(Color(0x2838BDF8))
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                ) {
                    Text(state.sourceLabel, color = ACCENT_BLUE, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                }
            }
            if (state.activeCount > 0) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(Color(0x28FBBF24))
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                ) {
                    Text("${state.activeCount} active", color = ACCENT_WARM, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                }
            }
            Spacer(Modifier.weight(1f))
            state.statusBadges.forEach { badge ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(if (badge.connected) ACCENT_GREEN else Color(0xFF64748B)),
                    )
                    Text(badge.label, color = TEXT_MUTED, fontSize = 11.sp)
                }
            }
            if (state.tools.any { it.visible }) {
                TvFocusSurface(
                    onClick = onOpenTools,
                    enabled = controlsEnabled,
                    shape = RoundedCornerShape(999.dp),
                    containerColor = Color(0xFF1E293B),
                    focusedContainerColor = TILE_FOCUSED_BG,
                    focusedContentColor = Color.White,
                    unfocusedContentColor = Color.White,
                    focusedBorderColor = Color.White,
                    focusedScale = 1.04f,
                    modifier = Modifier
                        .focusProperties { canFocus = controlsEnabled }
                        .onPreviewKeyEvent { ev ->
                            if (ev.type == KeyEventType.KeyDown && ev.key == Key.DirectionUp && onMoveToHeader != null) {
                                onMoveToHeader(); true
                            } else {
                                false
                            }
                        },
                ) { _ ->
                    Row(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(Icons.Rounded.Tune, null, modifier = Modifier.size(16.dp))
                        Text(toolsLabel, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }

        Row(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(22.dp),
        ) {
            LazyColumn(
                modifier = Modifier
                    .width(232.dp)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(20.dp))
                    .background(RAIL_BG)
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                itemsIndexed(state.categories, key = { _, cat -> cat.id }) { idx, cat ->
                    val selected = cat.id == state.selectedCategoryId
                    TvFocusSurface(
                        onClick = { onSelectCategory(cat.id) },
                        enabled = controlsEnabled,
                        shape = RoundedCornerShape(14.dp),
                        containerColor = if (selected) ACCENT_BLUE.copy(alpha = 0.24f) else Color.Transparent,
                        focusedContainerColor = TILE_FOCUSED_BG,
                        focusedContentColor = Color.White,
                        unfocusedContentColor = if (selected) Color.White else TEXT_MUTED,
                        focusedBorderColor = Color.White,
                        focusedScale = 1.03f,
                        modifier = Modifier
                            .fillMaxWidth()
                            .let { if (selected || (idx == 0 && state.categories.none { c -> c.id == state.selectedCategoryId })) it.focusRequester(entryFocus) else it }
                            .focusProperties { canFocus = controlsEnabled }
                            .onPreviewKeyEvent { ev ->
                                if (ev.type == KeyEventType.KeyDown && ev.key == Key.DirectionUp && idx == 0 && onMoveToHeader != null) {
                                    onMoveToHeader(); true
                                } else {
                                    false
                                }
                            },
                    ) { _ ->
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(
                                tvControlIcon(cat.iconKey),
                                null,
                                tint = if (selected) ACCENT_BLUE else TEXT_MUTED,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                cat.label,
                                fontSize = 14.sp,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            if (cat.count > 0) {
                                Text(cat.count.toString(), fontSize = 11.5.sp, color = TEXT_MUTED)
                            }
                        }
                    }
                }
            }

            if (state.tiles.isEmpty()) {
                Box(modifier = Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) {
                    if (emptyContent != null) {
                        emptyContent()
                    } else {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(state.emptyTitle, color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                            Text(state.emptySubtitle, color = TEXT_MUTED, fontSize = 13.sp)
                        }
                    }
                }
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(3),
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                    contentPadding = PaddingValues(top = 4.dp, bottom = 20.dp),
                ) {
                    itemsIndexed(state.tiles, key = { _, tile -> tile.id }) { idx, tile ->
                        TvControlEntityTile(
                            tile = tile,
                            enabled = controlsEnabled,
                            modifier = Modifier
                                .let { if (idx == 0) it.focusRequester(firstTileFocus) else it }
                                .onPreviewKeyEvent { ev ->
                                    when {
                                        ev.type == KeyEventType.KeyDown && ev.key == Key.DirectionUp && idx < 3 && onMoveToHeader != null -> {
                                            onMoveToHeader(); true
                                        }
                                        ev.type == KeyEventType.KeyDown && (ev.key == Key.Menu || ev.key == Key.Info) -> {
                                            onOpenTileDetail(tile); true
                                        }
                                        else -> false
                                    }
                                },
                            onToggle = { onToggleTile(tile) },
                            onOpenDetail = { onOpenTileDetail(tile) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TvControlEntityTile(
    tile: TvControlTileModel,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onToggle: () -> Unit,
    onOpenDetail: () -> Unit,
) {
    val accent = when {
        tile.isUnavailable -> Color(0xFF64748B)
        tile.domain == "climate" -> ACCENT_BLUE
        tile.isOn -> ACCENT_WARM
        else -> ACCENT_BLUE
    }
    TvFocusSurface(
        onClick = onToggle,
        onLongClick = onOpenDetail,
        enabled = enabled,
        shape = RoundedCornerShape(18.dp),
        containerColor = if (tile.isOn) TILE_ON_BG else TILE_BG,
        focusedContainerColor = TILE_FOCUSED_BG,
        focusedContentColor = Color.White,
        unfocusedContentColor = if (tile.isUnavailable) TEXT_MUTED else Color.White,
        focusedBorderColor = Color.White,
        focusedBorderWidth = 2.dp,
        focusedScale = 1.04f,
        modifier = modifier.fillMaxWidth().height(124.dp).focusProperties { canFocus = enabled },
    ) { isFocused ->
        Column(
            modifier = Modifier.fillMaxSize().padding(16.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(RoundedCornerShape(11.dp))
                        .background(accent.copy(alpha = if (tile.isOn) 0.26f else 0.14f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(tvControlIcon(tile.iconKey), null, tint = if (tile.isOn) accent else Color.White.copy(alpha = 0.8f), modifier = Modifier.size(21.dp))
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (tile.isPinned) Icon(Icons.Rounded.PushPin, null, tint = ACCENT_BLUE, modifier = Modifier.size(13.dp))
                    Text(
                        tile.brightnessPct?.let { if (tile.isOn) "$it%" else tile.stateLabel } ?: tile.stateLabel,
                        color = if (tile.isOn) accent else TEXT_MUTED,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(tile.name, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val sub = when {
                    isFocused && tile.hasDetails -> "Hold OK for details"
                    tile.roomName.isNotBlank() -> tile.roomName
                    else -> tile.domain.replaceFirstChar { it.uppercase() }
                }
                Text(sub, color = if (isFocused && tile.hasDetails) ACCENT_BLUE else TEXT_MUTED, fontSize = 11.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (tile.brightnessPct != null && tile.isOn) {
                    Box(modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(999.dp)).background(Color(0x33FFFFFF))) {
                        Box(modifier = Modifier.fillMaxHeight().fillMaxWidth((tile.brightnessPct / 100f).coerceIn(0f, 1f)).background(ACCENT_WARM))
                    }
                }
            }
        }
    }
}
