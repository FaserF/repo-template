// SPDX-License-Identifier: MIT
package de.faserf.updater.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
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
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.designsystem.dpad.faserfFocus
import de.faserf.updater.ChangelogEntry
import de.faserf.updater.ChangelogSection
import de.faserf.updater.VersionPrecedence

private val TV_CARD_BG = Color(0xFF162033)
private val TV_TEXT_PRIMARY = Color(0xFFF1F5F9)
private val TV_TEXT_SECONDARY = Color(0xFF94A3B8)
private val TV_DIVIDER = Color(0x2E94A3B8)
private const val TV_SECTION_PREVIEW_LIMIT = 6

/**
 * D-pad-friendly TV changelog column backed by a [LazyColumn] where every release header,
 * alert banner, section card, "Show more" control, and stats block is focusable on its own
 * so Up/Down smoothly scrolls long changelogs without focus escaping the column.
 */
@Composable
internal fun ChangelogTvColumn(
    fromVersion: String,
    toVersion: String,
    entries: List<ChangelogEntry>,
    expanded: SnapshotStateMap<String, Boolean>,
    badgeFor: (Int, ChangelogEntry) -> ChangelogBadge?,
    modifier: Modifier = Modifier,
    fallbackSummary: String = "",
    maxEntries: Int = entries.size,
) {
    val listState = rememberLazyListState()
    val canScrollForward by remember { derivedStateOf { listState.canScrollForward } }
    val shown = remember(entries, maxEntries) { entries.take(maxEntries) }
    val showJump = remember(fromVersion, toVersion, shown) {
        shown.isNotEmpty() && VersionPrecedence.isNewer(toVersion, fromVersion)
    }

    Box(modifier = modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .then(
                    if (canScrollForward) {
                        Modifier
                            .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
                            .drawWithContent {
                                drawContent()
                                drawRect(
                                    brush = Brush.verticalGradient(
                                        0f to Color.Black,
                                        0.84f to Color.Black,
                                        1f to Color.Transparent,
                                    ),
                                    blendMode = BlendMode.DstIn,
                                )
                            }
                    } else {
                        Modifier
                    },
                ),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            contentPadding = PaddingValues(top = 2.dp, bottom = 28.dp),
        ) {
        if (shown.isNotEmpty()) {
            if (showJump) {
                item(key = "tv_changelog_jump_summary") {
                    ChangelogUpdateSummaryCard(
                        fromVersion = fromVersion,
                        toVersion = toVersion,
                        entries = shown,
                    )
                }
            }
            shown.forEachIndexed { idx, entry ->
                val isExpanded = expanded[entry.version] ?: (idx == 0)
                val badge = badgeFor(idx, entry)
                item(key = "tv_rel_hdr_${entry.version}_$idx") {
                    TvChangelogReleaseHeader(
                        entry = entry,
                        badge = badge,
                        expanded = isExpanded,
                        onToggle = { expanded[entry.version] = !isExpanded },
                    )
                }
                if (isExpanded) {
                    itemsIndexed(
                        entry.alerts,
                        key = { aIdx, _ -> "tv_rel_alert_${entry.version}_${idx}_$aIdx" },
                    ) { _, alert ->
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .faserfFocus(RoundedCornerShape(14.dp)),
                        ) {
                            ChangelogAlertBanner(alert)
                        }
                    }
                    itemsIndexed(
                        entry.sections,
                        key = { sIdx, sec -> "tv_rel_sec_${entry.version}_${idx}_${sec.kind.name}_$sIdx" },
                    ) { _, section ->
                        TvChangelogSectionCard(section)
                    }
                    if (entry.stats.isNotEmpty()) {
                        item(key = "tv_rel_stats_${entry.version}_$idx") {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .faserfFocus(RoundedCornerShape(14.dp)),
                            ) {
                                ChangelogStatsCard(entry.stats)
                            }
                        }
                    }
                }
            }
        } else if (fallbackSummary.isNotBlank()) {
            item(key = "tv_fallback_heading") {
                Text(
                    stringResource(R.string.update_whats_new_heading),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = TV_TEXT_PRIMARY,
                )
            }
            item(key = "tv_fallback_body") {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = TV_CARD_BG,
                    modifier = Modifier
                        .fillMaxWidth()
                        .faserfFocus(RoundedCornerShape(14.dp)),
                ) {
                    Text(
                        fallbackSummary,
                        style = MaterialTheme.typography.bodySmall,
                        color = TV_TEXT_PRIMARY.copy(alpha = 0.90f),
                        lineHeight = 19.sp,
                        modifier = Modifier.padding(14.dp),
                    )
                }
            }
        }
        }
        if (canScrollForward) {
            Surface(
                shape = CircleShape,
                color = TV_CARD_BG.copy(alpha = 0.90f),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 2.dp),
            ) {
                Icon(
                    Icons.Rounded.ExpandMore,
                    contentDescription = null,
                    tint = TV_TEXT_SECONDARY,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 2.dp).size(16.dp),
                )
            }
        }
    }
}

