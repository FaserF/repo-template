// SPDX-License-Identifier: MIT
package de.faserf.widgetui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import de.faserf.common.widgets.WidgetHealth
import de.faserf.common.widgets.WidgetStackEntry

/**
 * Pure-Kotlin Smart Rotate ranker choosing the most useful card inside a swipeable widget stack
 * while honoring a manual-swipe cooldown so user browsing is never interrupted.
 */
object WidgetStackRanker {
    const val MANUAL_OVERRIDE_COOLDOWN_MS = 5 * 60_000L

    fun selectPriorityIndex(
        entries: List<WidgetStackEntry>,
        healthByEntryIndex: Map<Int, WidgetHealth>,
        urgentIndices: Set<Int> = emptySet(),
        currentIndex: Int = 0,
        manualOverrideUntilMs: Long = 0L,
        nowMs: Long = System.currentTimeMillis(),
    ): Int {
        if (entries.size <= 1) return 0
        if (nowMs < manualOverrideUntilMs) return currentIndex.coerceIn(0, entries.lastIndex)
        urgentIndices.firstOrNull { it in entries.indices }?.let { return it }
        val warnIdx = entries.indices.firstOrNull {
            healthByEntryIndex[it] in setOf(WidgetHealth.WARN, WidgetHealth.ERROR)
        }
        return warnIdx ?: currentIndex.coerceIn(0, entries.lastIndex)
    }
}

/**
 * Swipeable multi-widget stack hosting 2–5 [WidgetStackEntry] cards inside one grid slot
 * with optional Smart Rotate and minimal edge dot indicator.
 */
@Composable
fun FaserfWidgetStackHost(
    entries: List<WidgetStackEntry>,
    smartRotate: Boolean,
    initialIndex: Int,
    healthByEntryIndex: Map<Int, WidgetHealth>,
    urgentIndices: Set<Int> = emptySet(),
    onActiveIndexChanged: (Int) -> Unit = {},
    modifier: Modifier = Modifier,
    renderEntry: @Composable (index: Int, entry: WidgetStackEntry) -> Unit,
) {
    if (entries.isEmpty()) return
    if (entries.size == 1) {
        Box(modifier = modifier.fillMaxSize()) { renderEntry(0, entries.first()) }
        return
    }

    val safeInitial = initialIndex.coerceIn(0, entries.lastIndex)
    val pagerState = rememberPagerState(initialPage = safeInitial, pageCount = { entries.size })
    var manualOverrideUntilMs by remember { mutableLongStateOf(0L) }

    LaunchedEffect(pagerState.currentPage, pagerState.isScrollInProgress) {
        if (pagerState.isScrollInProgress) {
            manualOverrideUntilMs = System.currentTimeMillis() + WidgetStackRanker.MANUAL_OVERRIDE_COOLDOWN_MS
        } else {
            onActiveIndexChanged(pagerState.currentPage)
        }
    }

    LaunchedEffect(smartRotate, entries, healthByEntryIndex, urgentIndices) {
        if (!smartRotate) return@LaunchedEffect
        val target = WidgetStackRanker.selectPriorityIndex(
            entries = entries,
            healthByEntryIndex = healthByEntryIndex,
            urgentIndices = urgentIndices,
            currentIndex = pagerState.currentPage,
            manualOverrideUntilMs = manualOverrideUntilMs,
        )
        if (target != pagerState.currentPage && !pagerState.isScrollInProgress) {
            pagerState.animateScrollToPage(target)
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        HorizontalPager(
            state = pagerState,
            modifier = Modifier.fillMaxSize(),
        ) { page ->
            renderEntry(page, entries[page])
        }
        Row(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            repeat(entries.size) { idx ->
                val active = idx == pagerState.currentPage
                Box(
                    modifier = Modifier
                        .size(width = if (active) 12.dp else 4.dp, height = 4.dp)
                        .width(if (active) 12.dp else 4.dp)
                        .clip(CircleShape)
                        .background(
                            if (active) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.38f),
                        ),
                )
            }
        }
    }
}
