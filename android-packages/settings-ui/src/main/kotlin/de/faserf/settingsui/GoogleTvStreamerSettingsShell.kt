// SPDX-License-Identifier: MIT
package de.faserf.settingsui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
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
import androidx.compose.runtime.mutableFloatStateOf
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
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.designsystem.motion.PredictiveLayerPeekContainer
import de.faserf.designsystem.motion.rememberPredictiveBackScrubState
import de.faserf.designsystem.tokens.FaserfEco
import de.faserf.designsystem.tokens.FaserfShapes
import de.faserf.designsystem.tokens.FaserfTypography
import de.faserf.designsystem.tokens.faserfColorScheme
import de.faserf.ecosystem.logging.FaserfLogger
import de.faserf.settingsui.sound.LauncherSoundSurface
import de.faserf.settingsui.sound.LauncherSoundscapeEngine
import de.faserf.settingsui.sound.SoundCue

/**
 * Theme-token-backed color accessors for the TV Settings shell, detail pane, and setup wizard.
 */
internal object TvSettingsColors {
    val Scrim: Color @Composable get() = MaterialTheme.colorScheme.scrim
    val OverlaySurface: Color @Composable get() = MaterialTheme.colorScheme.surfaceContainerLow
    val FocusPillBg: Color @Composable get() = MaterialTheme.colorScheme.onSurface
    val FocusPillText: Color @Composable get() = MaterialTheme.colorScheme.surface
    val IdlePillBg: Color @Composable get() = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.56f)
    val IdleText: Color @Composable get() = MaterialTheme.colorScheme.onSurface
    val MutedText: Color @Composable get() = MaterialTheme.colorScheme.onSurfaceVariant
    val FocusBorder: Color @Composable get() = MaterialTheme.colorScheme.primary
    val IdleBorder: Color @Composable get() = MaterialTheme.colorScheme.outlineVariant
}

/**
 * Google TV 16 Settings shell with 2-stage flow:
 * - Stage 1: right-anchored 420.dp floating quick side-panel over dimmed theme scrim
 *   showing the canonical 5 top-level pillars (`Android Settings`, `Launcher Settings`,
 *   `In-App Settings`, `Updates`, `About`) + quick OS chips.
 * - Stage 2: seamless 2-pane fullscreen split view (300.dp left preview/breadcrumb pane +
 *   right inverse focus pills), or Focused App About view when [aboutInfo] is supplied.
 * - Deterministic FocusRequester restoration on BACK / DPAD_LEFT and optional calming
 *   [soundscapeEngine] hook strictly scoped to `LAUNCHER_SETTINGS`.
 */
