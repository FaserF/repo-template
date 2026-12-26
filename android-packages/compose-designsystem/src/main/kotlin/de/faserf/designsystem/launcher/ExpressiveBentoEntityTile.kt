// SPDX-License-Identifier: MIT
package de.faserf.designsystem.launcher

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.designsystem.glass.FaserfGlass
import de.faserf.designsystem.glass.FaserfGlassTier
import de.faserf.designsystem.glass.LocalFaserfGlassTier

/**
 * Touch-native Home Assistant bento control tile with active tonal glow and
 * optional inline horizontal scrub bar for brightness/temperature adjustments.
 */
@Composable
fun ExpressiveBentoEntityTile(
    title: String,
    subtitle: String,
    isActive: Boolean,
    accentColor: Color,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    scrubValue: Float? = null,
    onScrubChange: ((Float) -> Unit)? = null,
    tier: FaserfGlassTier = LocalFaserfGlassTier.current,
    icon: (@Composable () -> Unit)? = null,
) {
    val shape = RoundedCornerShape(FaserfGlass.RadiusLg)
    val latestOnScrub by rememberUpdatedState(onScrubChange)
    val clamped = (scrubValue ?: 0f).coerceIn(0f, 1f)
    val scheme = MaterialTheme.colorScheme
    val bgFill = when {
        isActive && tier == FaserfGlassTier.OLED_ZERO_BLUR -> accentColor.copy(alpha = 0.16f)
        isActive -> accentColor.copy(alpha = 0.20f)
        tier == FaserfGlassTier.OLED_ZERO_BLUR -> scheme.surfaceContainerLow
        else -> scheme.surfaceContainer
    }
    Box(
        modifier = modifier
            .clip(shape)
            .drawBehind {
                if (isActive && tier != FaserfGlassTier.OLED_ZERO_BLUR) {
                    drawRect(
                        brush = Brush.radialGradient(
                            colors = listOf(accentColor.copy(alpha = 0.18f), Color.Transparent),
                            center = Offset(size.width * 0.2f, size.height * 0.2f),
                            radius = size.maxDimension.coerceAtLeast(1f) * 0.9f,
                        ),
                    )
                }
            }
            .background(bgFill, shape)
            .border(1.dp, if (isActive) accentColor.copy(alpha = 0.55f) else scheme.outlineVariant.copy(alpha = 0.28f), shape)
            .clickable(onClick = onToggle)
            .padding(14.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (icon != null) icon()
                Column(modifier = Modifier.weight(1f)) {
                    BasicText(
                        text = title,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = TextStyle(color = scheme.onSurface, fontSize = 14.sp, fontWeight = FontWeight.SemiBold),
                    )
                    BasicText(
                        text = subtitle,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = TextStyle(
                            color = if (isActive) scheme.onSurface.copy(alpha = 0.88f) else scheme.onSurfaceVariant,
                            fontSize = 11.sp,
                        ),
                    )
                }
            }
            if (scrubValue != null && onScrubChange != null) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(10.dp)
                        .clip(CircleShape)
                        .background(scheme.surfaceContainerHighest, CircleShape)
                        .pointerInput(Unit) {
                            detectHorizontalDragGestures { change, _ ->
                                change.consume()
                                val frac = (change.position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                                latestOnScrub?.invoke(frac)
                            }
                        },
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(clamped)
                            .height(10.dp)
                            .clip(CircleShape)
                            .background(if (isActive) accentColor else scheme.onSurfaceVariant.copy(alpha = 0.55f), CircleShape),
                    )
                }
            }
        }
    }
}
