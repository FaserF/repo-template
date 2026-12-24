// SPDX-License-Identifier: MIT
package de.faserf.designsystem.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected as semanticsSelected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val ChipPillShape = RoundedCornerShape(999.dp)
private val ChipUnselectedBg = Color.White.copy(alpha = 0.08f)
private val ChipUnselectedBorder = Color.White.copy(alpha = 0.16f)
private val ChipUnselectedContent = Color.White.copy(alpha = 0.88f)
private const val CHIP_DISABLED_ALPHA = 0.45f
private const val CHIP_COLOR_ANIM_MS = 160

/**
 * Apple Music Liquid Glass / Revera Immersive pill filter chip with explicit
 * high-contrast colors that never fall back to Material 3 default lavender/black.
 */
@Composable
fun FaserfGlassChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    accentColor: Color = Color(0xFFFA233B),
    enabled: Boolean = true,
) {
    val targetBg = if (selected) accentColor else ChipUnselectedBg
    val targetBorder = if (selected) accentColor.copy(alpha = 0.6f) else ChipUnselectedBorder
    val targetContent = if (selected) Color.White else ChipUnselectedContent

    val backgroundColor by animateColorAsState(
        targetValue = targetBg,
        animationSpec = tween(durationMillis = CHIP_COLOR_ANIM_MS),
        label = "glass_chip_bg",
    )
    val borderColor by animateColorAsState(
        targetValue = targetBorder,
        animationSpec = tween(durationMillis = CHIP_COLOR_ANIM_MS),
        label = "glass_chip_border",
    )
    val contentColor by animateColorAsState(
        targetValue = targetContent,
        animationSpec = tween(durationMillis = CHIP_COLOR_ANIM_MS),
        label = "glass_chip_content",
    )

    Row(
        modifier = modifier
            .alpha(if (enabled) 1f else CHIP_DISABLED_ALPHA)
            .heightIn(min = 40.dp)
            .clip(ChipPillShape)
            .background(backgroundColor, ChipPillShape)
            .border(width = 1.dp, color = borderColor, shape = ChipPillShape)
            .semantics { semanticsSelected = selected }
            .clickable(
                enabled = enabled,
                role = Role.Button,
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            )
            .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(16.dp),
            )
        }
        BasicText(
            text = label,
            style = TextStyle(
                color = contentColor,
                fontSize = 13.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                letterSpacing = 0.1.sp,
            ),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * Horizontally scrollable row for [FaserfGlassChip] items.
 */
@Composable
fun FaserfGlassChipRow(
    modifier: Modifier = Modifier,
    horizontalArrangement: Arrangement.Horizontal = Arrangement.spacedBy(8.dp),
    content: @Composable RowScope.() -> Unit,
) {
    Row(
        modifier = modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = horizontalArrangement,
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}