@Composable
private fun TvChangelogReleaseHeader(
    entry: ChangelogEntry,
    badge: ChangelogBadge?,
    expanded: Boolean,
    onToggle: () -> Unit,
) {
    val nodeColor = when (badge) {
        ChangelogBadge.INSTALLED -> Color(0xFF34D399)
        ChangelogBadge.LATEST -> Color(0xFF38BDF8)
        ChangelogBadge.DOWNLOADED -> Color(0xFF22D3EE)
        ChangelogBadge.PRERELEASE -> Color(0xFFFBBF24)
        null -> TV_TEXT_SECONDARY
    }
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = TV_CARD_BG,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .faserfFocus(RoundedCornerShape(14.dp), accent = nodeColor)
            .clickable(onClick = onToggle),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "v${entry.version.removePrefix("v")}",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = TV_TEXT_PRIMARY,
                    )
                    if (badge != null) {
                        val badgeLabel = when (badge) {
                            ChangelogBadge.LATEST -> stringResource(R.string.update_badge_latest)
                            ChangelogBadge.INSTALLED -> stringResource(R.string.update_badge_installed)
                            ChangelogBadge.DOWNLOADED -> stringResource(R.string.update_badge_downloaded)
                            ChangelogBadge.PRERELEASE -> stringResource(R.string.update_badge_prerelease)
                        }
                        Surface(shape = RoundedCornerShape(999.dp), color = nodeColor.copy(alpha = 0.20f)) {
                            Text(
                                badgeLabel,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                style = MaterialTheme.typography.labelSmall,
                                color = nodeColor,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
                if (entry.totalChanges > 0) {
                    Text(
                        stringResource(R.string.update_change_count, entry.totalChanges),
                        style = MaterialTheme.typography.bodySmall,
                        color = TV_TEXT_SECONDARY,
                    )
                }
            }
            Icon(
                if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                contentDescription = null,
                tint = TV_TEXT_SECONDARY,
            )
        }
    }
}

@Composable
private fun TvChangelogSectionCard(section: ChangelogSection) {
    var showAll by remember { mutableStateOf(false) }
    val visibleItems = if (!showAll && section.items.size > TV_SECTION_PREVIEW_LIMIT) {
        section.items.take(TV_SECTION_PREVIEW_LIMIT)
    } else {
        section.items
    }
    val hiddenCount = (section.items.size - visibleItems.size).coerceAtLeast(0)
    val (icon, tint) = tvSectionVisual(section.kind)

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = TV_CARD_BG,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .faserfFocus(RoundedCornerShape(14.dp), accent = tint),
    ) {
        Column(modifier = Modifier.padding(vertical = 10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    modifier = Modifier.size(26.dp).clip(RoundedCornerShape(8.dp)).background(tint.copy(alpha = 0.20f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(16.dp))
                }
                Text(
                    section.title ?: section.kind.name.lowercase().replaceFirstChar { it.uppercase() },
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = TV_TEXT_PRIMARY,
                )
            }
            visibleItems.forEachIndexed { idx, item ->
                if (idx > 0) HorizontalDivider(color = TV_DIVIDER, modifier = Modifier.padding(horizontal = 12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 7.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (item.isBullet) {
                        Box(modifier = Modifier.padding(top = 7.dp).size(6.dp).clip(CircleShape).background(tint))
                    }
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        if (!item.scope.isNullOrBlank()) {
                            Text(item.scope.orEmpty(), style = MaterialTheme.typography.labelSmall, color = tint, fontWeight = FontWeight.SemiBold)
                        }
                        Text(item.text, style = MaterialTheme.typography.bodySmall, color = TV_TEXT_PRIMARY.copy(alpha = 0.92f))
                    }
                }
            }
            if (hiddenCount > 0) {
                TextButton(
                    onClick = { showAll = true },
                    modifier = Modifier.padding(horizontal = 8.dp).faserfFocus(RoundedCornerShape(10.dp), accent = tint),
                ) {
                    Text(stringResource(R.string.update_show_more_changes, hiddenCount), color = tint)
                }
            }
        }
    }
}

private fun tvSectionVisual(kind: ChangelogSection.Kind): Pair<ImageVector, Color> = when (kind) {
    ChangelogSection.Kind.FEATURES -> Icons.Rounded.AutoAwesome to Color(0xFF34D399)
    ChangelogSection.Kind.FIXES -> Icons.Rounded.BugReport to Color(0xFF38BDF8)
    ChangelogSection.Kind.PERFORMANCE -> Icons.Rounded.Speed to Color(0xFFFBBF24)
    ChangelogSection.Kind.CI_CD -> Icons.Rounded.Sync to Color(0xFF7DD3FC)
    ChangelogSection.Kind.MAINTENANCE -> Icons.Rounded.Construction to Color(0xFF94A3B8)
    ChangelogSection.Kind.IMPROVEMENTS, ChangelogSection.Kind.APP_SUPPORT, ChangelogSection.Kind.OTHER ->
        Icons.Rounded.Build to Color(0xFFA78BFA)
}
