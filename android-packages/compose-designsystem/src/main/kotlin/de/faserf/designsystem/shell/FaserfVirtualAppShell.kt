// SPDX-License-Identifier: MIT
package de.faserf.designsystem.shell

import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.ui.platform.LocalView
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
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
import de.faserf.designsystem.dpad.ProvideFaserfTvPivotScroll
import de.faserf.designsystem.dpad.faserfFocus
import de.faserf.designsystem.glass.LocalFaserfBackdropHaze
import de.faserf.designsystem.glass.SkeletonSyncBadge
import de.faserf.designsystem.tokens.FaserfDarkColors
import de.faserf.designsystem.tokens.FaserfEcoAccents
import de.faserf.designsystem.tokens.FaserfLightColors
import de.faserf.designsystem.tokens.FaserfOledColors
import de.faserf.designsystem.tokens.FaserfShapes
import de.faserf.designsystem.tokens.FaserfTvTokens
import de.faserf.designsystem.tokens.FaserfTypography
import de.faserf.designsystem.tokens.LocalFaserfEco
import de.faserf.designsystem.tokens.LocalFaserfIsDark
import de.faserf.designsystem.tokens.LocalFaserfIsOled
import de.faserf.designsystem.tokens.faserfColorScheme
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import kotlinx.coroutines.CancellationException

@Immutable
data class FaserfVirtualTab(
    val id: String,
    val label: String,
    val icon: ImageVector,
    val badgeCount: Int = 0,
)

/** Unified Material 3 Expressive surface palette derived from `:design-tokens`. */
object FaserfVirtualPalette {
    val Background: Color = FaserfDarkColors.Bg
    val SurfaceLowest: Color = FaserfDarkColors.Bg
    val SurfaceLow: Color = FaserfDarkColors.Surface
    val Surface: Color = FaserfDarkColors.Surface
    val SurfaceContainer: Color = FaserfDarkColors.Surface2
    val SurfaceContainerHigh: Color = FaserfDarkColors.Surface3
    val SurfaceContainerHighest: Color = FaserfDarkColors.Surface3
    val TextPrimary: Color = FaserfDarkColors.Text
    val TextSecondary: Color = FaserfDarkColors.TextMuted
    val Outline: Color = FaserfDarkColors.BorderStrong
    val OutlineSubtle: Color = FaserfDarkColors.Border
}

/**
 * Wraps any virtual app in the unified FaserF Material 3 Expressive color scheme derived from
 * [faserfColorScheme], automatically honoring Light, Dark, and OLED Zero-Glow modes.
 */
