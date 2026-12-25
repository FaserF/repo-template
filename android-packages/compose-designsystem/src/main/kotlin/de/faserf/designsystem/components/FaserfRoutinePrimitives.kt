// SPDX-License-Identifier: MIT
package de.faserf.designsystem.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.designsystem.dpad.faserfFocus
import de.faserf.designsystem.glass.FaserfGlass
import de.faserf.designsystem.glass.GlassSurface
import de.faserf.designsystem.tokens.FaserfDarkColors
import de.faserf.designsystem.tokens.FaserfEcoAccents
import de.faserf.designsystem.tokens.FaserfLightColors
import de.faserf.designsystem.tokens.FaserfTvTokens
import de.faserf.designsystem.tokens.LocalFaserfIsDark

/** Semantic role of a step inside a visual routine builder. */
enum class RoutineStepRole {
    TRIGGER,
    CONDITION,
    ACTION,
    EXIT_ACTION,
}

/** Resolves semantic token tint colors for [RoutineStepRole] without hardcoded hexes. */
object RoutineStepTokens {
    fun accentFor(role: RoutineStepRole, darkTheme: Boolean = true): Color = when (role) {
        RoutineStepRole.TRIGGER -> FaserfEcoAccents.Ha.accent
        RoutineStepRole.CONDITION -> if (darkTheme) FaserfDarkColors.Warn else FaserfLightColors.Warn
        RoutineStepRole.ACTION -> FaserfEcoAccents.Nexscore.accent
        RoutineStepRole.EXIT_ACTION -> FaserfEcoAccents.Jellyfin.accent
    }

    fun statusAccent(active: Boolean, darkTheme: Boolean = true): Color = when {
        active && darkTheme -> FaserfDarkColors.Ok
        active -> FaserfLightColors.Ok
        darkTheme -> FaserfDarkColors.TextMuted
        else -> FaserfLightColors.TextMuted
    }

    fun statusContainer(active: Boolean, darkTheme: Boolean = true): Color = when {
        active && darkTheme -> FaserfDarkColors.OkSoft
        active -> FaserfLightColors.OkSoft
        darkTheme -> FaserfDarkColors.Surface2
        else -> FaserfLightColors.Surface2
    }
}

/**
 * Reusable v10 Glass visual step card for triggers, conditions, actions, and exit actions.
 * Displays an icon badge, category pill, step title, readable summary, and accessible edit/delete controls.
 */
