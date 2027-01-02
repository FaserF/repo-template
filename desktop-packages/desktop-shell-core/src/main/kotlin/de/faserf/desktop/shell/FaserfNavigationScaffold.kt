// SPDX-License-Identifier: MIT
package de.faserf.desktop.shell

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** A single navigation destination inside [FaserfNavigationScaffold]. */
@Immutable
data class FaserfNavItem(
    val id: String,
    val label: String,
    val icon: ImageVector,
    val badgeCount: Int = 0,
    val contentDescription: String = label,
    val testTag: String? = null,
)

/** A logical group of navigation items with an optional subtle uppercase header. */
@Immutable
data class FaserfNavSection(
    val id: String,
    val title: String? = null,
    val items: List<FaserfNavItem>,
)

/**
 * Collapsible desktop navigation scaffold (Fluent 2 calm Mica/tonal layering):
 * - Animated `228.dp` expanded / `68.dp` collapsed sidebar (scaled up in 10-ft TV mode).
 * - Grouped sections (target `<= 4` primary items + top `Ctrl+K` slot + bottom Settings).
 * - Smooth hover/focus pills (`2.dp` focus ring) and leading active accent indicator bar.
 * - Pinned bottom footer that is never clipped (middle section scrolls independently).
 */
@Composable
fun FaserfNavigationScaffold(
    sections: List<FaserfNavSection>,
    selectedId: String,
    onSelect: (FaserfNavItem) -> Unit,
    modifier: Modifier = Modifier,
    expanded: Boolean = true,
    onToggleExpanded: (() -> Unit)? = null,
    tvMode: Boolean = LocalFaserfMetrics.current.isTvMode,
    header: (@Composable (expanded: Boolean) -> Unit)? = null,
    footer: (@Composable (expanded: Boolean) -> Unit)? = null,
    topBar: (@Composable () -> Unit)? = null,
    bottomAccessory: (@Composable () -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    val palette = LocalFaserfPalette.current
    val metrics = remember(tvMode) { FaserfDesktopMetrics.forMode(tvMode) }
    val targetWidth = if (expanded) metrics.sidebarExpandedWidth else metrics.sidebarCollapsedWidth
    val sidebarWidth by animateDpAsState(targetWidth, tween(180), label = "sidebarWidth")

    CompositionLocalProvider(
        LocalFaserfMetrics provides metrics,
        LocalContentColor provides palette.text,
    ) {
        Row(
            modifier = modifier
                .fillMaxSize()
                .background(palette.background),
        ) {
            Column(
                modifier = Modifier
                    .width(sidebarWidth)
                    .fillMaxHeight()
                    .background(palette.surface)
                    .padding(vertical = 12.dp, horizontal = 8.dp),
            ) {
                SidebarHeaderRow(
                    expanded = expanded,
                    header = header,
                    onToggleExpanded = onToggleExpanded,
                )
                Spacer(Modifier.height(8.dp))

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    sections.forEachIndexed { index, section ->
                        if (index > 0) Spacer(Modifier.height(10.dp))
                        if (expanded && !section.title.isNullOrBlank()) {
                            Text(
                                text = section.title.uppercase(),
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.textMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            )
                        } else if (!expanded && index > 0) {
                            HorizontalDivider(
                                color = palette.hairline,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            )
                        }
                        for (item in section.items) {
                            SidebarNavItemRow(
                                item = item,
                                selected = item.id == selectedId,
                                expanded = expanded,
                                metrics = metrics,
                                onClick = { onSelect(item) },
                            )
                        }
                    }
                }

                if (footer != null) {
                    HorizontalDivider(
                        color = palette.hairline,
                        modifier = Modifier.padding(vertical = 8.dp),
                    )
                    Box(modifier = Modifier.fillMaxWidth()) {
                        footer(expanded)
                    }
                }
            }

            Box(
                modifier = Modifier
                    .width(1.dp)
                    .fillMaxHeight()
                    .background(palette.hairline),
            )

            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .background(palette.background),
            ) {
                topBar?.invoke()
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                ) {
                    content()
                }
                bottomAccessory?.invoke()
            }
        }
    }
}

