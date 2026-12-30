// SPDX-License-Identifier: MIT
package de.faserf.updater.ui

import android.text.format.DateUtils
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.Construction
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import de.faserf.designsystem.dpad.faserfFocus
import de.faserf.designsystem.glass.FaserfGlass
import de.faserf.designsystem.glass.GlassSurface
import de.faserf.designsystem.glass.FaserfSkeleton
import de.faserf.designsystem.motion.FaserfTransitions
import de.faserf.designsystem.motion.ListRowFold
import de.faserf.updater.ChangelogEntry
import de.faserf.updater.ChangelogItem
import de.faserf.updater.ChangelogSection
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.temporal.ChronoUnit

enum class ChangelogBadge { INSTALLED, DOWNLOADED, PRERELEASE, LATEST }

private const val SECTION_PREVIEW_LIMIT = 6
private const val SECTION_PREVIEW_SIZE = 5
private const val RELATIVE_DATE_DAYS = 6
private val INLINE_FMT_RE = Regex("""`([^`]+)`|\*\*(.+?)\*\*|\[([^]]+)]\(([^)\s]+)\)""")

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ChangelogUpdateSummaryCard(
    fromVersion: String,
    toVersion: String,
    entries: List<ChangelogEntry>,
    modifier: Modifier = Modifier,
) {
    val features = entries.sumOf { it.countOf(ChangelogSection.Kind.FEATURES) }
    val fixes = entries.sumOf { it.countOf(ChangelogSection.Kind.FIXES) }
    val perf = entries.sumOf { it.countOf(ChangelogSection.Kind.PERFORMANCE) }
    val total = entries.sumOf { it.totalChanges }

    GlassSurface(modifier = modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp)) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(18.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                VersionPill("v${fromVersion.removePrefix("v")}", MaterialTheme.colorScheme.surfaceContainerHighest, MaterialTheme.colorScheme.onSurfaceVariant)
                Icon(Icons.AutoMirrored.Rounded.ArrowForward, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                VersionPill("v${toVersion.removePrefix("v")}", MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.onPrimaryContainer)
            }
            Text(
                text = if (entries.size == 1) stringResource(R.string.update_summary_one_release, total)
                else stringResource(R.string.update_summary_multi_releases, entries.size, total),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (features > 0 || fixes > 0 || perf > 0) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (features > 0) SummaryTallyPill(Icons.Rounded.AutoAwesome, stringResource(R.string.update_tally_features, features), Color(0xFF60A5FA))
                    if (fixes > 0) SummaryTallyPill(Icons.Rounded.BugReport, stringResource(R.string.update_tally_fixes, fixes), Color(0xFF34D399))
                    if (perf > 0) SummaryTallyPill(Icons.Rounded.Speed, stringResource(R.string.update_tally_perf, perf), Color(0xFFFBBF24))
                }
            }
        }
    }
}

@Composable
private fun VersionPill(label: String, bg: Color, fg: Color) {
    Surface(shape = RoundedCornerShape(999.dp), color = bg) {
        Text(label, modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = fg)
    }
}

@Composable
private fun SummaryTallyPill(icon: ImageVector, label: String, accent: Color) {
    Surface(shape = RoundedCornerShape(999.dp), color = accent.copy(alpha = 0.16f)) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(14.dp))
            Text(label, style = MaterialTheme.typography.labelMedium, color = accent, fontWeight = FontWeight.Medium)
        }
    }
}

