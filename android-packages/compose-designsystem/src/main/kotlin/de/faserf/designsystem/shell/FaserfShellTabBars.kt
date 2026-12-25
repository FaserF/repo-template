// SPDX-License-Identifier: MIT
package de.faserf.designsystem.shell

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.designsystem.components.FaserfTvPillDefaults
import de.faserf.designsystem.components.FloatingPillItem
import de.faserf.designsystem.components.resolveTvPillPalette
import de.faserf.designsystem.dpad.ProvideFaserfTvPivotScroll
import de.faserf.designsystem.dpad.SlidingFocusPillIndicator
import de.faserf.designsystem.dpad.faserfFocus
import de.faserf.designsystem.glass.FaserfGlass
import de.faserf.designsystem.glass.GlassSurface
import de.faserf.designsystem.glass.LocalFaserfGlassTier
import de.faserf.designsystem.glass.faserfGlassFill
import de.faserf.designsystem.motion.pressScale
import de.faserf.designsystem.motion.rememberHapticClick
import de.faserf.designsystem.tokens.FaserfTvTokens
import de.faserf.designsystem.tokens.LocalFaserfIsDark
import de.faserf.designsystem.tokens.LocalFaserfIsOled
import kotlin.math.roundToInt

/**
 * Pure policy helper deciding when narrow Phone viewports should use non-truncating
 * horizontally scrollable pill tabs instead of fixed-weight bottom slots.
 */
fun shouldUseScrollablePillTabs(
    screenWidthDp: Int,
    tabCount: Int,
    forceScrollable: Boolean = false,
): Boolean = forceScrollable || tabCount >= 6 || (screenWidthDp in 1..339 && tabCount >= 5)

/**
 * Non-truncating horizontally scrollable floating pill bar for narrow phone widths
 * or virtual apps with 5+ tabs so tab labels never clip or wrap.
 */
