// SPDX-License-Identifier: MIT
package de.faserf.search

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CenterFocusWeak
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.NorthWest
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Pixel-clean section header with optional inline "Show N more" / "Show less" expander. */
@Composable
fun UniversalSearchSectionHeader(
    title: String,
    overflowCount: Int,
    expanded: Boolean,
    german: Boolean,
    onToggleExpand: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    Row(
        modifier = modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            color = scheme.onSurfaceVariant,
            fontSize = 11.5.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (overflowCount > 0) {
            Surface(
                onClick = onToggleExpand,
                shape = RoundedCornerShape(999.dp),
                color = scheme.surfaceContainerHigh.copy(alpha = 0.72f),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = if (expanded) {
                            if (german) "Weniger" else "Less"
                        } else {
                            if (german) "+$overflowCount mehr" else "+$overflowCount more"
                        },
                        color = scheme.primary,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Icon(
                        if (expanded) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown,
                        contentDescription = null,
                        tint = scheme.primary,
                        modifier = Modifier.size(14.dp),
                    )
                }
            }
        }
    }
}

/** Toggle pill allowing users to expand hidden overflow categories beyond the default 4-section cap. */
@Composable
fun UniversalSearchHiddenSectionsBar(
    hiddenCount: Int,
    expanded: Boolean,
    german: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (hiddenCount <= 0) return
    val scheme = MaterialTheme.colorScheme
    Surface(
        onClick = onToggle,
        shape = RoundedCornerShape(14.dp),
        color = scheme.surfaceContainerHigh.copy(alpha = 0.65f),
        modifier = modifier
            .fillMaxWidth()
            .border(0.5.dp, scheme.outlineVariant.copy(alpha = 0.25f), RoundedCornerShape(14.dp)),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            Text(
                text = if (expanded) {
                    if (german) "Weitere Kategorien ausblenden" else "Hide extra categories"
                } else {
                    if (german) "$hiddenCount weitere Kategorien anzeigen" else "Show $hiddenCount more categories"
                },
                color = scheme.primary,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Icon(
                if (expanded) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown,
                contentDescription = null,
                tint = scheme.primary,
                modifier = Modifier.size(16.dp).padding(start = 2.dp),
            )
        }
    }
}

/** Google autocomplete row with trailing arrow-to-fill (`↖`) button mirroring Pixel Launcher. */
@Composable
fun GoogleAutocompleteSuggestionRow(
    suggestion: UniversalSearchItem,
    onExecute: () -> Unit,
    onFillQuery: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(scheme.surfaceContainerHigh.copy(alpha = 0.56f))
            .clickable { onExecute() }
            .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(Icons.Rounded.Search, contentDescription = null, tint = scheme.onSurfaceVariant, modifier = Modifier.size(17.dp))
        Text(
            text = suggestion.title,
            color = scheme.onSurface,
            fontSize = 13.5.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        IconButton(onClick = { onFillQuery(suggestion.title) }, modifier = Modifier.size(34.dp)) {
            Icon(Icons.Rounded.NorthWest, contentDescription = "Fill query", tint = scheme.onSurfaceVariant, modifier = Modifier.size(17.dp))
        }
    }
}