@Composable
fun ChangelogReleaseRow(
    entry: ChangelogEntry,
    badge: ChangelogBadge?,
    isFirst: Boolean,
    isLast: Boolean,
    expanded: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val railColor = MaterialTheme.colorScheme.outlineVariant
    val accent = MaterialTheme.colorScheme.primary
    val nodeColor = when (badge) {
        ChangelogBadge.LATEST -> accent
        ChangelogBadge.INSTALLED, ChangelogBadge.DOWNLOADED -> Color(0xFF34D399)
        ChangelogBadge.PRERELEASE -> Color(0xFFFBBF24)
        null -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
    }
    val dateLabel = remember(entry.date) { formatRelativeDate(entry.date) }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .drawBehind {
                val cx = 10.dp.toPx()
                val cy = 18.dp.toPx()
                val halo = 10.dp.toPx()
                val r = 6.dp.toPx()
                val strokeW = 2.dp.toPx()
                val gap = 3.dp.toPx()
                if (!isFirst) drawLine(railColor, Offset(cx, 0f), Offset(cx, (cy - r - gap).coerceAtLeast(0f)), strokeWidth = strokeW)
                if (!isLast) drawLine(railColor, Offset(cx, cy + r + gap), Offset(cx, size.height), strokeWidth = strokeW)
                when (badge) {
                    ChangelogBadge.LATEST -> {
                        drawCircle(nodeColor.copy(alpha = 0.22f), halo, Offset(cx, cy))
                        drawCircle(nodeColor, r, Offset(cx, cy))
                    }
                    ChangelogBadge.INSTALLED, ChangelogBadge.DOWNLOADED -> {
                        drawCircle(nodeColor, r, Offset(cx, cy), style = Stroke(width = 2.2.dp.toPx()))
                    }
                    ChangelogBadge.PRERELEASE -> {
                        drawCircle(
                            nodeColor,
                            r,
                            Offset(cx, cy),
                            style = Stroke(width = 2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 5f))),
                        )
                    }
                    null -> drawCircle(nodeColor, 4.5.dp.toPx(), Offset(cx, cy))
                }
            }
            .padding(start = 30.dp, bottom = 16.dp),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .faserfFocus(RoundedCornerShape(12.dp), accent = accent)
                    .clickable(onClick = onToggle)
                    .padding(vertical = 4.dp, horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("v${entry.version.removePrefix("v")}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
                        if (badge != null) {
                            val badgeLabel = when (badge) {
                                ChangelogBadge.LATEST -> stringResource(R.string.update_badge_latest)
                                ChangelogBadge.INSTALLED -> stringResource(R.string.update_badge_installed)
                                ChangelogBadge.DOWNLOADED -> stringResource(R.string.update_badge_downloaded)
                                ChangelogBadge.PRERELEASE -> stringResource(R.string.update_badge_prerelease)
                            }
                            Surface(shape = RoundedCornerShape(999.dp), color = nodeColor.copy(alpha = 0.16f)) {
                                Text(badgeLabel, modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp), style = MaterialTheme.typography.labelSmall, color = nodeColor, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                    val subtitle = listOfNotNull(dateLabel, if (entry.totalChanges > 0) stringResource(R.string.update_change_count, entry.totalChanges) else null).joinToString(" · ")
                    if (subtitle.isNotBlank()) {
                        Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Icon(if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            ListRowFold(visible = expanded) {
                Column(modifier = Modifier.fillMaxWidth().padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    entry.alerts.forEach { alert -> ChangelogAlertBanner(alert) }
                    entry.sections.forEach { section -> ChangelogSectionCard(section) }
                    if (entry.stats.isNotEmpty()) ChangelogStatsCard(entry.stats)
                }
            }
        }
    }
}

@Composable
private fun ChangelogSectionCard(section: ChangelogSection) {
    var showAll by remember { mutableStateOf(false) }
    val visibleItems = if (!showAll && section.items.size > SECTION_PREVIEW_LIMIT) section.items.take(SECTION_PREVIEW_SIZE) else section.items
    val hiddenCount = (section.items.size - visibleItems.size).coerceAtLeast(0)
    val (icon, tint) = sectionVisual(section.kind)

    Surface(
        shape = RoundedCornerShape(FaserfGlass.RadiusMd),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth().animateContentSize(FaserfTransitions.listSpring()),
    ) {
        Column(modifier = Modifier.padding(vertical = 8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(modifier = Modifier.size(26.dp).clip(RoundedCornerShape(8.dp)).background(tint.copy(alpha = 0.16f)), contentAlignment = Alignment.Center) {
                    Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(16.dp))
                }
                Text(section.title ?: section.kind.name.lowercase().replaceFirstChar { it.uppercase() }, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
            }
            visibleItems.forEachIndexed { idx, item ->
                if (idx > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f), modifier = Modifier.padding(horizontal = 12.dp))
                ChangelogItemRow(item, tint)
            }
            if (hiddenCount > 0) {
                TextButton(
                    onClick = { showAll = true },
                    modifier = Modifier.padding(horizontal = 8.dp).faserfFocus(RoundedCornerShape(10.dp), accent = tint),
                ) {
                    Text(stringResource(R.string.update_show_more_changes, hiddenCount))
                }
            }
        }
    }
}

@Composable
private fun ChangelogItemRow(item: ChangelogItem, dotColor: Color) {
    Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        if (item.isBullet) Box(modifier = Modifier.padding(top = 7.dp).size(6.dp).clip(CircleShape).background(dotColor))
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            if (!item.scope.isNullOrBlank()) {
                Text(item.scope.orEmpty(), style = MaterialTheme.typography.labelSmall, color = dotColor, fontWeight = FontWeight.SemiBold)
            }
            InlineFormattedText(item.text)
        }
    }
}

