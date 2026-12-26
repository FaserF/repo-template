// SPDX-License-Identifier: MIT
package de.faserf.desktop.shell

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.unit.sp

@Immutable
data class FaserfDesktopDockOrb(
    val icon: ImageVector,
    val contentDescription: String,
    val onClick: () -> Unit,
    val selected: Boolean = false,
)

/**
 * Floating bottom liquid-glass pill dock for Compose Desktop matching Mobile, TV, and Web shells.
 * Includes optional stacked mini-player/accessory above the pill and trailing search/action orb.
 */
@Composable
fun FaserfFloatingDesktopDock(
    items: List<FaserfNavItem>,
    selectedId: String,
    onSelect: (FaserfNavItem) -> Unit,
    modifier: Modifier = Modifier,
    minimized: Boolean = false,
    trailingOrb: FaserfDesktopDockOrb? = null,
    aboveDockSlot: (@Composable () -> Unit)? = null,
) {
    val palette = LocalFaserfPalette.current
    val dockHeight by animateDpAsState(
        targetValue = if (minimized) 44.dp else 56.dp,
        animationSpec = spring(dampingRatio = 0.80f, stiffness = 360f),
        label = "desktop_dock_height",
    )

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (aboveDockSlot != null) {
            Box(modifier = Modifier.widthIn(max = 760.dp).fillMaxWidth()) {
                aboveDockSlot()
            }
        }
        Row(
            modifier = Modifier.widthIn(max = 760.dp).fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(
                modifier = Modifier
                    .weight(1f, fill = false)
                    .height(dockHeight),
                shape = CircleShape,
                color = palette.surface.copy(alpha = 0.86f),
                border = BorderStroke(1.dp, Color.White.copy(alpha = if (palette.isDark) 0.14f else 0.25f)),
                shadowElevation = 14.dp,
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    items.forEach { item ->
                        val selected = item.id == selectedId
                        val interaction = remember { MutableInteractionSource() }
                        val hovered by interaction.collectIsHoveredAsState()
                        val bg by animateColorAsState(
                            when {
                                selected -> palette.accent.copy(alpha = 0.22f)
                                hovered -> palette.hoverTint
                                else -> Color.Transparent
                            },
                            label = "desktop_dock_bg_${item.id}",
                        )
                        val fg by animateColorAsState(
                            if (selected) palette.accent else palette.textMuted,
                            label = "desktop_dock_fg_${item.id}",
                        )
                        Row(
                            modifier = Modifier
                                .height(dockHeight - 10.dp)
                                .then(if (item.testTag != null) Modifier.testTag(item.testTag) else Modifier)
                                .clip(CircleShape)
                                .background(bg, CircleShape)
                                .border(
                                    1.dp,
                                    if (selected) palette.accent.copy(alpha = 0.45f) else Color.Transparent,
                                    CircleShape,
                                )
                                .faserfDesktopFocusRing(interaction, CircleShape)
                                .hoverable(interaction)
                                .faserfPointerHand()
                                .clickable(
                                    interactionSource = interaction,
                                    indication = null,
                                    role = Role.Tab,
                                    onClick = { onSelect(item) },
                                )
                                .padding(horizontal = if (minimized) 12.dp else 16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(7.dp),
                        ) {
                            Icon(item.icon, contentDescription = item.contentDescription, tint = fg, modifier = Modifier.size(18.dp))
                            if (!minimized) {
                                Text(
                                    text = item.label,
                                    color = if (selected) palette.text else fg,
                                    fontSize = 13.sp,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }

            if (trailingOrb != null) {
                val orbInteraction = remember { MutableInteractionSource() }
                val orbHovered by orbInteraction.collectIsHoveredAsState()
                Surface(
                    modifier = Modifier
                        .size(dockHeight)
                        .faserfDesktopFocusRing(orbInteraction, CircleShape)
                        .hoverable(orbInteraction)
                        .faserfPointerHand()
                        .clickable(
                            interactionSource = orbInteraction,
                            indication = null,
                            role = Role.Button,
                            onClick = trailingOrb.onClick,
                        ),
                    shape = CircleShape,
                    color = when {
                        trailingOrb.selected -> palette.accent.copy(alpha = 0.25f)
                        orbHovered -> palette.surface.copy(alpha = 0.96f)
                        else -> palette.surface.copy(alpha = 0.86f)
                    },
                    border = BorderStroke(
                        1.dp,
                        if (trailingOrb.selected) palette.accent.copy(alpha = 0.55f) else Color.White.copy(alpha = 0.14f),
                    ),
                    shadowElevation = 14.dp,
                ) {
                    Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                        Icon(
                            trailingOrb.icon,
                            contentDescription = trailingOrb.contentDescription,
                            tint = if (trailingOrb.selected) palette.accent else MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }
        }
    }
}