@Composable
fun GoogleTvStreamerSettingsShell(
    schema: SettingsSchema,
    modifier: Modifier = Modifier,
    title: String = "Settings",
    eco: FaserfEco = FaserfEco.APP,
    oled: Boolean = false,
    aboutInfo: SettingsAboutInfo? = null,
    soundscapeEngine: LauncherSoundscapeEngine? = null,
    overrideColorScheme: androidx.compose.material3.ColorScheme? = null,
    initialSectionId: String? = null,
    initialEntryId: String? = null,
    customSlotRenderer: @Composable (slotKey: String) -> Unit = {},
    onDismissOverlay: (() -> Unit)? = null,
) {
    val tvScheme = remember(overrideColorScheme, eco, oled) {
        val base = overrideColorScheme ?: if (eco != FaserfEco.APP) {
            faserfColorScheme(eco = eco, darkTheme = true, oled = oled)
        } else {
            SettingsIconsAndPalette.PixelNeutralDarkScheme
        }
        if (oled) {
            base.copy(
                background = Color.Black,
                surface = Color.Black,
                surfaceContainerLowest = Color.Black,
            )
        } else {
            base
        }
    }
    MaterialTheme(colorScheme = tvScheme, typography = FaserfTypography, shapes = FaserfShapes) {
        val orderedSections = remember(schema) { schema.orderedForTv() }
        var navStack by remember { mutableStateOf(SettingsNavigationStack()) }
        var pendingRestoreFocusId by remember { mutableStateOf<String?>(null) }
        var detailControlsConsumeLeft by remember { mutableStateOf(false) }
        var poppedByGesture by remember { mutableStateOf(false) }
        val rootRequesters = remember { mutableStateMapOf<String, FocusRequester>() }
        var hasRootFocus by remember { mutableStateOf(false) }

        LaunchedEffect(initialSectionId, initialEntryId) {
            val target = when {
                !initialSectionId.isNullOrBlank() -> {
                    val section = schema.sections.firstOrNull { it.id == initialSectionId }
                    when {
                        section == null -> null
                        !initialEntryId.isNullOrBlank() ->
                            SettingsSearchEngine.resolveNavigationStackForEntry(section, initialEntryId)
                                ?: SettingsNavigationStack().pushSection(section)
                        else -> SettingsNavigationStack().pushSection(section)
                    }
                }
                !initialEntryId.isNullOrBlank() -> schema.sections.firstNotNullOfOrNull { sec ->
                    SettingsSearchEngine.resolveNavigationStackForEntry(sec, initialEntryId)
                }
                else -> null
            }
            if (target != null) navStack = target
        }

        fun emitCue(cue: SoundCue) {
            soundscapeEngine?.play(cue, LauncherSoundSurface.LAUNCHER_SETTINGS)
        }

        fun popFrame() {
            val (next, restoreId) = navStack.pop()
            pendingRestoreFocusId = restoreId
            detailControlsConsumeLeft = false
            navStack = next
            emitCue(SoundCue.BACK_DISMISS)
        }

        val subScrub = rememberPredictiveBackScrubState(enabled = !navStack.isAtRoot) {
            poppedByGesture = true
            popFrame()
        }
        val rootScrub = rememberPredictiveBackScrubState(enabled = navStack.isAtRoot && onDismissOverlay != null) {
            onDismissOverlay?.invoke()
        }
        val scrimAlpha = (1f - rootScrub.progress * 0.85f).coerceIn(0f, 1f)

        Box(
            modifier = modifier
                .fillMaxSize()
                .background(TvSettingsColors.Scrim.copy(alpha = TvSettingsColors.Scrim.alpha * scrimAlpha))
                .onKeyEvent { ev ->
                    if (
                        ev.type == KeyEventType.KeyDown &&
                        ev.key == Key.DirectionLeft &&
                        !navStack.isAtRoot &&
                        !detailControlsConsumeLeft
                    ) {
                        poppedByGesture = false
                        popFrame()
                        true
                    } else {
                        false
                    }
                },
        ) {
            val resolvedFrame = remember(schema, navStack) { navStack.resolveCurrent(schema) }
            val parentFrame = remember(schema, navStack) { SettingsBackPolicy.parentFrameFor(schema, navStack) }
            val resolvedBreadcrumbs = remember(schema, navStack) { navStack.resolveBreadcrumbs(schema) }
            AnimatedContent(
                targetState = Triple(resolvedFrame, navStack.frames.size, navStack.isAtRoot),
                contentKey = { (frame, _, _) -> frame?.id },
                transitionSpec = {
                    if (poppedByGesture) {
                        poppedByGesture = false
                        EnterTransition.None togetherWith ExitTransition.None
                    } else if (SettingsBackPolicy.isForwardTransition(initialState.second, targetState.second)) {
                        (fadeIn() + slideInHorizontally { it / 5 }) togetherWith
                            (fadeOut() + slideOutHorizontally { -it / 6 })
                    } else {
                        (fadeIn() + slideInHorizontally { -it / 5 }) togetherWith
                            (fadeOut() + slideOutHorizontally { it / 6 })
                    }
                },
                label = "gtv_settings_shell",
                modifier = Modifier.fillMaxSize(),
            ) { (activeFrame, _, _) ->
                if (activeFrame == null) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                translationX = rootScrub.progress * 180.dp.toPx()
                                alpha = (1f - rootScrub.progress * 0.4f).coerceIn(0f, 1f)
                            },
                        contentAlignment = Alignment.CenterEnd,
                    ) {
                        TvQuickSettingsOverlay(
                            title = title,
                            accountHeader = schema.accountHeader,
                            sections = orderedSections,
                            deviceSwitcher = schema.deviceSwitcher,
                            rootRequesters = rootRequesters,
                            pendingRestoreFocusId = pendingRestoreFocusId,
                            onFocusRestored = { pendingRestoreFocusId = null },
                            onSectionFocused = { if (hasRootFocus) emitCue(SoundCue.NAV_MOVE) else hasRootFocus = true },
                            onOpenSection = { section ->
                                poppedByGesture = false
                                emitCue(SoundCue.CONFIRM_OPEN)
                                navStack = navStack.pushSection(section, returnFocusId = section.id)
                            },
                        )
                    }
                } else {
                    val fgContent: @Composable () -> Unit = {
                        if (aboutInfo != null && SettingsTopPillars.classifySectionId(activeFrame.id) == SettingsTopPillarId.ABOUT) {
                            FaserfFocusedAboutView(info = aboutInfo, isTv = true, onBack = ::popFrame)
                        } else {
                            TvTwoPaneDetailView(
                                rootTitle = title, breadcrumbs = resolvedBreadcrumbs, frame = activeFrame,
                                restoreFocusEntryId = pendingRestoreFocusId,
                                onFocusRestored = { pendingRestoreFocusId = null },
                                onHorizontalControlFocused = { detailControlsConsumeLeft = it },
                                onBack = { poppedByGesture = false; popFrame() },
                                onPushSubPage = { subPage -> poppedByGesture = false; navStack = navStack.pushSubPage(subPage, returnFocusId = subPage.id) },
                                onSoundCue = ::emitCue, customSlotRenderer = customSlotRenderer,
                            )
                        }
                    }
                    PredictiveLayerPeekContainer(
                        progress = if (!navStack.isAtRoot) subScrub.progress else 0f,
                        swipeEdge = subScrub.swipeEdge,
                        underneathContent = {
                            if (parentFrame != null) {
                                TvTwoPaneDetailView(
                                    rootTitle = title, breadcrumbs = resolvedBreadcrumbs.dropLast(1), frame = parentFrame,
                                    restoreFocusEntryId = null, onFocusRestored = {}, onHorizontalControlFocused = {},
                                    onBack = {}, onPushSubPage = {}, onSoundCue = {}, customSlotRenderer = customSlotRenderer,
                                )
                            } else {
                                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.CenterEnd) {
                                    TvQuickSettingsOverlay(
                                        title = title, accountHeader = schema.accountHeader, sections = orderedSections,
                                        deviceSwitcher = schema.deviceSwitcher, rootRequesters = mutableMapOf(),
                                        pendingRestoreFocusId = null, onFocusRestored = {}, onSectionFocused = {}, onOpenSection = {},
                                    )
                                }
                            }
                        },
                        foregroundContent = fgContent,
                    )
                }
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
    onSectionFocused: () -> Unit = {},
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
        color = TvSettingsColors.OverlaySurface,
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
                        color = TvSettingsColors.IdleText,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (accountHeader != null && accountHeader.deviceLabel.isNotBlank()) {
                        Text(
                            text = "${accountHeader.displayName} · ${accountHeader.deviceLabel}",
                            fontSize = 12.sp,
                            color = TvSettingsColors.MutedText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                accountHeader?.badge?.let { badge ->
                    Surface(shape = RoundedCornerShape(999.dp), color = MaterialTheme.colorScheme.secondaryContainer) {
                        Text(
                            text = badge.label,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        )
                    }
                }
            }
            if (deviceSwitcher != null && deviceSwitcher.devices.size > 1) {
                Spacer(Modifier.height(10.dp))
                SettingsDeviceSwitcherBar(deviceSwitcher = deviceSwitcher, isTv = true)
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
                            onFocused = onSectionFocused,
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
    onFocused: () -> Unit = {},
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(targetValue = if (focused) 1.02f else 1f, label = "tvSectionScale")
    val bg = if (focused) TvSettingsColors.FocusPillBg else TvSettingsColors.IdlePillBg
    val fg = if (focused) TvSettingsColors.FocusPillText else TvSettingsColors.IdleText
    val subFg = if (focused) TvSettingsColors.FocusPillText.copy(alpha = 0.76f) else TvSettingsColors.MutedText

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
                color = if (focused) TvSettingsColors.FocusBorder else TvSettingsColors.IdleBorder,
                shape = RoundedCornerShape(24.dp),
            )
            .onFocusChanged {
                val now = it.isFocused || it.hasFocus
                if (now != focused) {
                    focused = now
                    if (now) onFocused()
                }
            }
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
        val resolvedBadge = section.badge
            ?: if (section.isCommunityPlugin) SettingsBadge("Plugin", SettingsTone.INFO) else null
        resolvedBadge?.let { badge ->
            TvBadgePill(label = badge.label, focused = focused)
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
    onFocused: () -> Unit = {},
) {
    var focused by remember { mutableStateOf(false) }
    val bg = if (focused) TvSettingsColors.FocusPillBg else TvSettingsColors.IdlePillBg
    val fg = if (focused) TvSettingsColors.FocusPillText else TvSettingsColors.IdleText

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .clip(RoundedCornerShape(999.dp))
            .background(bg)
            .border(
                width = if (focused) 3.dp else 0.dp,
                color = if (focused) TvSettingsColors.FocusBorder else Color.Transparent,
                shape = RoundedCornerShape(999.dp),
            )
            .onFocusChanged {
                val now = it.isFocused || it.hasFocus
                if (now != focused) {
                    focused = now
                    if (now) onFocused()
                }
            }
            .clickable(onClick = chip.onOpen)
            .padding(horizontal = 12.dp, vertical = 9.dp),
    ) {
        Icon(SettingsIconsAndPalette.iconFor(chip.iconKey), contentDescription = null, tint = fg, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(6.dp))
        Text(chip.title, color = fg, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