@Composable
fun FaserfRoutineStepCard(
    title: String,
    summary: String,
    categoryLabel: String,
    icon: ImageVector,
    modifier: Modifier = Modifier,
    role: RoutineStepRole = RoutineStepRole.ACTION,
    stepNumber: Int? = null,
    isTv: Boolean = false,
    onEdit: (() -> Unit)? = null,
    onDelete: (() -> Unit)? = null,
    onClick: (() -> Unit)? = null,
) {
    val isDark = LocalFaserfIsDark.current
    val roleAccent = RoutineStepTokens.accentFor(role, isDark)
    val cardShape = RoundedCornerShape(FaserfGlass.RadiusLg)

    GlassSurface(
        modifier = modifier
            .fillMaxWidth()
            .let { base ->
                if (isTv || onClick != null) {
                    base.faserfFocus(
                        shape = cardShape,
                        accent = roleAccent,
                        borderWidth = if (isTv) FaserfTvTokens.FocusBorderDp.dp else FaserfTvTokens.FocusRingWidthDp.dp,
                        focusedScale = if (isTv) 1.02f else 1f,
                    )
                } else {
                    base
                }
            }
            .let { base ->
                if (onClick != null) base.clickable(role = Role.Button, onClick = onClick) else base
            },
        shape = cardShape,
        borderColor = roleAccent.copy(alpha = 0.28f),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(RoundedCornerShape(FaserfGlass.RadiusMd))
                    .background(roleAccent.copy(alpha = 0.16f))
                    .border(1.dp, roleAccent.copy(alpha = 0.36f), RoundedCornerShape(FaserfGlass.RadiusMd)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = categoryLabel,
                    tint = roleAccent,
                    modifier = Modifier.size(22.dp),
                )
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(roleAccent.copy(alpha = 0.16f))
                            .padding(horizontal = 8.dp, vertical = 2.dp),
                    ) {
                        val badgeText = if (stepNumber != null) "#$stepNumber · $categoryLabel" else categoryLabel
                        Text(
                            text = badgeText,
                            color = roleAccent,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (summary.isNotBlank()) {
                    Text(
                        text = summary,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            if (onEdit != null || onDelete != null) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (onEdit != null) {
                        IconButton(
                            onClick = onEdit,
                            modifier = Modifier
                                .size(44.dp)
                                .clip(CircleShape)
                                .let { if (isTv) it.faserfFocus(CircleShape, accent = roleAccent) else it },
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Edit,
                                contentDescription = "Edit step",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                    if (onDelete != null) {
                        IconButton(
                            onClick = onDelete,
                            modifier = Modifier
                                .size(44.dp)
                                .clip(CircleShape)
                                .let { if (isTv) it.faserfFocus(CircleShape, accent = MaterialTheme.colorScheme.error) else it },
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.DeleteOutline,
                                contentDescription = "Delete step",
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Compact semantic status header pill (e.g. Home/Away, Active/Paused, Fleet Synced)
 * built strictly from v10 theme tokens.
 */
@Composable
fun FaserfRoutineHeaderPill(
    label: String,
    active: Boolean,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    isTv: Boolean = false,
    onClick: (() -> Unit)? = null,
) {
    val isDark = LocalFaserfIsDark.current
    val fg = RoutineStepTokens.statusAccent(active, isDark)
    val bg = RoutineStepTokens.statusContainer(active, isDark)
    val border = fg.copy(alpha = if (active) 0.45f else 0.24f)

    Row(
        modifier = modifier
            .heightIn(min = 32.dp)
            .clip(CircleShape)
            .background(bg, CircleShape)
            .border(1.dp, border, CircleShape)
            .let { base ->
                if (onClick != null) {
                    base
                        .let { if (isTv) it.faserfFocus(CircleShape, accent = fg) else it }
                        .clickable(role = Role.Button, onClick = onClick)
                } else {
                    base
                }
            }
            .padding(horizontal = 10.dp, vertical = 5.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = fg,
                modifier = Modifier.size(14.dp),
            )
        } else {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(fg),
            )
        }
        Text(
            text = label,
            color = fg,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Immutable
data class FaserfRoutineQuickAction(
    val id: String,
    val label: String,
    val icon: ImageVector,
    val emphasized: Boolean = false,
    val enabled: Boolean = true,
    val onClick: () -> Unit,
)

/**
 * Horizontally scrollable quick-action row for Routine Studio & Media automation surfaces.
 * Uses Material 3 & FaserF token surfaces with zero hardcoded hex colors.
 */
@Composable
fun FaserfRoutineQuickActionRow(
    actions: List<FaserfRoutineQuickAction>,
    modifier: Modifier = Modifier,
    isTv: Boolean = false,
) {
    val accent = MaterialTheme.colorScheme.primary
    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        actions.forEach { action ->
            val bg = if (action.emphasized) {
                MaterialTheme.colorScheme.primaryContainer
            } else {
                MaterialTheme.colorScheme.surfaceContainerHigh
            }
            val fg = if (action.emphasized) {
                MaterialTheme.colorScheme.onPrimaryContainer
            } else {
                MaterialTheme.colorScheme.onSurface
            }
            val borderColor = if (action.emphasized) {
                accent.copy(alpha = 0.55f)
            } else {
                MaterialTheme.colorScheme.outlineVariant
            }
            Row(
                modifier = Modifier
                    .heightIn(min = 44.dp)
                    .clip(CircleShape)
                    .background(bg, CircleShape)
                    .border(1.dp, borderColor, CircleShape)
                    .let { if (isTv) it.faserfFocus(CircleShape, accent = accent) else it }
                    .clickable(enabled = action.enabled, role = Role.Button, onClick = action.onClick)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = action.icon,
                    contentDescription = null,
                    tint = fg,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = action.label,
                    color = fg,
                    fontSize = 13.sp,
                    fontWeight = if (action.emphasized) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
    }
}
