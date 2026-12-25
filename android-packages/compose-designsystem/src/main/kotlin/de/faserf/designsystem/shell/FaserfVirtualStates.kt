// SPDX-License-Identifier: MIT
package de.faserf.designsystem.shell

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.designsystem.dpad.faserfFocus
import de.faserf.designsystem.glass.FaserfSkeleton
import de.faserf.designsystem.glass.SkeletonHeroCard
import de.faserf.designsystem.glass.SkeletonListRows

enum class VirtualSkeletonStyle {
    LIST,
    POSTER_GRID,
    CHAT,
}

/**
 * Shared cold-load skeleton renderer for Virtual Apps — replaces bare centered spinners
 * on black screens with immediate layout-matched shimmering placeholders.
 */
@Composable
fun FaserfVirtualLoadingSkeleton(
    isTv: Boolean,
    style: VirtualSkeletonStyle = VirtualSkeletonStyle.LIST,
    modifier: Modifier = Modifier,
) {
    val hPad = if (isTv) 28.dp else 16.dp
    Column(
        modifier = modifier.fillMaxWidth().padding(horizontal = hPad, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        when (style) {
            VirtualSkeletonStyle.POSTER_GRID -> {
                SkeletonHeroCard(height = if (isTv) 200.dp else 168.dp)
                val cols = if (isTv) 5 else 3
                repeat(2) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        repeat(cols) {
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                FaserfSkeleton(
                                    modifier = Modifier.fillMaxWidth().aspectRatio(2f / 3f),
                                    shape = RoundedCornerShape(14.dp),
                                )
                                FaserfSkeleton(
                                    modifier = Modifier.fillMaxWidth(0.76f).height(12.dp),
                                    shape = RoundedCornerShape(6.dp),
                                )
                            }
                        }
                    }
                }
            }
            VirtualSkeletonStyle.CHAT -> {
                repeat(4) { idx ->
                    val alignEnd = idx % 2 == 1
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = if (alignEnd) Arrangement.End else Arrangement.Start,
                    ) {
                        FaserfSkeleton(
                            modifier = Modifier
                                .fillMaxWidth(if (alignEnd) 0.62f else 0.78f)
                                .height(if (idx == 2) 78.dp else 54.dp),
                            shape = RoundedCornerShape(20.dp),
                        )
                    }
                }
            }
            VirtualSkeletonStyle.LIST -> SkeletonListRows(count = 6)
        }
    }
}

/**
 * Clean Material 3 Expressive setup / empty state card used whenever a Virtual App's
 * backing service is not configured or has no synced items yet.
 */
@Composable
fun FaserfServiceSetupCard(
    icon: ImageVector,
    title: String,
    body: String,
    primaryActionLabel: String,
    onPrimaryAction: () -> Unit,
    modifier: Modifier = Modifier,
    secondaryActionLabel: String? = null,
    onSecondaryAction: (() -> Unit)? = null,
    accentColor: Color = MaterialTheme.colorScheme.primary,
) {
    Box(
        modifier = modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 28.dp),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            modifier = Modifier.widthIn(max = 460.dp).fillMaxWidth(),
            shape = RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 28.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(56.dp)
                        .clip(CircleShape)
                        .background(accentColor.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(icon, contentDescription = null, tint = accentColor, modifier = Modifier.size(28.dp))
                }
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center,
                )
                Text(
                    text = body,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(4.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Button(
                        onClick = onPrimaryAction,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = accentColor,
                            contentColor = MaterialTheme.colorScheme.onPrimary,
                        ),
                        modifier = Modifier.faserfFocus(RoundedCornerShape(999.dp)),
                    ) {
                        Text(primaryActionLabel, maxLines = 1, fontWeight = FontWeight.SemiBold)
                    }
                    if (secondaryActionLabel != null && onSecondaryAction != null) {
                        TextButton(
                            onClick = onSecondaryAction,
                            modifier = Modifier.faserfFocus(RoundedCornerShape(999.dp)),
                        ) {
                            Text(secondaryActionLabel, maxLines = 1, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}

/**
 * Refined tonal status/offline banner replacing harsh muddy-yellow alert boxes.
 */
@Composable
fun FaserfSubtleStatusBanner(
    icon: ImageVector,
    text: String,
    accentColor: Color = MaterialTheme.colorScheme.primary,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = accentColor.copy(alpha = 0.12f),
        border = BorderStroke(0.75.dp, accentColor.copy(alpha = 0.24f)),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(icon, contentDescription = null, tint = accentColor, modifier = Modifier.size(16.dp))
            Text(
                text = text,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.90f),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (actionLabel != null && onAction != null) {
                Text(
                    text = actionLabel,
                    color = accentColor,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .clickable(onClick = onAction)
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }
        }
    }
}
