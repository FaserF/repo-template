// SPDX-License-Identifier: MIT
package de.faserf.search

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.snap
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.designsystem.motion.FaserfMotion
import de.faserf.ecosystem.platform.PixelHapticsEngine

/** Horizontal filter chip rail allowing one-tap narrowing or showing the active `/command` scope. */
@Composable
fun SearchScopeChipRail(
    activeScope: SearchScope,
    german: Boolean,
    onSelectScope: (SearchScope) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val view = LocalView.current
    val chips = listOf(
        SearchScope.ALL,
        SearchScope.APPS,
        SearchScope.SMART_HOME,
        SearchScope.MEDIA,
        SearchScope.MUSIC,
        SearchScope.SCRUM,
        SearchScope.HERMES,
        SearchScope.INTEGRATIONS,
        SearchScope.SETTINGS,
        SearchScope.FINANCE,
        SearchScope.PAPERLESS,
        SearchScope.FILES,
        SearchScope.STORE,
        SearchScope.SYSTEM,
        SearchScope.AI,
    )
    Row(
        modifier = modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        chips.forEach { scope ->
            val selected = scope == activeScope
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = if (selected) scheme.primary else scheme.surfaceContainerHigh.copy(alpha = 0.72f),
                modifier = Modifier
                    .border(
                        width = 0.5.dp,
                        color = if (selected) scheme.primary else scheme.outlineVariant.copy(alpha = 0.28f),
                        shape = RoundedCornerShape(999.dp),
                    )
                    .clickable {
                        runCatching { PixelHapticsEngine.elasticTick(view.context, view) }
                        onSelectScope(if (selected && scope != SearchScope.ALL) SearchScope.ALL else scope)
                    },
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    if (scope != SearchScope.ALL) {
                        Icon(
                            UniversalSearchIcons.resolve(scope.iconKey),
                            contentDescription = null,
                            tint = if (selected) scheme.onPrimary else scheme.primary,
                            modifier = Modifier.size(13.5.dp),
                        )
                    }
                    Text(
                        text = scope.label(german),
                        color = if (selected) scheme.onPrimary else scheme.onSurface,
                        fontSize = 11.5.sp,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

/** Interactive `/` sub-command palette displayed whenever the user starts typing `/`. */
@Composable
fun SearchCommandPaletteCard(
    hints: List<SearchCommandHint>,
    german: Boolean,
    onPickCommand: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(scheme.surfaceContainerHigh.copy(alpha = 0.85f))
            .border(0.5.dp, scheme.outlineVariant.copy(alpha = 0.28f), RoundedCornerShape(20.dp))
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = if (german) "Befehle & Scopes" else "Commands & Scopes",
            color = scheme.onSurfaceVariant,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
        )
        hints.forEach { hint ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .clickable { onPickCommand("${hint.command} ") }
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(scheme.primaryContainer).padding(horizontal = 8.dp, vertical = 3.dp),
                ) {
                    Text(hint.command, color = scheme.onPrimaryContainer, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
                Text(hint.description(german), color = scheme.onSurface, fontSize = 13.sp, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Icon(UniversalSearchIcons.resolve(hint.scope.iconKey), null, tint = scheme.primary, modifier = Modifier.size(16.dp))
            }
        }
    }
}

/** Inline AI quick-answer card (shown on explicit `/ai` or `?` queries). */
@Composable
fun SearchInlineAiCard(
    answer: String?,
    isLoading: Boolean,
    german: Boolean,
    onContinueGemini: () -> Unit,
    onContinueHermes: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    if (!isLoading && answer.isNullOrBlank()) return
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(scheme.tertiaryContainer.copy(alpha = 0.72f))
            .border(1.dp, scheme.tertiary.copy(alpha = 0.28f), RoundedCornerShape(20.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Rounded.AutoAwesome, null, tint = scheme.onTertiaryContainer, modifier = Modifier.size(17.dp))
            Text(
                text = if (german) "KI-Direktantwort" else "AI Quick Answer",
                color = scheme.onTertiaryContainer,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f),
            )
            if (isLoading) {
                CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp, color = scheme.onTertiaryContainer)
            }
        }
        if (!answer.isNullOrBlank()) {
            Text(answer, color = scheme.onTertiaryContainer, fontSize = 13.sp, lineHeight = 18.sp)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Surface(
                onClick = onContinueGemini,
                shape = RoundedCornerShape(999.dp),
                color = scheme.tertiary.copy(alpha = 0.18f),
            ) {
                Text(
                    text = if (german) "In Gemini öffnen" else "Open in Gemini",
                    color = scheme.onTertiaryContainer,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                )
            }
            if (onContinueHermes != null) {
                Surface(
                    onClick = onContinueHermes,
                    shape = RoundedCornerShape(999.dp),
                    color = scheme.surfaceContainerHigh.copy(alpha = 0.65f),
                ) {
                    Text(
                        text = "Hermes",
                        color = scheme.onSurface,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                    )
                }
            }
        }
    }
}

