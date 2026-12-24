// SPDX-License-Identifier: MIT
package de.faserf.settingsui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.ecosystem.logging.FaserfLogger

internal val TvScrimColor = Color(0x99040812)
internal val TvOverlaySurface = Color(0xFF141820)
internal val TvFocusPillBg = Color(0xFFE8EAED)
internal val TvFocusPillText = Color(0xFF1F1F1F)
internal val TvIdlePillBg = Color(0x18FFFFFF)
internal val TvIdleText = Color(0xFFE8EAED)
internal val TvMutedText = Color(0xFFAEB4BE)
internal val TvFocusBorderColor = Color(0xFFFFFFFF)

/**
 * 1:1 Google TV Streamer Android TV 14 Settings shell.
 * - Top level: right-anchored 420.dp floating quick-settings overlay over dimmed 0x99040812 scrim
 * - #1 Android OS Settings at top with default D-Pad focus + quick OS chips
 * - Exact order: 1. Android OS Settings, 2. Launcher, 3. Remote Control,
 *   4. Media Hub, 5. Hermes & Virtual Apps, 6. Updates & About
 * - Drill-down: 2-pane split view (300.dp left preview/breadcrumb pane + right inverse focus pills)
 * - Zero live RenderNode blur on TV; deterministic FocusRequester restoration on BACK / DPAD_LEFT.
 */
@Composable
fun GoogleTvStreamerSettingsShell(
    schema: SettingsSchema,
    modifier: Modifier = Modifier,
    title: String = "Settings",
    onDismissOverlay: (() -> Unit)? = null,
) {
    val orderedSections = remember(schema) { schema.orderedForTv() }
    var navStack by remember { mutableStateOf(SettingsNavigationStack()) }
    var pendingRestoreFocusId by remember { mutableStateOf<String?>(null) }
    val rootRequesters = remember { mutableStateMapOf<String, FocusRequester>() }

    fun popFrame() {
        val (next, restoreId) = navStack.pop()
        pendingRestoreFocusId = restoreId
        navStack = next
    }

    BackHandler(enabled = !navStack.isAtRoot || onDismissOverlay != null) {
        if (!navStack.isAtRoot) popFrame() else onDismissOverlay?.invoke()
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(TvScrimColor)
            .onPreviewKeyEvent { ev ->
                if (ev.type == KeyEventType.KeyDown && ev.key == Key.DirectionLeft && !navStack.isAtRoot) {
                    popFrame()
                    true
                } else {
                    false
                }
            },
    ) {
        AnimatedContent(
            targetState = navStack.current,
            transitionSpec = {
                (fadeIn() + slideInHorizontally { it / 5 }) togetherWith
                    (fadeOut() + slideOutHorizontally { -it / 6 })
            },
            label = "gtv_settings_shell",
            modifier = Modifier.fillMaxSize(),
        ) { activeFrame ->
            if (activeFrame == null) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.CenterEnd) {
                    TvQuickSettingsOverlay(
                        title = title,
                        accountHeader = schema.accountHeader,
                        sections = orderedSections,
                        deviceSwitcher = schema.deviceSwitcher,
                        rootRequesters = rootRequesters,
                        pendingRestoreFocusId = pendingRestoreFocusId,
                        onFocusRestored = { pendingRestoreFocusId = null },
                        onOpenSection = { section ->
                            navStack = navStack.pushSection(section, returnFocusId = section.id)
                        },
                    )
                }
            } else {
                TvTwoPaneDetailView(
                    rootTitle = title,
                    breadcrumbs = navStack.breadcrumbs,
                    frame = activeFrame,
                    restoreFocusEntryId = pendingRestoreFocusId,
                    onFocusRestored = { pendingRestoreFocusId = null },
                    onBack = ::popFrame,
                    onPushSubPage = { subPage ->
                        navStack = navStack.pushSubPage(subPage, returnFocusId = subPage.id)
                    },
                )
            }
        }
    }
}