/** Elevated Pixel-style card for Instant Answers (Weather, Live FX, Dictionary, World Clock, Direct URL). */
@Composable
fun InstantAnswerHeroCard(
    item: UniversalSearchItem,
    onSelect: (UniversalSearchItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        onClick = { onSelect(item) },
        shape = RoundedCornerShape(22.dp),
        color = scheme.secondaryContainer.copy(alpha = 0.88f),
        tonalElevation = 2.dp,
        modifier = modifier
            .fillMaxWidth()
            .border(1.dp, scheme.secondary.copy(alpha = 0.30f), RoundedCornerShape(22.dp)),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier.size(40.dp).clip(RoundedCornerShape(13.dp)).background(scheme.secondary.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(UniversalSearchIcons.resolve(item.iconKey, item.kind), null, tint = scheme.onSecondaryContainer, modifier = Modifier.size(21.dp))
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(item.title, color = scheme.onSecondaryContainer, fontSize = 17.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    item.badge?.takeIf { it.isNotBlank() }?.let { badge ->
                        SearchMiniBadge(badge, scheme.secondary.copy(alpha = 0.22f), scheme.onSecondaryContainer)
                    }
                }
                if (item.subtitle.isNotBlank()) {
                    Text(item.subtitle, color = scheme.onSecondaryContainer.copy(alpha = 0.82f), fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            if (item.kind == SearchResultKind.DIRECT_URL) {
                Icon(Icons.Rounded.OpenInNew, null, tint = scheme.onSecondaryContainer, modifier = Modifier.size(18.dp))
            }
        }
    }
}

/** Compact horizontal row of "Search in App" chips (YouTube, Maps, Spotify, Play Store, ...). */
@Composable
fun InAppSearchChipRow(
    items: List<UniversalSearchItem>,
    onSelect: (UniversalSearchItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (items.isEmpty()) return
    val scheme = MaterialTheme.colorScheme
    Row(
        modifier = modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        items.forEach { item ->
            Surface(
                onClick = { onSelect(item) },
                shape = RoundedCornerShape(999.dp),
                color = scheme.surfaceContainerHigh.copy(alpha = 0.82f),
                modifier = Modifier.border(0.5.dp, scheme.outlineVariant.copy(alpha = 0.28f), RoundedCornerShape(999.dp)),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Icon(UniversalSearchIcons.resolve(item.iconKey, item.kind), null, tint = scheme.primary, modifier = Modifier.size(14.dp))
                    Text(item.title, color = scheme.onSurface, fontSize = 11.5.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                }
            }
        }
    }
}

/** Personalized zero-query start panel: quick triggers (Voice, Lens, AI Mode), recent queries, and predicted apps. */
@Composable
fun ZeroQueryStartPanel(
    recentQueries: List<String>,
    german: Boolean,
    onPickRecent: (String) -> Unit,
    onClearRecents: () -> Unit,
    onVoiceSearch: (() -> Unit)? = null,
    onLensSearch: (() -> Unit)? = null,
    onGoogleAiMode: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    predictedAppsContent: (@Composable () -> Unit)? = null,
) {
    val scheme = MaterialTheme.colorScheme
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (onVoiceSearch != null || onLensSearch != null || onGoogleAiMode != null) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (onVoiceSearch != null) {
                    QuickTriggerPill(if (german) "Sprache" else "Voice", { Icon(Icons.Rounded.Mic, null, tint = scheme.primary, modifier = Modifier.size(15.dp)) }, onVoiceSearch, Modifier.weight(1f))
                }
                if (onLensSearch != null) {
                    QuickTriggerPill("Lens", { Icon(Icons.Rounded.CenterFocusWeak, null, tint = scheme.primary, modifier = Modifier.size(15.dp)) }, onLensSearch, Modifier.weight(1f))
                }
                if (onGoogleAiMode != null) {
                    QuickTriggerPill(if (german) "KI-Modus" else "AI Mode", { Icon(Icons.Rounded.AutoAwesome, null, tint = scheme.primary, modifier = Modifier.size(15.dp)) }, onGoogleAiMode, Modifier.weight(1f))
                }
            }
        }
        predictedAppsContent?.invoke()
        if (recentQueries.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(if (german) "Zuletzt gesucht" else "Recent searches", color = scheme.onSurfaceVariant, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    IconButton(onClick = onClearRecents, modifier = Modifier.size(28.dp)) {
                        Icon(Icons.Rounded.DeleteOutline, contentDescription = "Clear", tint = scheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
                    }
                }
                Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    recentQueries.forEach { q ->
                        Surface(
                            onClick = { onPickRecent(q) },
                            shape = RoundedCornerShape(999.dp),
                            color = scheme.surfaceContainerHigh.copy(alpha = 0.78f),
                        ) {
                            Row(modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                Icon(Icons.Rounded.History, null, tint = scheme.onSurfaceVariant, modifier = Modifier.size(13.5.dp))
                                Text(q, color = scheme.onSurface, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun QuickTriggerPill(
    label: String,
    icon: @Composable () -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        color = scheme.surfaceContainerHigh.copy(alpha = 0.80f),
        modifier = modifier.border(0.5.dp, scheme.outlineVariant.copy(alpha = 0.25f), RoundedCornerShape(14.dp)),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
        ) {
            icon()
            Text(label, color = scheme.onSurface, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1)
        }
    }
}
