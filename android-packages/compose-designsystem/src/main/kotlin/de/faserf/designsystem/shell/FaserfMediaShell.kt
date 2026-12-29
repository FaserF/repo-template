// SPDX-License-Identifier: MIT
package de.faserf.designsystem.shell

import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.designsystem.dpad.ProvideFaserfTvPivotScroll
import de.faserf.designsystem.dpad.faserfFocus
import de.faserf.designsystem.tokens.FaserfEcoAccents
import kotlinx.coroutines.CancellationException
import kotlin.math.abs

@Immutable
data class MediaSourceOption(
    val id: String,
    val label: String,
    val subtitle: String = "",
    val accentColor: Color = FaserfEcoAccents.App.accent,
)

/**
 * Shared chrome foundation for the two specialized media Virtual Apps (`Music` & `Media`).
 * Replaces multi-row neon chip stacks with a single compact top-bar Source Selector chip
 * that opens a clean Material 3 ModalBottomSheet.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FaserfMediaShell(
    title: String,
    accentColor: Color,
    isTv: Boolean,
    onBack: () -> Unit,
    tabs: List<FaserfVirtualTab>,
    selectedTabId: String,
    onSelectTab: (String) -> Unit,
    modifier: Modifier = Modifier,
    sources: List<MediaSourceOption> = emptyList(),
    selectedSourceId: String? = null,
    onSelectSource: ((String) -> Unit)? = null,
    sourceSheetTitle: String = "Source",
    isSyncing: Boolean = false,
    applySafeInsets: Boolean = false,
    headerBadgeSlot: (@Composable () -> Unit)? = null,
    preferScrollableTabs: Boolean = false,
    actions: @Composable RowScope.() -> Unit = {},
    overflowMenuContent: (@Composable ColumnScope.(dismiss: () -> Unit) -> Unit)? = null,
    miniPlayerSlot: (@Composable () -> Unit)? = null,
    statusChip: (@Composable () -> Unit)? = null,
    primaryAction: (@Composable () -> Unit)? = null,
    trailingActionOrb: FaserfPillActionOrb? = null,
    chromeState: FaserfImmersiveChromeState? = null,
    autoHideBottomBar: Boolean = true,
    hideAboveBarOnScroll: Boolean = false,
    transparentBackground: Boolean = true,
    interceptBack: Boolean = false,
    underneathPreview: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    var showSourceSheet by remember { mutableStateOf(false) }
    val activeSource = sources.firstOrNull { it.id == selectedSourceId } ?: sources.firstOrNull()

    PredictiveBackHandler(enabled = showSourceSheet) { progressFlow ->
        try {
            progressFlow.collect { /* system modal sheet tracks gesture */ }
            showSourceSheet = false
        } catch (cancel: CancellationException) {
            throw cancel
        }
    }

    FaserfVirtualAppShell(
        title = title,
        accentColor = accentColor,
        isTv = isTv,
        onBack = onBack,
        modifier = modifier,
        tabs = tabs,
        selectedTabId = selectedTabId,
        onSelectTab = onSelectTab,
        isSyncing = isSyncing,
        applySafeInsets = applySafeInsets,
        headerPill = if (sources.size >= 2 && activeSource != null && onSelectSource != null) {
            {
                MediaSourceSelectorChip(
                    label = activeSource.label,
                    accentColor = activeSource.accentColor,
                    onClick = { showSourceSheet = true },
                    isTv = isTv,
                )
            }
        } else null,
        headerBadgeSlot = headerBadgeSlot,
        preferScrollableTabs = preferScrollableTabs,
        actions = actions,
        overflowMenuContent = overflowMenuContent,
        aboveBottomBarSlot = miniPlayerSlot?.let { slot ->
            {
                if (isTv) {
                    FaserfTvDockedMiniPlayerBar(accentColor = accentColor, content = slot)
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusGroup()
                            .padding(horizontal = 12.dp, vertical = 2.dp),
                    ) {
                        slot()
                    }
                }
            }
        },
        statusChip = statusChip,
        primaryAction = primaryAction,
        trailingActionOrb = trailingActionOrb,
        chromeState = chromeState,
        autoHideBottomBar = autoHideBottomBar,
        hideAboveBarOnScroll = hideAboveBarOnScroll,
        transparentBackground = transparentBackground,
        interceptBack = interceptBack,
        underneathPreview = underneathPreview,
        content = {
            if (isTv) {
                ProvideFaserfTvPivotScroll { content() }
            } else {
                content()
            }
        },
    )

    if (showSourceSheet && onSelectSource != null && sources.isNotEmpty()) {
        val colorScheme = MaterialTheme.colorScheme
        val sourceListContent: @Composable () -> Unit = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(top = if (isTv) 20.dp else 0.dp, bottom = if (isTv) 20.dp else 28.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = sourceSheetTitle,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colorScheme.onSurface,
                    modifier = Modifier.padding(bottom = 6.dp),
                )
                sources.forEach { src ->
                    val selected = src.id == selectedSourceId
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .let { if (isTv) it.faserfFocus(RoundedCornerShape(16.dp), accent = src.accentColor) else it }
                            .clickable {
                                onSelectSource(src.id)
                                showSourceSheet = false
                            },
                        shape = RoundedCornerShape(16.dp),
                        color = if (selected) src.accentColor.copy(alpha = 0.16f) else colorScheme.surfaceContainerHigh,
                        border = BorderStroke(
                            1.dp,
                            if (selected) src.accentColor.copy(alpha = 0.45f) else Color.Transparent,
                        ),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(10.dp)
                                    .clip(CircleShape)
                                    .background(src.accentColor),
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = src.label,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (src.subtitle.isNotBlank()) {
                                    Text(
                                        text = src.subtitle,
                                        fontSize = 12.sp,
                                        color = colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            if (selected) {
                                Icon(
                                    imageVector = Icons.Rounded.Check,
                                    contentDescription = "Selected",
                                    tint = src.accentColor,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
        if (isTv) {
            androidx.compose.ui.window.Dialog(onDismissRequest = { showSourceSheet = false }) {
                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = colorScheme.surfaceContainer,
                    contentColor = colorScheme.onSurface,
                    modifier = Modifier.fillMaxWidth().border(1.dp, colorScheme.outlineVariant.copy(alpha = 0.35f), RoundedCornerShape(24.dp)),
                ) {
                    sourceListContent()
                }
            }
        } else {
            val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
            ModalBottomSheet(
                onDismissRequest = { showSourceSheet = false },
                sheetState = sheetState,
                containerColor = colorScheme.surfaceContainer,
                contentColor = colorScheme.onSurface,
            ) {
                sourceListContent()
            }
        }
    }
}

@Composable
fun MediaSourceSelectorChip(
    label: String,
    accentColor: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    isTv: Boolean = false,
) {
    Surface(
        modifier = modifier
            .clip(CircleShape)
            .let { if (isTv) it.faserfFocus(CircleShape, accent = accentColor) else it }
            .clickable(onClick = onClick),
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(0.75.dp, accentColor.copy(alpha = 0.35f)),
    ) {
        Row(
            modifier = Modifier.padding(start = 10.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Box(Modifier.size(6.dp).clip(CircleShape).background(accentColor))
            Text(
                text = label,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Icon(
                imageVector = Icons.Rounded.KeyboardArrowDown,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

private val ArtworkPalettes: List<Pair<Color, Color>> = listOf(
    Color(0xFF0F766E) to Color(0xFF1E3A5F),
    Color(0xFF4338CA) to Color(0xFF1E1B4B),
    Color(0xFFBE123C) to Color(0xFF3B0764),
    Color(0xFF0369A1) to Color(0xFF0F172A),
    Color(0xFF047857) to Color(0xFF134E4A),
    Color(0xFFB45309) to Color(0xFF451A03),
    Color(0xFF6D28D9) to Color(0xFF1E293B),
)

/**
 * Deterministic duo-tone gradient artwork placeholder so missing album/poster images
 * never appear as blank flat grey squares.
 */
@Composable
fun MediaArtworkPlaceholder(
    seedKey: String,
    glyph: ImageVector,
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(12.dp),
) {
    val pair = remember(seedKey) {
        ArtworkPalettes[abs(seedKey.hashCode()) % ArtworkPalettes.size]
    }
    Box(
        modifier = modifier
            .clip(shape)
            .background(Brush.linearGradient(listOf(pair.first, pair.second))),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Brush.radialGradient(listOf(Color.White.copy(alpha = 0.16f), Color.Transparent))),
        )
        Icon(
            imageVector = glyph,
            contentDescription = null,
            tint = Color.White.copy(alpha = 0.86f),
            modifier = Modifier.fillMaxSize(0.46f),
        )
    }
}