@Composable
private fun TvQuickSettingsOverlay(
    title: String,
    accountHeader: SettingsAccountHeader?,
    sections: List<SettingsSection>,
    deviceSwitcher: SettingsDeviceSwitcher?,
    rootRequesters: MutableMap<String, FocusRequester>,
    pendingRestoreFocusId: String?,
    onFocusRestored: () -> Unit,
    onOpenSection: (SettingsSection) -> Unit,
) {
    LaunchedEffect(sections, pendingRestoreFocusId) {
        val targetId = pendingRestoreFocusId ?: sections.firstOrNull()?.id
        val requester = targetId?.let { rootRequesters[it] }
        if (requester != null) {
            try {
                requester.requestFocus()
            } catch (t: Throwable) {
                FaserfLogger.d("GoogleTvSettings", "Initial focus deferred: ${t.message}")
            } finally {
                if (pendingRestoreFocusId != null) onFocusRestored()
            }
        }
    }

    Surface(
        shape = RoundedCornerShape(topStart = 28.dp, bottomStart = 28.dp),
        color = TvOverlaySurface,
        modifier = Modifier
            .fillMaxHeight()
            .width(420.dp)
            .padding(vertical = 18.dp),
    ) {
        Column(modifier = Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 22.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.headlineSmall,
                        color = TvIdleText,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (accountHeader != null && accountHeader.deviceLabel.isNotBlank()) {
                        Text(
                            text = "${accountHeader.displayName} · ${accountHeader.deviceLabel}",
                            fontSize = 12.sp,
                            color = TvMutedText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                accountHeader?.badge?.let { badge ->
                    Surface(shape = RoundedCornerShape(999.dp), color = Color(0x2838BDF8)) {
                        Text(
                            text = badge.label,
                            color = Color(0xFF7DD3FC),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        )
                    }
                }
            }
            if (deviceSwitcher != null && deviceSwitcher.devices.size > 1) {
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                    deviceSwitcher.devices.forEach { dev ->
                        val selected = dev.id == deviceSwitcher.selectedDeviceId
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = if (selected) TvFocusPillBg else TvIdlePillBg,
                            modifier = Modifier.clickable { deviceSwitcher.onSelectDevice(dev.id) },
                        ) {
                            Text(
                                text = dev.name,
                                color = if (selected) TvFocusPillText else TvIdleText,
                                fontSize = 11.sp,
                                maxLines = 1,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(14.dp))
            LazyColumn(
                contentPadding = PaddingValues(vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.weight(1f),
            ) {
                itemsIndexed(sections, key = { _, s -> s.id }) { _, section ->
                    val requester = rootRequesters.getOrPut(section.id) { FocusRequester() }
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        TvRootSectionPill(
                            section = section,
                            modifier = Modifier.focusRequester(requester),
                            onClick = { onOpenSection(section) },
                        )
                        if (section.osQuickChips.isNotEmpty()) {
                            TvOsQuickChipsRow(chips = section.osQuickChips)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TvRootSectionPill(
    section: SettingsSection,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(targetValue = if (focused) 1.02f else 1f, label = "tvSectionScale")
    val bg = if (focused) TvFocusPillBg else TvIdlePillBg
    val fg = if (focused) TvFocusPillText else TvIdleText
    val subFg = if (focused) TvFocusPillText.copy(alpha = 0.76f) else TvMutedText

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .alpha(if (section.available) 1f else 0.55f)
            .clip(RoundedCornerShape(24.dp))
            .background(bg)
            .border(
                width = if (focused) 2.dp else 1.dp,
                color = if (focused) TvFocusBorderColor else Color(0x14FFFFFF),
                shape = RoundedCornerShape(24.dp),
            )
            .onFocusChanged { focused = it.isFocused || it.hasFocus }
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
    ) {
        Icon(
            imageVector = SettingsIconsAndPalette.iconFor(section.iconKey),
            contentDescription = null,
            tint = fg,
            modifier = Modifier.size(24.dp),
        )
        Spacer(Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(section.title, color = fg, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (!section.subtitle.isNullOrBlank()) {
                Text(section.subtitle, color = subFg, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        section.badge?.let { badge ->
            val pillBg = if (focused) Color(0xFF1F2937) else Color(0x3338BDF8)
            val pillFg = if (focused) Color.White else Color(0xFF7DD3FC)
            Surface(shape = RoundedCornerShape(999.dp), color = pillBg) {
                Text(
                    text = badge.label,
                    color = pillFg,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                )
            }
            Spacer(Modifier.width(6.dp))
        }
        Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = fg)
    }
}

@Composable
private fun TvOsQuickChipsRow(chips: List<SettingsEntry.OsSystemEntry>) {
    val visibleChips = chips.filter { it.isVisibleOn(SettingsFormFactor.TV) }.take(4)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(start = 8.dp)) {
        visibleChips.chunked(2).forEach { pair ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                pair.forEach { chip ->
                    TvQuickOsChip(chip = chip, modifier = Modifier.weight(1f))
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun TvQuickOsChip(
    chip: SettingsEntry.OsSystemEntry,
    modifier: Modifier = Modifier,
) {
    var focused by remember { mutableStateOf(false) }
    val bg = if (focused) TvFocusPillBg else Color(0x24FFFFFF)
    val fg = if (focused) TvFocusPillText else TvIdleText

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .clip(RoundedCornerShape(999.dp))
            .background(bg)
            .border(
                width = if (focused) 3.dp else 0.dp,
                color = if (focused) TvFocusBorderColor else Color.Transparent,
                shape = RoundedCornerShape(999.dp),
            )
            .onFocusChanged { focused = it.isFocused || it.hasFocus }
            .clickable(onClick = chip.onOpen)
            .padding(horizontal = 12.dp, vertical = 9.dp),
    ) {
        Icon(SettingsIconsAndPalette.iconFor(chip.iconKey), contentDescription = null, tint = fg, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(6.dp))
        Text(chip.title, color = fg, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
