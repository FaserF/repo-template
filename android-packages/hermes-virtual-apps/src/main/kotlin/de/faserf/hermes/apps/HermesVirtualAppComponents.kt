// SPDX-License-Identifier: MIT
package de.faserf.hermes.apps

import de.faserf.hermes.apps.R
import androidx.compose.ui.res.stringResource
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import de.faserf.designsystem.dpad.faserfFocus
import de.faserf.designsystem.glass.FaserfGlassTier
import de.faserf.designsystem.glass.GlassSurface
import de.faserf.designsystem.glass.SkeletonEntityGrid
import de.faserf.designsystem.glass.SkeletonListRows
import de.faserf.designsystem.glass.SkeletonSyncBadge
import de.faserf.designsystem.tokens.FaserfDarkColors
import de.faserf.designsystem.tokens.FaserfTvTokens

/** Shared Phone M3 Expressive + Android TV 10-ft adaptive scaffold. */
@Composable
fun VirtualAppScaffold(
    title: String,
    subtitle: String,
    env: HermesVirtualAppEnv,
    modifier: Modifier = Modifier,
    isRefreshing: Boolean = false,
    onRefresh: (() -> Unit)? = null,
    headerAction: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val startPad = if (env.isTv) FaserfTvTokens.ShelfStartDp.dp else 16.dp
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(FaserfDarkColors.Bg)
            .padding(horizontal = startPad, vertical = if (env.isTv) 20.dp else 12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            IconButton(onClick = env.onBack, modifier = Modifier.faserfFocus(RoundedCornerShape(12.dp))) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = FaserfDarkColors.Text)
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = if (env.isTv) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.titleLarge, color = FaserfDarkColors.Text, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = FaserfDarkColors.TextMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            SkeletonSyncBadge(syncing = isRefreshing)
            if (env.pendingOutboxCount > 0) {
                StatusBadge("${env.pendingOutboxCount} queued", FaserfDarkColors.Warn)
            }
            headerAction?.invoke()
            if (onRefresh != null) {
                IconButton(onClick = onRefresh, modifier = Modifier.faserfFocus(RoundedCornerShape(12.dp))) {
                    Icon(Icons.Filled.Refresh, contentDescription = "Refresh", tint = FaserfDarkColors.Text)
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        content()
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
    val shape = RoundedCornerShape(18.dp)
    val interactive = if (onClick != null) Modifier.faserfFocus(shape).clickable(onClick = onClick) else Modifier
    GlassSurface(
        modifier = modifier.fillMaxWidth().then(interactive),
        tier = glassTier,
        shape = shape,
        fill = FaserfDarkColors.Surface,
        borderColor = FaserfDarkColors.Border,
    ) {
        Column(modifier = Modifier.padding(14.dp), content = content)
    }
}

@Composable
fun StatusBadge(label: String, color: Color, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        color = color.copy(alpha = 0.18f),
        shape = RoundedCornerShape(999.dp),
    ) {
        Text(
            text = label,
            color = color,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            maxLines = 1,
        )
    }
}

@Composable
fun MetricGaugeBar(label: String, percent: Int, detail: String, color: Color, modifier: Modifier = Modifier) {
    val clamped = percent.coerceIn(0, 100)
    Column(modifier = modifier.fillMaxWidth()) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, color = FaserfDarkColors.Text, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            Text("$clamped%", color = color, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(6.dp))
        LinearProgressIndicator(
            progress = { clamped / 100f },
            modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(999.dp)),
            color = color,
            trackColor = FaserfDarkColors.Surface3,
        )
        if (detail.isNotBlank()) {
            Spacer(Modifier.height(4.dp))
            Text(detail, color = FaserfDarkColors.TextMuted, style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
fun OfflineBanner(message: String, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(FaserfDarkColors.WarnSoft).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.CloudOff, contentDescription = "Offline", tint = FaserfDarkColors.Warn, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(message, color = FaserfDarkColors.Warn, style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
fun CapabilityLockedBanner(capability: String, onRetry: () -> Unit, modifier: Modifier = Modifier) {
    AdaptiveCard(modifier = modifier) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(Icons.Filled.Lock, contentDescription = "Locked", tint = FaserfDarkColors.Warn, modifier = Modifier.size(24.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text("Capability required: $capability", color = FaserfDarkColors.Text, fontWeight = FontWeight.SemiBold)
                Text("Enable the '$capability' integration in your Hermes Hub to unlock live actions.", color = FaserfDarkColors.TextMuted, style = MaterialTheme.typography.bodySmall)
            }
            Button(onClick = onRetry, modifier = Modifier.faserfFocus(RoundedCornerShape(12.dp))) { Text(stringResource(R.string.hva_recheck)) }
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
        Box(modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(title, color = FaserfDarkColors.Text, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(4.dp))
                Text(detail, color = FaserfDarkColors.TextMuted, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

/** Lightweight markdown/code-fence renderer for chat messages & reader mode. */
@Composable
fun SimpleMarkdownTextBlock(text: String, textColor: Color = FaserfDarkColors.Text, modifier: Modifier = Modifier) {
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
                Box(modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(FaserfDarkColors.Surface3).padding(10.dp)) {
                    Text(codeBody, color = FaserfDarkColors.Info, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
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
