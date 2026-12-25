// SPDX-License-Identifier: MIT
package de.faserf.hermes.apps

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.faserf.designsystem.dpad.faserfFocus
import de.faserf.designsystem.glass.FaserfGlassTier
import de.faserf.designsystem.glass.GlassSurface
import de.faserf.designsystem.glass.SkeletonEntityGrid
import de.faserf.designsystem.glass.SkeletonListRows
import de.faserf.designsystem.shell.FaserfSubtleStatusBanner
import de.faserf.designsystem.shell.FaserfVirtualAppShell
import de.faserf.designsystem.tokens.FaserfDarkColors

/**
 * Shared Phone M3 Expressive + Android TV 10-ft adaptive scaffold delegating directly
 * to the centralized [FaserfVirtualAppShell] so all 12 Hermes domain apps match Core apps.
 */
@Composable
fun VirtualAppScaffold(
    title: String,
    subtitle: String,
    env: HermesVirtualAppEnv,
    modifier: Modifier = Modifier,
    accentColor: Color = Color(0xFF60A5FA),
    isRefreshing: Boolean = false,
    onRefresh: (() -> Unit)? = null,
    headerAction: (@Composable () -> Unit)? = null,
    bottomBarSlot: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    FaserfVirtualAppShell(
        title = title,
        subtitle = subtitle,
        accentColor = accentColor,
        isTv = env.isTv,
        onBack = env.onBack,
        modifier = modifier,
        isSyncing = isRefreshing,
        applySafeInsets = false,
        actions = {
            if (env.pendingOutboxCount > 0) {
                StatusBadge("${env.pendingOutboxCount}", FaserfDarkColors.Warn)
            }
            headerAction?.invoke()
            if (onRefresh != null) {
                IconButton(onClick = onRefresh, modifier = Modifier.faserfFocus(RoundedCornerShape(999.dp))) {
                    Icon(Icons.Filled.Refresh, contentDescription = "Refresh", tint = MaterialTheme.colorScheme.onSurface)
                }
            }
        },
        aboveBottomBarSlot = bottomBarSlot,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = if (env.isTv) 28.dp else 16.dp, vertical = 6.dp),
            content = content,
        )
    }
}

/** Shared cold-load skeleton body adapted to TV grid vs. Phone list layout. */
@Composable
fun VirtualAppSkeletonBody(
    isTv: Boolean,
    modifier: Modifier = Modifier,
    rows: Int = 5,
) {
    if (isTv) {
        SkeletonEntityGrid(modifier = modifier, columns = 3, count = 6, tileHeight = 112.dp)
    } else {
        SkeletonListRows(modifier = modifier, count = rows)
    }
}

@Composable
fun AdaptiveCard(
    modifier: Modifier = Modifier,
    glassTier: FaserfGlassTier = FaserfGlassTier.TV_TONAL_GLASS,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(20.dp)
    val interactive = if (onClick != null) Modifier.faserfFocus(shape).clickable(onClick = onClick) else Modifier
    GlassSurface(
        modifier = modifier.fillMaxWidth().then(interactive),
        tier = glassTier,
        shape = shape,
        fill = MaterialTheme.colorScheme.surfaceContainer,
        borderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.28f),
    ) {
        Column(modifier = Modifier.padding(14.dp), content = content)
    }
}

@Composable
fun StatusBadge(label: String, color: Color, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        color = color.copy(alpha = 0.16f),
        shape = RoundedCornerShape(999.dp),
    ) {
        Text(
            text = label,
            color = color,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
            maxLines = 1,
        )
    }
}

@Composable
fun MetricGaugeBar(label: String, percent: Int, detail: String, color: Color, modifier: Modifier = Modifier) {
    val clamped = percent.coerceIn(0, 100)
    Column(modifier = modifier.fillMaxWidth()) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            Text("$clamped%", color = color, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(6.dp))
        LinearProgressIndicator(
            progress = { clamped / 100f },
            modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(999.dp)),
            color = color,
            trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
        )
        if (detail.isNotBlank()) {
            Spacer(Modifier.height(4.dp))
            Text(detail, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
fun OfflineBanner(message: String, modifier: Modifier = Modifier) {
    FaserfSubtleStatusBanner(
        icon = Icons.Filled.CloudOff,
        text = message,
        accentColor = Color(0xFFFBBF24),
        modifier = modifier,
    )
}

@Composable
fun CapabilityLockedBanner(capability: String, onRetry: () -> Unit, modifier: Modifier = Modifier) {
    AdaptiveCard(modifier = modifier) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(Icons.Filled.Lock, contentDescription = "Locked", tint = FaserfDarkColors.Warn, modifier = Modifier.size(24.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text("Capability required: $capability", color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.SemiBold)
                Text("Enable the '$capability' integration in your Hermes Hub to unlock live actions.", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            }
            Button(onClick = onRetry, modifier = Modifier.faserfFocus(RoundedCornerShape(999.dp))) { Text(stringResource(R.string.hva_recheck)) }
        }
    }
}

@Composable
fun AdaptiveChipRow(options: List<String>, selected: String, onSelect: (String) -> Unit, modifier: Modifier = Modifier) {
    LazyRow(modifier = modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(options) { item ->
            FilterChip(
                selected = selected.equals(item, ignoreCase = true),
                onClick = { onSelect(item) },
                label = { Text(item) },
                modifier = Modifier.faserfFocus(RoundedCornerShape(12.dp)),
            )
        }
    }
}

@Composable
fun EmptyStateCard(title: String, detail: String, modifier: Modifier = Modifier) {
    AdaptiveCard(modifier = modifier) {
        Box(modifier = Modifier.fillMaxWidth().padding(vertical = 18.dp), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(title, color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text(detail, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

/** Lightweight markdown/code-fence renderer for chat messages & reader mode. */
@Composable
fun SimpleMarkdownTextBlock(text: String, textColor: Color = MaterialTheme.colorScheme.onSurface, modifier: Modifier = Modifier) {
    val segments = text.split("```")
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        segments.forEachIndexed { idx, part ->
            val trimmed = part.trim()
            if (trimmed.isEmpty()) return@forEachIndexed
            if (idx % 2 == 1) {
                val lines = trimmed.lines()
                val codeBody = if (lines.size > 1 && lines.first().all { it.isLetterOrDigit() || it == '_' || it == '-' }) {
                    lines.drop(1).joinToString("\n")
                } else {
                    trimmed
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                        .padding(10.dp),
                ) {
                    Text(codeBody, color = MaterialTheme.colorScheme.primary, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                }
            } else {
                Text(trimmed, color = textColor, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

fun healthColor(status: String): Color = when (status.lowercase()) {
    "ok", "healthy", "running", "online", "passed", "published", "available" -> FaserfDarkColors.Ok
    "warn", "degraded", "pending", "queued", "requested", "draft", "busy" -> FaserfDarkColors.Warn
    "error", "down", "offline", "failed", "rejected" -> FaserfDarkColors.Err
    else -> FaserfDarkColors.Info
}
