// SPDX-License-Identifier: MIT
package de.faserf.designsystem.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Responsive QR / SSO authentication card shared across Phone portrait, tablet, and TV landscape.
 * Stacks vertically below `600.dp` so badges and pairing codes never wrap mid-token.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AdaptiveQrAuthCard(
    badgeLabel: String,
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier,
    pairingCode: String? = null,
    accent: Color = MaterialTheme.colorScheme.primary,
    qrSizeCompact: Dp = 204.dp,
    qrSizeWide: Dp = 236.dp,
    qrContent: @Composable (Dp) -> Unit,
    statusContent: @Composable () -> Unit = {},
    actionsContent: @Composable () -> Unit = {},
) {
    val cs = MaterialTheme.colorScheme
    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        val isWide = maxWidth >= 600.dp
        val cardShape = RoundedCornerShape(if (isWide) 28.dp else 26.dp)
        Surface(
            modifier = Modifier
                .then(
                    if (isWide) Modifier.widthIn(max = 800.dp).fillMaxWidth()
                    else Modifier.fillMaxWidth(),
                ),
            shape = cardShape,
            color = cs.surfaceContainerHigh.copy(alpha = 0.96f),
            border = BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.35f)),
            tonalElevation = 8.dp,
        ) {
            if (isWide) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 36.dp, vertical = 32.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(36.dp),
                ) {
                    QrWhiteFrame(size = qrSizeWide, content = qrContent)
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        AuthBadgePill(badgeLabel = badgeLabel, accent = accent)
                        Text(
                            text = title,
                            style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
                            color = cs.onSurface,
                        )
                        if (subtitle.isNotBlank()) {
                            Text(
                                text = subtitle,
                                style = MaterialTheme.typography.bodyMedium,
                                color = cs.onSurfaceVariant,
                            )
                        }
                        if (!pairingCode.isNullOrBlank()) {
                            PairingCodeChip(code = pairingCode, accent = accent, isWide = true)
                        }
                        statusContent()
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            actionsContent()
                        }
                    }
                }
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 20.dp, vertical = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    AuthBadgePill(badgeLabel = badgeLabel, accent = accent)
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                        color = cs.onSurface,
                        textAlign = TextAlign.Center,
                    )
                    if (subtitle.isNotBlank()) {
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                    }
                    QrWhiteFrame(size = qrSizeCompact, content = qrContent)
                    if (!pairingCode.isNullOrBlank()) {
                        PairingCodeChip(code = pairingCode, accent = accent, isWide = false)
                    }
                    statusContent()
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        actionsContent()
                    }
                }
            }
        }
    }
}

@Composable
private fun QrWhiteFrame(size: Dp, content: @Composable (Dp) -> Unit) {
    Box(
        modifier = Modifier
            .size(size + 24.dp)
            .clip(RoundedCornerShape(24.dp))
            .background(Color.White)
            .padding(12.dp),
        contentAlignment = Alignment.Center,
    ) {
        content(size)
    }
}

@Composable
private fun AuthBadgePill(badgeLabel: String, accent: Color) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(accent.copy(alpha = 0.14f))
            .padding(horizontal = 12.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Box(
            modifier = Modifier
                .size(7.dp)
                .clip(CircleShape)
                .background(accent),
        )
        Text(
            text = badgeLabel,
            style = MaterialTheme.typography.labelSmall.copy(
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.8.sp,
            ),
            color = accent,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun PairingCodeChip(code: String, accent: Color, isWide: Boolean) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = accent.copy(alpha = 0.14f),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.35f)),
    ) {
        Text(
            text = code,
            style = MaterialTheme.typography.titleLarge.copy(
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.ExtraBold,
                fontSize = if (isWide) 24.sp else 22.sp,
                letterSpacing = if (isWide) 4.sp else 3.sp,
            ),
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
        )
    }
}
