// SPDX-License-Identifier: MIT
package de.faserf.designsystem.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val EmptyCardShape = RoundedCornerShape(24.dp)
private val EmptyBadgeShape = RoundedCornerShape(16.dp)
private val EmptyPillShape = RoundedCornerShape(999.dp)
private val EmptyCardBg = Color.White.copy(alpha = 0.06f)
private val EmptyCardBorder = Color.White.copy(alpha = 0.12f)
private val EmptySubtitleColor = Color.White.copy(alpha = 0.72f)
private val EmptySecondaryBg = Color.White.copy(alpha = 0.10f)
private val EmptySecondaryBorder = Color.White.copy(alpha = 0.18f)

/**
 * Apple Music Liquid Glass / Revera Immersive empty-state card with explicit
 * high-contrast typography, optional icon badge, and primary/secondary pill actions.
 */
@Composable
fun FaserfEmptyStateCard(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    icon: ImageVector? = null,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    secondaryActionLabel: String? = null,
    onSecondaryAction: (() -> Unit)? = null,
    accentColor: Color = Color(0xFFFA233B),
    compact: Boolean = false,
) {
    val cardPadding = if (compact) 16.dp else 24.dp
    val sectionSpacing = if (compact) 10.dp else 14.dp
    val primaryAction = if (!actionLabel.isNullOrBlank() && onAction != null) actionLabel to onAction else null
    val secondaryAction =
        if (!secondaryActionLabel.isNullOrBlank() && onSecondaryAction != null) {
            secondaryActionLabel to onSecondaryAction
        } else {
            null
        }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(EmptyCardShape)
            .background(EmptyCardBg, EmptyCardShape)
            .border(width = 1.dp, color = EmptyCardBorder, shape = EmptyCardShape)
            .padding(cardPadding),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(sectionSpacing, Alignment.CenterVertically),
    ) {
        if (icon != null) {
            val badgeSize = if (compact) 44.dp else 56.dp
            val iconSize = if (compact) 22.dp else 28.dp
            Box(
                modifier = Modifier
                    .size(badgeSize)
                    .clip(EmptyBadgeShape)
                    .background(accentColor.copy(alpha = 0.16f), EmptyBadgeShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = accentColor,
                    modifier = Modifier.size(iconSize),
                )
            }
        }

        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 6.dp),
        ) {
            BasicText(
                text = title,
                style = TextStyle(
                    color = Color.White,
                    fontSize = if (compact) 16.sp else 18.sp,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center,
                ),
            )
            if (!subtitle.isNullOrBlank()) {
                BasicText(
                    text = subtitle,
                    style = TextStyle(
                        color = EmptySubtitleColor,
                        fontSize = if (compact) 13.sp else 14.sp,
                        lineHeight = if (compact) 18.sp else 20.sp,
                        textAlign = TextAlign.Center,
                    ),
                )
            }
        }

        if (primaryAction != null || secondaryAction != null) {
            if (compact && primaryAction != null && secondaryAction != null) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    EmptyStatePillButton(
                        label = primaryAction.first,
                        onClick = primaryAction.second,
                        backgroundColor = accentColor,
                        borderColor = accentColor.copy(alpha = 0.6f),
                    )
                    EmptyStatePillButton(
                        label = secondaryAction.first,
                        onClick = secondaryAction.second,
                        backgroundColor = EmptySecondaryBg,
                        borderColor = EmptySecondaryBorder,
                    )
                }
            } else {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (primaryAction != null) {
                        EmptyStatePillButton(
                            label = primaryAction.first,
                            onClick = primaryAction.second,
                            backgroundColor = accentColor,
                            borderColor = accentColor.copy(alpha = 0.6f),
                        )
                    }
                    if (secondaryAction != null) {
                        EmptyStatePillButton(
                            label = secondaryAction.first,
                            onClick = secondaryAction.second,
                            backgroundColor = EmptySecondaryBg,
                            borderColor = EmptySecondaryBorder,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyStatePillButton(
    label: String,
    onClick: () -> Unit,
    backgroundColor: Color,
    borderColor: Color,
) {
    Box(
        modifier = Modifier
            .heightIn(min = 44.dp)
            .clip(EmptyPillShape)
            .background(backgroundColor, EmptyPillShape)
            .border(width = 1.dp, color = borderColor, shape = EmptyPillShape)
            .clickable(
                role = Role.Button,
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            )
            .padding(horizontal = 22.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        BasicText(
            text = label,
            style = TextStyle(
                color = Color.White,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
            ),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
