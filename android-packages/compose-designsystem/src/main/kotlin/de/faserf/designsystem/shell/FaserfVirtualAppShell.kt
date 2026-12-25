// SPDX-License-Identifier: MIT
package de.faserf.designsystem.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import de.faserf.designsystem.components.FaserfGlassSidebar
import de.faserf.designsystem.components.FloatingBarsLayout
import de.faserf.designsystem.components.FloatingPillBar
import de.faserf.designsystem.components.FloatingPillItem
import de.faserf.designsystem.components.LocalBottomBarInsetDp
import de.faserf.designsystem.dpad.faserfFocus
import de.faserf.designsystem.glass.LocalFaserfBackdropHaze
import de.faserf.designsystem.glass.SkeletonSyncBadge
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState

@Immutable
data class FaserfVirtualTab(
    val id: String,
    val label: String,
    val icon: ImageVector,
    val badgeCount: Int = 0,
)

/** Unified Material 3 Expressive surface palette shared across all FaserF Virtual Apps. */
object FaserfVirtualPalette {
    val Background = Color(0xFF0A0E17)
    val SurfaceLowest = Color(0xFF080B12)
    val SurfaceLow = Color(0xFF0E1420)
    val Surface = Color(0xFF101624)
    val SurfaceContainer = Color(0xFF151D2E)
    val SurfaceContainerHigh = Color(0xFF1C263B)
    val SurfaceContainerHighest = Color(0xFF243049)
    val TextPrimary = Color(0xFFF1F5FB)
    val TextSecondary = Color(0xFF9EACC4)
    val Outline = Color(0xFF2A364F)
    val OutlineSubtle = Color(0x26FFFFFF)
}

/**
 * Wraps any virtual app in the unified FaserF Material 3 Expressive dark color scheme
 * so every screen shares identical surfaces, typography contrast, and tonal hierarchy.
 */
@Composable
fun FaserfVirtualTheme(
    accentColor: Color = Color(0xFF60A5FA),
    content: @Composable () -> Unit,
) {
    val onAccent = if (accentColor.luminance() > 0.42f) Color(0xFF07101F) else Color(0xFFF8FAFC)
    val primaryContainer = lerp(FaserfVirtualPalette.SurfaceContainerHigh, accentColor, 0.24f)
    val onPrimaryContainer = lerp(accentColor, Color.White, 0.62f)
    val secondaryContainer = lerp(FaserfVirtualPalette.SurfaceContainer, accentColor, 0.16f)
    val scheme = remember(accentColor) {
        darkColorScheme(
            primary = accentColor,
            onPrimary = onAccent,
            primaryContainer = primaryContainer,
            onPrimaryContainer = onPrimaryContainer,
            secondary = lerp(accentColor, Color(0xFF94A3B8), 0.38f),
            onSecondary = onAccent,
            secondaryContainer = secondaryContainer,
            onSecondaryContainer = FaserfVirtualPalette.TextPrimary,
            background = FaserfVirtualPalette.Background,
            onBackground = FaserfVirtualPalette.TextPrimary,
            surface = FaserfVirtualPalette.Surface,
            onSurface = FaserfVirtualPalette.TextPrimary,
            surfaceVariant = FaserfVirtualPalette.SurfaceContainerHigh,
            onSurfaceVariant = FaserfVirtualPalette.TextSecondary,
            surfaceContainerLowest = FaserfVirtualPalette.SurfaceLowest,
            surfaceContainerLow = FaserfVirtualPalette.SurfaceLow,
            surfaceContainer = FaserfVirtualPalette.SurfaceContainer,
            surfaceContainerHigh = FaserfVirtualPalette.SurfaceContainerHigh,
            surfaceContainerHighest = FaserfVirtualPalette.SurfaceContainerHighest,
            outline = FaserfVirtualPalette.Outline,
            outlineVariant = Color(0x3894A3B8),
            error = Color(0xFFF87171),
            onError = Color(0xFF1F0707),
        )
    }
    MaterialTheme(colorScheme = scheme, content = content)
}

/**
 * Single reusable Material 3 Expressive + Android TV 10-ft shell for all Virtual Apps.
 * - Consistent TopAppBar (left 48dp Back button, single-line title + optional pill, max 2 actions + ⋮ menu)
 * - Adaptive NavigationBar (Phone) / NavigationRail (TV)
 * - `aboveBottomBarSlot` for floating Mini-Player or Chat/Prompt Composer
 */