@Composable
fun FaserfScrollablePillTabBar(
    items: List<FloatingPillItem>,
    modifier: Modifier = Modifier,
) {
    val isDark = LocalFaserfIsDark.current
    val isOled = LocalFaserfIsOled.current
    val tier = LocalFaserfGlassTier.current
    val borderColor = FaserfGlass.hairlineFor(isDark, isOled)
    val accent = MaterialTheme.colorScheme.primary

    Box(
        modifier = modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .faserfGlassFill(shape = CircleShape, tier = tier, tintAlpha = 0.64f),
            shape = CircleShape,
            color = Color.Transparent,
            border = BorderStroke(1.dp, borderColor),
        ) {
            Row(
                modifier = Modifier
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                items.forEach { item ->
                    val interaction = remember { MutableInteractionSource() }
                    val bg by animateColorAsState(
                        targetValue = if (item.selected) {
                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.85f)
                        } else {
                            Color.Transparent
                        },
                        label = "scroll_pill_bg",
                    )
                    val fg by animateColorAsState(
                        targetValue = if (item.selected) {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        label = "scroll_pill_fg",
                    )
                    val border by animateColorAsState(
                        targetValue = if (item.selected) accent.copy(alpha = 0.50f) else Color.Transparent,
                        label = "scroll_pill_border",
                    )
                    val onClick = rememberHapticClick(item.onClick)
                    Row(
                        modifier = Modifier
                            .heightIn(min = 44.dp)
                            .pressScale(interaction, pressedScale = 0.96f)
                            .clip(CircleShape)
                            .background(bg, CircleShape)
                            .border(1.dp, border, CircleShape)
                            .faserfFocus(shape = CircleShape, accent = accent)
                            .semantics { selected = item.selected }
                            .clickable(
                                interactionSource = interaction,
                                indication = null,
                                role = Role.Tab,
                                onClick = onClick,
                            )
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TabIconWithBadge(item, fg)
                        Text(
                            text = item.label,
                            color = fg,
                            fontSize = 13.sp,
                            fontWeight = if (item.selected) FontWeight.SemiBold else FontWeight.Medium,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }
        }
    }
}

/**
 * 10-ft Android TV D-Pad top pill tab bar using [FaserfTvTokens] spacing/focus metrics
 * and a spring-gliding [SlidingFocusPillIndicator] behind the active/focused pill.
 */
@Composable
fun FaserfTvTopPillBar(
    items: List<FloatingPillItem>,
    modifier: Modifier = Modifier,
) {
    val accent = MaterialTheme.colorScheme.primary
    val colorScheme = MaterialTheme.colorScheme
    val isOled = LocalFaserfIsOled.current
    val density = LocalDensity.current
    val bounds = remember { mutableStateMapOf<Int, Pair<Int, Int>>() }
    var focusedIdx by remember { mutableStateOf<Int?>(null) }
    val selectedIdx = items.indexOfFirst { it.selected }.coerceAtLeast(0)
    val indicatorIdx = focusedIdx ?: selectedIdx
    val activeSpan = bounds[indicatorIdx]
    val activePalette = resolveTvPillPalette(
        selected = true,
        focused = focusedIdx != null,
        colorScheme = colorScheme,
        isOled = isOled,
    )

    ProvideFaserfTvPivotScroll {
        Box(
            modifier = modifier
                .fillMaxWidth()
                .heightIn(min = FaserfTvTokens.TopBarHeightDp.dp)
                .padding(horizontal = FaserfTvTokens.ShelfStartDp.dp, vertical = 8.dp)
                .focusGroup(),
            contentAlignment = Alignment.CenterStart,
        ) {
            Box(
                modifier = Modifier
                    .horizontalScroll(rememberScrollState())
                    .padding(vertical = 4.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (activeSpan != null) {
                    SlidingFocusPillIndicator(
                        targetOffsetX = with(density) { activeSpan.first.toDp() },
                        targetWidth = with(density) { activeSpan.second.toDp() },
                        height = FaserfTvPillDefaults.Height,
                        fillColor = activePalette.background,
                        borderColor = activePalette.border,
                    )
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(FaserfTvPillDefaults.Spacing),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    items.forEachIndexed { idx, item ->
                        val isHighlighted = item.selected || focusedIdx == idx
                        val pillPalette = resolveTvPillPalette(
                            selected = item.selected,
                            focused = focusedIdx == idx,
                            colorScheme = colorScheme,
                            isOled = isOled,
                        )
                        val fg by animateColorAsState(
                            targetValue = pillPalette.foreground,
                            label = "tv_tab_fg",
                        )
                        Row(
                            modifier = Modifier
                                .height(FaserfTvPillDefaults.Height)
                                .onPlaced { coords ->
                                    val x = coords.positionInParent().x.roundToInt()
                                    bounds[idx] = x to coords.size.width
                                }
                                .clip(FaserfTvPillDefaults.Shape)
                                .faserfFocus(
                                    shape = FaserfTvPillDefaults.Shape,
                                    accent = accent,
                                    borderWidth = FaserfTvTokens.FocusRingWidthDp.dp,
                                    focusedScale = FaserfTvTokens.FocusScale,
                                    onFocusChange = { hasFocus ->
                                        if (hasFocus) focusedIdx = idx else if (focusedIdx == idx) focusedIdx = null
                                    },
                                )
                                .semantics { selected = item.selected }
                                .clickable(role = Role.Tab, onClick = item.onClick)
                                .padding(horizontal = FaserfTvPillDefaults.HorizontalPadding),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            TabIconWithBadge(item, fg)
                            Text(
                                text = item.label,
                                color = fg,
                                fontSize = 14.sp,
                                fontWeight = if (isHighlighted) FontWeight.SemiBold else FontWeight.Medium,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * 10-ft TV docked focusable mini-player bar container with [SlidingFocusPillIndicator]
 * accent highlight and [faserfFocus] D-Pad ring.
 */
@Composable
fun FaserfTvDockedMiniPlayerBar(
    accentColor: Color,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    var hasFocus by remember { mutableStateOf(false) }
    var barWidthPx by remember { mutableStateOf(0) }
    val density = LocalDensity.current
    val shape = RoundedCornerShape(FaserfGlass.RadiusXl)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(
                start = FaserfTvTokens.ShelfStartDp.dp,
                end = FaserfTvTokens.ShelfStartDp.dp,
                top = 6.dp,
                bottom = 14.dp,
            ),
    ) {
        GlassSurface(
            modifier = Modifier
                .fillMaxWidth()
                .onPlaced { barWidthPx = it.size.width }
                .faserfFocus(
                    shape = shape,
                    accent = accentColor,
                    borderWidth = FaserfTvTokens.FocusBorderDp.dp,
                    focusedScale = 1.015f,
                    onFocusChange = { hasFocus = it },
                ),
            shape = shape,
            borderColor = if (hasFocus) accentColor.copy(alpha = 0.72f) else Color.Unspecified,
        ) {
            if (hasFocus && barWidthPx > 0) {
                SlidingFocusPillIndicator(
                    targetOffsetX = 12.dp,
                    targetWidth = with(density) { (barWidthPx * 0.28f).toDp() }.coerceAtLeast(64.dp),
                    height = 4.dp,
                    fillColor = accentColor.copy(alpha = 0.85f),
                    borderColor = accentColor.copy(alpha = 0.40f),
                    modifier = Modifier.align(Alignment.TopStart).padding(top = 2.dp),
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .focusGroup()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
            ) {
                content()
            }
        }
    }
}

/**
 * Horizontally scrollable, non-truncating tab pill row optimized for 10-ft TV D-Pad
 * navigation and compact viewports with many destinations.
 */
@Composable
fun FaserfScrollableTabPills(
    tabs: List<FaserfVirtualTab>,
    selectedTabId: String?,
    onSelectTab: (String) -> Unit,
    isTv: Boolean,
    modifier: Modifier = Modifier,
) {
    val pillContent: @Composable () -> Unit = {
        Row(
            modifier = modifier
                .focusGroup()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(if (isTv) 12.dp else 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            tabs.forEach { tab ->
                val selected = tab.id == selectedTabId
                val containerColor = if (selected) {
                    MaterialTheme.colorScheme.primaryContainer
                } else {
                    MaterialTheme.colorScheme.surfaceContainerHigh
                }
                val contentColor = if (selected) {
                    MaterialTheme.colorScheme.onPrimaryContainer
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                }
                val borderColor = if (selected) {
                    MaterialTheme.colorScheme.primary.copy(alpha = 0.65f)
                } else {
                    MaterialTheme.colorScheme.outlineVariant
                }
                Surface(
                    modifier = Modifier
                        .heightIn(min = if (isTv) 48.dp else 40.dp)
                        .clip(CircleShape)
                        .faserfFocus(shape = CircleShape, accent = MaterialTheme.colorScheme.primary)
                        .clickable { onSelectTab(tab.id) },
                    shape = CircleShape,
                    color = containerColor,
                    border = BorderStroke(1.dp, borderColor),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = if (isTv) 18.dp else 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(tab.icon, contentDescription = null, tint = contentColor, modifier = Modifier.size(18.dp))
                        Text(
                            text = tab.label,
                            style = if (isTv) MaterialTheme.typography.labelLarge else MaterialTheme.typography.labelMedium,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                            color = contentColor,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Visible,
                        )
                        if (tab.badgeCount > 0) {
                            Badge(
                                containerColor = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHighest,
                                contentColor = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                            ) {
                                Text(if (tab.badgeCount > 99) "99+" else tab.badgeCount.toString())
                            }
                        }
                    }
                }
            }
        }
    }
    if (isTv) {
        ProvideFaserfTvPivotScroll(content = pillContent)
    } else {
        pillContent()
    }
}

@Composable
private fun TabIconWithBadge(item: FloatingPillItem, tint: Color) {
    if (item.badgeCount > 0) {
        BadgedBox(badge = { Badge { Text(if (item.badgeCount > 99) "99+" else item.badgeCount.toString()) } }) {
            Icon(
                imageVector = item.icon,
                contentDescription = item.contentDescription ?: item.label,
                tint = tint,
                modifier = Modifier.size(18.dp),
            )
        }
    } else {
        Icon(
            imageVector = item.icon,
            contentDescription = item.contentDescription ?: item.label,
            tint = tint,
            modifier = Modifier.size(18.dp),
        )
    }
}