@Composable
private fun SidebarHeaderRow(
    expanded: Boolean,
    header: (@Composable (expanded: Boolean) -> Unit)?,
    onToggleExpanded: (() -> Unit)?,
) {
    val palette = LocalFaserfPalette.current
    val toggleButton: @Composable () -> Unit = {
        if (onToggleExpanded != null) {
            val interaction = remember { MutableInteractionSource() }
            val hovered by interaction.collectIsHoveredAsState()
            val bg by animateColorAsState(
                if (hovered) palette.hoverTint else Color.Transparent,
                tween(120),
                label = "toggleBg",
            )
            val toggleShape = RoundedCornerShape(8.dp)
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .testTag("action/sidebar.toggle")
                    .clip(toggleShape)
                    .faserfDesktopFocusRing(interaction, toggleShape)
                    .background(bg)
                    .faserfPointerHand()
                    .clickable(
                        interactionSource = interaction,
                        indication = null,
                        role = Role.Button,
                        onClick = onToggleExpanded,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = if (expanded) Icons.Rounded.ChevronLeft else Icons.Rounded.ChevronRight,
                    contentDescription = if (expanded) "Collapse sidebar" else "Expand sidebar",
                    tint = palette.textMuted,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }

    if (expanded) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            if (header != null) {
                Box(modifier = Modifier.weight(1f, fill = false)) { header(true) }
            }
            toggleButton()
        }
    } else {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (header != null) {
                header(false)
            }
            toggleButton()
        }
    }
}

@Composable
private fun SidebarNavItemRow(
    item: FaserfNavItem,
    selected: Boolean,
    expanded: Boolean,
    metrics: FaserfDesktopMetrics,
    onClick: () -> Unit,
) {
    val palette = LocalFaserfPalette.current
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val focused by interaction.collectIsFocusedAsState()

    val pillColor by animateColorAsState(
        targetValue = when {
            focused -> palette.focusTint
            selected -> palette.selectedPill
            hovered -> palette.hoverTint
            else -> Color.Transparent
        },
        animationSpec = tween(120),
        label = "navPill",
    )
    val contentColor = if (selected || focused) palette.text else palette.textMuted

    val navShape = RoundedCornerShape(10.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(metrics.navItemHeight)
            .then(if (item.testTag != null) Modifier.testTag(item.testTag) else Modifier)
            .clip(navShape)
            .background(pillColor)
            .faserfDesktopFocusRing(interaction, navShape)
            .faserfPointerHand()
            .selectable(
                selected = selected,
                interactionSource = interaction,
                indication = null,
                role = Role.Tab,
                onClick = onClick,
            )
            .padding(horizontal = if (expanded) 8.dp else 0.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = if (expanded) Arrangement.Start else Arrangement.Center,
    ) {
        if (expanded) {
            Box(
                modifier = Modifier
                    .width(3.dp)
                    .height(if (selected) 18.dp else 0.dp)
                    .clip(CircleShape)
                    .background(if (selected) palette.accent else Color.Transparent),
            )
            Spacer(Modifier.width(9.dp))
        }
        Icon(
            imageVector = item.icon,
            contentDescription = item.contentDescription,
            tint = if (selected) palette.accent else contentColor,
            modifier = Modifier.size(metrics.navIconSize),
        )
        if (expanded) {
            Spacer(Modifier.width(12.dp))
            Text(
                text = item.label,
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                ),
                color = contentColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (item.badgeCount > 0) {
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(palette.accent)
                        .padding(horizontal = 6.dp, vertical = 1.dp),
                ) {
                    Text(
                        text = if (item.badgeCount > 99) "99+" else item.badgeCount.toString(),
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.onAccent,
                    )
                }
            }
        }
    }
}