@Composable
fun FaserfVirtualAppShell(
    title: String,
    accentColor: Color,
    isTv: Boolean,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String = "",
    tabs: List<FaserfVirtualTab> = emptyList(),
    selectedTabId: String? = null,
    onSelectTab: ((String) -> Unit)? = null,
    isSyncing: Boolean = false,
    applySafeInsets: Boolean = false,
    headerPill: (@Composable () -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
    overflowMenuContent: (@Composable ColumnScope.(dismiss: () -> Unit) -> Unit)? = null,
    aboveBottomBarSlot: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    FaserfVirtualTheme(accentColor = accentColor) {
        val rootMod = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .let { if (applySafeInsets) it.windowInsetsPadding(WindowInsets.safeDrawing) else it }

        val topBar: @Composable () -> Unit = {
            FaserfVirtualTopBar(
                title = title,
                subtitle = subtitle,
                isSyncing = isSyncing,
                isTv = isTv,
                onBack = onBack,
                headerPill = headerPill,
                actions = actions,
                overflowMenuContent = overflowMenuContent,
            )
        }

        val pillItems = remember(tabs, selectedTabId, onSelectTab) {
            tabs.map { tab ->
                FloatingPillItem(
                    id = tab.id,
                    icon = tab.icon,
                    label = tab.label,
                    selected = tab.id == selectedTabId,
                    badgeCount = tab.badgeCount,
                    onClick = { onSelectTab?.invoke(tab.id) },
                )
            }
        }
        val config = LocalConfiguration.current
        val useSidebar = (isTv || config.screenWidthDp >= 720) && tabs.size >= 2 && onSelectTab != null

        if (useSidebar) {
            Row(modifier = rootMod) {
                FaserfGlassSidebar(items = pillItems)
                VerticalDivider(
                    modifier = Modifier.padding(vertical = 20.dp),
                    color = MaterialTheme.colorScheme.outlineVariant,
                )
                Column(modifier = Modifier.weight(1f).fillMaxHeight()) {
                    topBar()
                    CompositionLocalProvider(LocalBottomBarInsetDp provides 0.dp) {
                        Column(modifier = Modifier.weight(1f).fillMaxWidth(), content = content)
                    }
                    aboveBottomBarSlot?.invoke()
                }
            }
        } else if (tabs.size >= 2 && onSelectTab != null) {
            val backdropHaze = rememberHazeState()
            FloatingBarsLayout(
                modifier = rootMod,
                topBar = {},
                bottomBar = {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        aboveBottomBarSlot?.invoke()
                        CompositionLocalProvider(LocalFaserfBackdropHaze provides backdropHaze) {
                            FloatingPillBar(items = pillItems)
                        }
                    }
                },
            ) { _, bottomHeight ->
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .hazeSource(backdropHaze),
                ) {
                    topBar()
                    CompositionLocalProvider(LocalBottomBarInsetDp provides bottomHeight) {
                        Column(modifier = Modifier.weight(1f).fillMaxWidth(), content = content)
                    }
                }
            }
        } else {
            Column(modifier = rootMod) {
                topBar()
                CompositionLocalProvider(LocalBottomBarInsetDp provides 0.dp) {
                    Column(modifier = Modifier.weight(1f).fillMaxWidth(), content = content)
                }
                aboveBottomBarSlot?.invoke()
            }
        }
    }
}

@Composable
fun FaserfVirtualTopBar(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String = "",
    isSyncing: Boolean = false,
    isTv: Boolean = false,
    headerPill: (@Composable () -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
    overflowMenuContent: (@Composable ColumnScope.(dismiss: () -> Unit) -> Unit)? = null,
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val hPad = if (isTv) 28.dp else 8.dp
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = hPad, vertical = if (isTv) 12.dp else 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        IconButton(
            onClick = onBack,
            modifier = Modifier
                .size(48.dp)
                .clip(CircleShape)
                .let { if (isTv) it.faserfFocus(CircleShape) else it },
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                contentDescription = "Back",
                tint = MaterialTheme.colorScheme.onSurface,
            )
        }
        Column(modifier = Modifier.weight(1f).padding(end = 6.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = title,
                    style = if (isTv) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                headerPill?.invoke()
            }
            if (subtitle.isNotBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        SkeletonSyncBadge(syncing = isSyncing)
        actions()
        if (overflowMenuContent != null) {
            Box {
                IconButton(
                    onClick = { menuExpanded = true },
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .let { if (isTv) it.faserfFocus(CircleShape) else it },
                ) {
                    Icon(
                        imageVector = Icons.Rounded.MoreVert,
                        contentDescription = "More options",
                        tint = MaterialTheme.colorScheme.onSurface,
                    )
                }
                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false },
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                ) {
                    overflowMenuContent { menuExpanded = false }
                }
            }
        }
    }
}
