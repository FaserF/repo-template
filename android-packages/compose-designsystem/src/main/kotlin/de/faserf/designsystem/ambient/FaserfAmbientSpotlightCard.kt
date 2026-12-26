// SPDX-License-Identifier: MIT
package de.faserf.designsystem.ambient

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Shared Liquid-Glass spotlight card, live progress bar, quiet status pill, and
 * rotation progress indicator primitives used by Launcher Notification Center,
 * TV SmartFeed, Phone SmartSpace, and Ambient screensaver overlays.
 */
@Composable
fun FaserfAmbientSpotlightSurface(
    accentColor: Color,
    isUrgent: Boolean = false,
    modifier: Modifier = Modifier,
    progressFraction: Float? = null,
    content: @Composable () -> Unit,
) {
    val shape = RoundedCornerShape(18.dp)
    val baseFill = if (isUrgent) Color(0xCC2A1116) else Color(0xB80B1324)
    val borderBrush = Brush.verticalGradient(
        colors = listOf(
            Color.White.copy(alpha = if (isUrgent) 0.28f else 0.18f),
            accentColor.copy(alpha = if (isUrgent) 0.55f else 0.24f),
        ),
    )
    Box(
        modifier = modifier
            .clip(shape)
            .background(baseFill)
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        Color.White.copy(alpha = 0.08f),
                        Color.Transparent,
                    ),
                ),
            )
            .border(1.dp, borderBrush, shape),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Box(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp)) {
                content()
            }
            if (progressFraction != null) {
                FaserfLiveProgressTrack(
                    progress = progressFraction,
                    accentColor = accentColor,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
fun FaserfLiveProgressTrack(
    progress: Float,
    accentColor: Color,
    modifier: Modifier = Modifier,
    heightDp: Int = 3,
) {
    val clamped = progress.coerceIn(0f, 1f)
    Box(
        modifier = modifier
            .height(heightDp.dp)
            .background(Color.White.copy(alpha = 0.10f)),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth(clamped)
                .fillMaxHeight()
                .background(accentColor.copy(alpha = 0.90f)),
        )
    }
}

@Composable
fun FaserfAmbientBadge(
    icon: String,
    label: String,
    accentColor: Color,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon.isNotBlank()) {
            Text(text = icon, fontSize = 11.sp)
        }
        Text(
            text = label.uppercase(),
            color = accentColor,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = FontFamily.Monospace,
            letterSpacing = 0.8.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
fun FaserfQuietStatusPill(
    label: String,
    accentColor: Color = Color(0xFF94A3B8),
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .clip(CircleShape)
            .background(Color(0xA60B1324))
            .border(1.dp, accentColor.copy(alpha = 0.22f), CircleShape)
            .padding(horizontal = 11.dp, vertical = 5.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            color = Color(0xFFE2E8F0),
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
fun FaserfSpotlightDots(
    count: Int,
    activeIndex: Int,
    accentColor: Color = Color(0xFF38BDF8),
    modifier: Modifier = Modifier,
) {
    if (count <= 1) return
    val visible = count.coerceAtMost(7)
    val safeActive = activeIndex.mod(count).coerceIn(0, visible - 1)
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        repeat(visible) { idx ->
            val active = idx == safeActive
            Box(
                modifier = Modifier
                    .height(3.dp)
                    .width(if (active) 14.dp else 4.dp)
                    .clip(CircleShape)
                    .background(if (active) accentColor else Color.White.copy(alpha = 0.28f)),
            )
        }
    }
}
