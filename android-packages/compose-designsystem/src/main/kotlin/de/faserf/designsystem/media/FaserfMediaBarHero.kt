// SPDX-License-Identifier: MIT
package de.faserf.designsystem.media

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.designsystem.dpad.faserfFocus
import de.faserf.designsystem.tokens.FaserfDarkColors

@Immutable
data class MediaHeroBadge(
    val label: String,
    val color: Color = Color(0xFF38BDF8),
    val filled: Boolean = false,
)

@Immutable
data class MediaHeroModel(
    val title: String,
    val subtitle: String = "",
    val overview: String = "",
    val ratingLabel: String? = null,
    val year: String? = null,
    val runtimeLabel: String? = null,
    val badges: List<MediaHeroBadge> = emptyList(),
    val primaryActionLabel: String = "Play",
    val secondaryActionLabel: String = "Details",
)

/**
 * Pure dependency-free spotlight hero card with optional backdrop & ClearLogo slots,
 * rating/year/runtime meta line, technical/availability badges, 2-line overview, and glass CTAs.
 */
@Composable
fun FaserfMediaBarHero(
    model: MediaHeroModel,
    onPrimaryAction: () -> Unit,
    onSecondaryAction: () -> Unit,
    modifier: Modifier = Modifier,
    isTv: Boolean = false,
    accentColor: Color = MaterialTheme.colorScheme.primary,
    backdropContent: (@Composable BoxScope.() -> Unit)? = null,
    logoContent: (@Composable () -> Unit)? = null,
    extraActions: (@Composable () -> Unit)? = null,
) {
    val shape = RoundedCornerShape(24.dp)
    val heroHeight = if (isTv) 290.dp else 248.dp

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(heroHeight)
            .clip(shape)
            .background(Color(0xFF0B1220))
            .border(1.dp, Color.White.copy(alpha = 0.12f), shape),
    ) {
        if (backdropContent != null) {
            Box(modifier = Modifier.fillMaxSize(), content = backdropContent)
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.horizontalGradient(
                        0.0f to Color(0xF0070B14),
                        0.50f to Color(0xB8070B14),
                        1.0f to Color(0x28070B14),
                    ),
                ),
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0.0f to Color.Transparent,
                        0.60f to Color(0x44070B14),
                        1.0f to Color(0xDD070B14),
                    ),
                ),
        )

        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .widthIn(max = if (isTv) 620.dp else 460.dp)
                .padding(horizontal = if (isTv) 28.dp else 18.dp, vertical = if (isTv) 22.dp else 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (logoContent != null) {
                logoContent()
            } else {
                Text(
                    text = model.title,
                    color = Color.White,
                    fontSize = if (isTv) 30.sp else 23.sp,
                    fontWeight = FontWeight.ExtraBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (!model.ratingLabel.isNullOrBlank()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                        modifier = Modifier
                            .background(Color(0x55000000), RoundedCornerShape(999.dp))
                            .border(0.75.dp, Color(0x66FBBF24), RoundedCornerShape(999.dp))
                            .padding(horizontal = 8.dp, vertical = 2.dp),
                    ) {
                        Icon(Icons.Rounded.Star, null, tint = Color(0xFFFBBF24), modifier = Modifier.size(12.dp))
                        Text(model.ratingLabel, color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                }
                listOfNotNull(model.year, model.runtimeLabel, model.subtitle.takeIf { it.isNotBlank() })
                    .forEach { token ->
                        Text(
                            text = token,
                            color = FaserfDarkColors.TextMuted,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                        )
                    }
            }

            if (model.badges.isNotEmpty()) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    model.badges.take(5).forEach { badge ->
                        Text(
                            text = badge.label,
                            color = if (badge.filled) Color(0xFF070B14) else Color.White,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            modifier = Modifier
                                .background(
                                    if (badge.filled) badge.color else badge.color.copy(alpha = 0.22f),
                                    RoundedCornerShape(6.dp),
                                )
                                .border(
                                    0.75.dp,
                                    badge.color.copy(alpha = if (badge.filled) 0.9f else 0.55f),
                                    RoundedCornerShape(6.dp),
                                )
                                .padding(horizontal = 7.dp, vertical = 2.dp),
                        )
                    }
                }
            }

            if (model.overview.isNotBlank()) {
                Text(
                    text = model.overview,
                    color = Color(0xD8E2E8F0),
                    fontSize = if (isTv) 13.5.sp else 12.5.sp,
                    lineHeight = if (isTv) 18.sp else 17.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(top = 4.dp),
            ) {
                Button(
                    onClick = onPrimaryAction,
                    shape = RoundedCornerShape(999.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = accentColor, contentColor = Color(0xFF070B14)),
                    modifier = Modifier.let { if (isTv) it.faserfFocus(RoundedCornerShape(999.dp), accent = Color.White) else it },
                ) {
                    Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                    Text(
                        model.primaryActionLabel,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(start = 4.dp),
                    )
                }
                OutlinedButton(
                    onClick = onSecondaryAction,
                    shape = RoundedCornerShape(999.dp),
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.35f)),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = Color(0x4D0F172A),
                        contentColor = Color.White,
                    ),
                    modifier = Modifier.let { if (isTv) it.faserfFocus(RoundedCornerShape(999.dp), accent = accentColor) else it },
                ) {
                    Icon(Icons.Rounded.Info, contentDescription = null, modifier = Modifier.size(16.dp))
                    Text(
                        model.secondaryActionLabel,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(start = 5.dp),
                    )
                }
                extraActions?.invoke()
            }
        }
    }
}