@Composable
private fun InlineFormattedText(raw: String) {
    val codeBg = MaterialTheme.colorScheme.surfaceContainerHighest
    val linkColor = MaterialTheme.colorScheme.primary
    var layoutResult by remember { mutableStateOf<TextLayoutResult?>(null) }
    val (annotated, codeRanges) = remember(raw, linkColor) { buildInlineAnnotated(raw, linkColor) }

    Text(
        text = annotated,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurface,
        onTextLayout = { layoutResult = it },
        modifier = Modifier.drawBehind {
            val lr = layoutResult ?: return@drawBehind
            val radius = CornerRadius(5.dp.toPx())
            codeRanges.forEach { range ->
                val startLine = lr.getLineForOffset(range.first)
                val endLine = lr.getLineForOffset((range.last).coerceAtLeast(range.first))
                for (line in startLine..endLine) {
                    val segStart = if (line == startLine) range.first else lr.getLineStart(line)
                    val segEnd = if (line == endLine) range.last else lr.getLineEnd(line, visibleEnd = true)
                    val left = lr.getHorizontalPosition(segStart, usePrimaryDirection = true)
                    val right = lr.getHorizontalPosition(segEnd, usePrimaryDirection = true)
                    val top = lr.getLineTop(line) + 1.dp.toPx()
                    val bottom = lr.getLineBottom(line) - 1.dp.toPx()
                    if (right > left) {
                        drawRoundRect(codeBg, Offset(left - 2f, top), Size((right - left) + 4f, (bottom - top).coerceAtLeast(1f)), radius)
                    }
                }
            }
        },
    )
}

private fun buildInlineAnnotated(raw: String, linkColor: Color): Pair<AnnotatedString, List<IntRange>> {
    val codeRanges = mutableListOf<IntRange>()
    val text = buildAnnotatedString {
        var cursor = 0
        for (match in INLINE_FMT_RE.findAll(raw)) {
            append(raw.substring(cursor, match.range.first))
            when {
                match.groupValues[1].isNotEmpty() -> {
                    val start = length
                    pushStyle(SpanStyle(fontFamily = FontFamily.Monospace, fontSize = 0.9.em))
                    append(match.groupValues[1])
                    pop()
                    codeRanges.add(start until length)
                }
                match.groupValues[2].isNotEmpty() -> {
                    pushStyle(SpanStyle(fontWeight = FontWeight.SemiBold))
                    append(match.groupValues[2])
                    pop()
                }
                match.groupValues[3].isNotEmpty() -> {
                    pushStyle(SpanStyle(color = linkColor, fontWeight = FontWeight.Medium))
                    append(match.groupValues[3])
                    pop()
                }
            }
            cursor = match.range.last + 1
        }
        if (cursor < raw.length) append(raw.substring(cursor))
    }
    return text to codeRanges
}

@Composable
fun ChangelogTimelineSkeleton(modifier: Modifier = Modifier) {
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        FaserfSkeleton(modifier = Modifier.fillMaxWidth().height(104.dp), shape = RoundedCornerShape(24.dp))
        repeat(3) {
            Row(modifier = Modifier.fillMaxWidth().padding(start = 30.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                    FaserfSkeleton(modifier = Modifier.width(120.dp).height(18.dp), shape = RoundedCornerShape(6.dp))
                    FaserfSkeleton(modifier = Modifier.fillMaxWidth(0.75f).height(14.dp), shape = RoundedCornerShape(6.dp))
                }
            }
        }
    }
}

private fun sectionVisual(kind: ChangelogSection.Kind): Pair<ImageVector, Color> = when (kind) {
    ChangelogSection.Kind.FEATURES -> Icons.Rounded.AutoAwesome to Color(0xFF60A5FA)
    ChangelogSection.Kind.FIXES -> Icons.Rounded.BugReport to Color(0xFF34D399)
    ChangelogSection.Kind.PERFORMANCE -> Icons.Rounded.Speed to Color(0xFFFBBF24)
    ChangelogSection.Kind.CI_CD -> Icons.Rounded.Sync to Color(0xFF38BDF8)
    ChangelogSection.Kind.MAINTENANCE -> Icons.Rounded.Construction to Color(0xFF94A3B8)
    ChangelogSection.Kind.IMPROVEMENTS, ChangelogSection.Kind.APP_SUPPORT, ChangelogSection.Kind.OTHER ->
        Icons.Rounded.Build to Color(0xFFA78BFA)
}

private fun formatRelativeDate(dateStr: String?): String? {
    if (dateStr.isNullOrBlank()) return null
    return runCatching {
        val date = LocalDate.parse(dateStr.take(10))
        val today = LocalDate.now()
        val days = ChronoUnit.DAYS.between(date, today)
        if (days in 0..RELATIVE_DATE_DAYS) {
            val epochMs = date.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
            DateUtils.getRelativeTimeSpanString(epochMs, System.currentTimeMillis(), DateUtils.DAY_IN_MILLIS).toString()
        } else {
            date.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM))
        }
    }.getOrNull()
}