@Composable
fun FaserfVirtualTheme(
    accentColor: Color = FaserfEcoAccents.App.accent,
    content: @Composable () -> Unit,
) {
    val eco = LocalFaserfEco.current
    val isDark = LocalFaserfIsDark.current
    val isOled = LocalFaserfIsOled.current
    val scheme = remember(accentColor, eco, isDark, isOled) {
        val base = faserfColorScheme(eco = eco, darkTheme = isDark, oled = isOled)
        val onAccent = if (accentColor.luminance() > 0.42f) FaserfLightColors.Text else FaserfDarkColors.Text
        val primaryContainer = when {
            isDark && isOled -> FaserfOledColors.Surface3
            isDark -> lerp(base.surfaceContainerHigh, accentColor, 0.24f)
            else -> lerp(base.surfaceContainerHigh, accentColor, 0.14f)
        }
        val onPrimaryContainer = if (isDark) {
            lerp(accentColor, FaserfDarkColors.Text, 0.56f)
        } else {
            lerp(accentColor, FaserfLightColors.Text, 0.35f)
        }
        val secondaryContainer = lerp(base.surfaceContainer, accentColor, if (isDark) 0.16f else 0.10f)
        base.copy(
            primary = accentColor,
            onPrimary = onAccent,
            primaryContainer = primaryContainer,
            onPrimaryContainer = onPrimaryContainer,
            secondaryContainer = secondaryContainer,
            onSecondaryContainer = base.onSurface,
        )
    }
    MaterialTheme(
        colorScheme = scheme,
        typography = FaserfTypography,
        shapes = FaserfShapes,
        content = content,
    )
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
    headerBadgeSlot: (@Composable () -> Unit)? = null,
    preferScrollableTabs: Boolean = false,
    actions: @Composable RowScope.() -> Unit = {},
    overflowMenuContent: (@Composable ColumnScope.(dismiss: () -> Unit) -> Unit)? = null,
    aboveBottomBarSlot: (@Composable () -> Unit)? = null,
    statusChip: (@Composable () -> Unit)? = null,
    primaryAction: (@Composable () -> Unit)? = null,
    useTvTopPillBar: Boolean = false,
    trailingActionOrb: FaserfPillActionOrb? = null,
    chromeState: FaserfImmersiveChromeState? = null,
    useLegacySidebar: Boolean = false,
    transparentBackground: Boolean = false,
    onOpenSubAppInfo: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    FaserfVirtualTheme(accentColor = accentColor) {
        val hostView = LocalView.current
        androidx.compose.runtime.LaunchedEffect(selectedTabId) {
            if (android.os.Build.VERSION.SDK_INT >= 35) {
                runCatching {
                    val m = hostView.javaClass.getMethod("setRequestedFrameRate", Float::class.javaPrimitiveType)
                    m.invoke(hostView, 120f)
                }
            }
        }
        val resolvedChrome = chromeState ?: rememberFaserfImmersiveChromeState()
        var backProgress by remember { mutableFloatStateOf(0f) }
        PredictiveBackHandler(enabled = true) { progressFlow ->
            try {
                progressFlow.collect { event -> backProgress = event.progress }
                onBack()
            } catch (cancel: CancellationException) {
                backProgress = 0f
                throw cancel
            } finally {
                backProgress = 0f
            }
        }
        val rootMod = modifier
            .fillMaxSize()
            .graphicsLayer {
                val scale = 1f - (backProgress * 0.04f)
                scaleX = scale
                scaleY = scale
            }
            .background(if (transparentBackground) Color.Transparent else MaterialTheme.colorScheme.background)
            .let { if (applySafeInsets) it.windowInsetsPadding(WindowInsets.safeDrawing) else it }

        val topBar: @Composable () -> Unit = {
            FaserfVirtualTopBar(
                title = title,
                subtitle = subtitle,
                isSyncing = isSyncing,
                isTv = isTv,
                onBack = onBack,
                headerPill = headerPill,
                headerBadgeSlot = headerBadgeSlot,
                actions = actions,
                overflowMenuContent = overflowMenuContent,
                statusChip = statusChip,
                primaryAction = primaryAction,
                onOpenSubAppInfo = onOpenSubAppInfo,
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
        val hasTabs = tabs.size >= 2 && onSelectTab != null
        val useTvTopBar = isTv && useTvTopPillBar && hasTabs && !preferScrollableTabs
        val useScrollablePills = hasTabs && preferScrollableTabs
        val useSidebar = useLegacySidebar && !useTvTopBar && !useScrollablePills && (isTv || config.screenWidthDp >= 720) && hasTabs
        val useScrollablePhoneBar = !isTv && !useSidebar && !useScrollablePills && hasTabs &&
            shouldUseScrollablePillTabs(config.screenWidthDp, tabs.size)

        val shellContent: @Composable () -> Unit = {
            if (useTvTopBar) {
                Column(modifier = rootMod) {
                    topBar()
                    FaserfTvTopPillBar(items = pillItems)
                    CompositionLocalProvider(LocalBottomBarInsetDp provides 0.dp) {
                        Column(modifier = Modifier.weight(1f).fillMaxWidth(), content = content)
                    }
                    if (aboveBottomBarSlot != null) {
                        Box(modifier = Modifier.fillMaxWidth().focusGroup()) {
                            aboveBottomBarSlot()
                        }
                    }
                }
            } else if (useScrollablePills) {
                Column(modifier = rootMod) {
                    topBar()
                    FaserfScrollableTabPills(
                        tabs = tabs,
                        selectedTabId = selectedTabId,
                        onSelectTab = onSelectTab,
                        isTv = isTv,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(
                                horizontal = if (isTv) FaserfTvTokens.ShelfStartDp.dp else 12.dp,
                                vertical = if (isTv) 8.dp else 6.dp,
                            ),
                    )
                    CompositionLocalProvider(LocalBottomBarInsetDp provides 0.dp) {
                        Column(modifier = Modifier.weight(1f).fillMaxWidth(), content = content)
                    }
                    if (aboveBottomBarSlot != null) {
                        DockedAboveBottomBar(isTv = isTv, slot = aboveBottomBarSlot)
                    }
                }
            } else if (useSidebar) {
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
                        if (aboveBottomBarSlot != null) {
                            DockedAboveBottomBar(isTv = isTv, slot = aboveBottomBarSlot)
                        }
                    }
                }
            } else if (hasTabs) {
                val backdropHaze = rememberHazeState()
                CompositionLocalProvider(LocalFaserfImmersiveChrome provides resolvedChrome) {
                    FloatingBarsLayout(
                        modifier = rootMod,
                        topBar = {},
                        bottomBar = {
                            CompositionLocalProvider(LocalFaserfBackdropHaze provides backdropHaze) {
                                if (useScrollablePhoneBar) {
                                    Column(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        if (aboveBottomBarSlot != null) {
                                            Box(modifier = Modifier.fillMaxWidth().focusGroup()) {
                                                aboveBottomBarSlot()
                                            }
                                        }
                                        FaserfScrollablePillTabBar(items = pillItems)
                                    }
                                } else {
                                    FaserfFloatingGlassPillBar(
                                        items = pillItems,
                                        isTv = isTv,
                                        trailingOrb = trailingActionOrb,
                                        chromeState = resolvedChrome,
                                        abovePillSlot = aboveBottomBarSlot,
                                    )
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
                }
            } else {
                Column(modifier = rootMod) {
                    topBar()
                    CompositionLocalProvider(LocalBottomBarInsetDp provides 0.dp) {
                        Column(modifier = Modifier.weight(1f).fillMaxWidth(), content = content)
                    }
                    if (aboveBottomBarSlot != null) {
                        DockedAboveBottomBar(isTv = isTv, slot = aboveBottomBarSlot)
                    }
                }
            }
        }
        if (isTv) {
            ProvideFaserfTvPivotScroll(content = shellContent)
        } else {
            shellContent()
        }
    }
}

@Composable
private fun DockedAboveBottomBar(isTv: Boolean, slot: @Composable () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .focusGroup()
            .padding(horizontal = if (isTv) 20.dp else 0.dp, vertical = if (isTv) 8.dp else 0.dp),
    ) {
        slot()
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
    headerBadgeSlot: (@Composable () -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
    overflowMenuContent: (@Composable ColumnScope.(dismiss: () -> Unit) -> Unit)? = null,
    statusChip: (@Composable () -> Unit)? = null,
    primaryAction: (@Composable () -> Unit)? = null,
    onOpenSubAppInfo: (() -> Unit)? = null,
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val config = LocalConfiguration.current
    val compactWidth = !isTv && config.screenWidthDp < 420
    val resolvedStatusChip = statusChip ?: headerBadgeSlot
    val hPad = if (isTv) FaserfTvTokens.ShelfStartDp.dp else 8.dp

    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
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
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (!compactWidth) {
                        headerBadgeSlot?.invoke()
                        if (statusChip != null) statusChip()
                        headerPill?.invoke()
                    }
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
            primaryAction?.invoke()
            actions()
            if (onOpenSubAppInfo != null) {
                IconButton(
                    onClick = onOpenSubAppInfo,
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .let { if (isTv) it.faserfFocus(CircleShape) else it },
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Info,
                        contentDescription = "Sub-App info",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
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
        if (compactWidth && (resolvedStatusChip != null || headerPill != null)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 56.dp, end = 12.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                headerBadgeSlot?.invoke()
                if (statusChip != null) statusChip()
                headerPill?.invoke()
            }
        }
    }
}