/** Single sleek unified action bar above the search bar: Google AI · Ask Gemini (long-press Live) · Web. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SearchSmartAiActionBar(
    visible: Boolean,
    german: Boolean,
    reducedMotion: Boolean,
    onAskGoogleAi: () -> Unit,
    onAskGemini: () -> Unit,
    onGeminiLive: () -> Unit,
    onWebSearch: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val view = LocalView.current
    AnimatedVisibility(
        visible = visible,
        enter = if (reducedMotion) fadeIn(snap()) else fadeIn(FaserfMotion.fastTween()) + slideInVertically(FaserfMotion.spatialSnappy()) { it / 2 },
        exit = if (reducedMotion) fadeOut(snap()) else fadeOut(FaserfMotion.fastTween()) + slideOutVertically(FaserfMotion.fastTween()) { it / 2 },
        modifier = modifier,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(16.dp))
                    .background(scheme.primaryContainer.copy(alpha = 0.92f))
                    .clickable {
                        runCatching { PixelHapticsEngine.elasticTick(view.context, view) }
                        onAskGoogleAi()
                    }
                    .padding(horizontal = 11.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                Icon(Icons.Rounded.AutoAwesome, null, tint = scheme.onPrimaryContainer, modifier = Modifier.size(15.dp))
                Text(
                    text = if (german) " Google AI" else " Google AI",
                    color = scheme.onPrimaryContainer,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Row(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(16.dp))
                    .background(scheme.tertiaryContainer.copy(alpha = 0.90f))
                    .combinedClickable(
                        onClick = {
                            runCatching { PixelHapticsEngine.elasticTick(view.context, view) }
                            onAskGemini()
                        },
                        onLongClick = {
                            runCatching { PixelHapticsEngine.springDetent(view.context, view) }
                            onGeminiLive()
                        },
                    )
                    .padding(horizontal = 11.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                Icon(Icons.Rounded.AutoAwesome, null, tint = scheme.onTertiaryContainer, modifier = Modifier.size(15.dp))
                Text(
                    text = if (german) " Gemini" else " Gemini",
                    color = scheme.onTertiaryContainer,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(16.dp))
                    .background(scheme.surfaceContainerHigh.copy(alpha = 0.88f))
                    .border(0.5.dp, scheme.outlineVariant.copy(alpha = 0.35f), RoundedCornerShape(16.dp))
                    .clickable {
                        runCatching { PixelHapticsEngine.elasticTick(view.context, view) }
                        onWebSearch()
                    }
                    .padding(horizontal = 12.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(Icons.Rounded.Search, null, tint = scheme.primary, modifier = Modifier.size(15.dp))
                Text("Web", color = scheme.onSurface, fontSize = 12.5.sp, fontWeight = FontWeight.Medium, maxLines = 1)
            }
        }
    }
}

/** Recent search history chips shown in empty search state. */
@Composable
fun SearchRecentQueriesRow(
    queries: List<String>,
    german: Boolean,
    onPickQuery: (String) -> Unit,
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (queries.isEmpty()) return
    val scheme = MaterialTheme.colorScheme
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(if (german) "Zuletzt gesucht" else "Recent", color = scheme.onSurfaceVariant, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
            Icon(Icons.Rounded.Clear, contentDescription = "Clear", tint = scheme.onSurfaceVariant, modifier = Modifier.size(16.dp).clickable(onClick = onClear))
        }
        Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            queries.forEach { q ->
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(scheme.surfaceContainerHigh.copy(alpha = 0.78f))
                        .clickable { onPickQuery(q) }
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(Icons.Rounded.History, null, tint = scheme.onSurfaceVariant, modifier = Modifier.size(13.dp))
                    Text(q, color = scheme.onSurface, fontSize = 11.5.sp, maxLines = 1)
                }
            }
        }
    }
}
