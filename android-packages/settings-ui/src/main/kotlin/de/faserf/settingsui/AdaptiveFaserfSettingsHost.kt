// SPDX-License-Identifier: MIT
package de.faserf.settingsui

import android.app.UiModeManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import de.faserf.designsystem.adaptive.AdaptiveViewportMetrics
import de.faserf.designsystem.adaptive.FoldableHingePosture
import de.faserf.designsystem.adaptive.rememberAdaptiveViewportMetrics
import de.faserf.designsystem.motion.PredictiveLayerPeekContainer
import de.faserf.designsystem.motion.rememberPredictiveBackScrubState
import de.faserf.designsystem.tokens.FaserfShapes
import de.faserf.designsystem.tokens.FaserfTypography

/**
 * Single universal entrypoint selecting:
 * - [GoogleTvStreamerSettingsShell] on Android TV
 * - True 2-pane Master-Detail split on tablets / foldables / desktop (respecting hinge occlusion gap)
 * - Compact single-column [Pixel11ProSettingsShell] on phones and System App-Bubble viewports
 */
@Composable
fun AdaptiveFaserfSettingsHost(
    schema: SettingsSchema,
    modifier: Modifier = Modifier,
    title: String = "Settings",
    isDark: Boolean = true,
    followSystemTheme: Boolean = true,
    isTv: Boolean = detectIsTelevision(LocalContext.current),
    initialSectionId: String? = null,
    initialEntryId: String? = null,
    oled: Boolean = false,
    overrideColorScheme: androidx.compose.material3.ColorScheme? = null,
    customSlotRenderer: @Composable (slotKey: String) -> Unit = {},
    interceptRootExit: Boolean = false,
    onExit: (() -> Unit)? = null,
) {
    if (isTv) {
        GoogleTvStreamerSettingsShell(
            schema = schema,
            modifier = modifier,
            title = title,
            oled = oled,
            overrideColorScheme = overrideColorScheme,
            customSlotRenderer = customSlotRenderer,
            onDismissOverlay = onExit,
        )
        return
    }
    val resolvedDark = if (followSystemTheme) isSystemInDarkTheme() else isDark
    val viewport = rememberAdaptiveViewportMetrics(isTvHardware = false)
    if (viewport.supportsTwoPaneDetail) {
        val context = LocalContext.current
        val useDynamic = followSystemTheme && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
        val scheme = remember(overrideColorScheme, useDynamic, resolvedDark, oled, context) {
            when {
                overrideColorScheme != null -> if (resolvedDark && oled) {
                    overrideColorScheme.copy(
                        background = androidx.compose.ui.graphics.Color.Black,
                        surface = androidx.compose.ui.graphics.Color.Black,
                        surfaceContainerLowest = androidx.compose.ui.graphics.Color.Black,
                    )
                } else {
                    overrideColorScheme
                }
                useDynamic && resolvedDark -> dynamicDarkColorScheme(context).let {
                    if (oled) it.copy(background = androidx.compose.ui.graphics.Color.Black, surface = androidx.compose.ui.graphics.Color.Black, surfaceContainerLowest = androidx.compose.ui.graphics.Color.Black) else it
                }
                useDynamic -> dynamicLightColorScheme(context)
                resolvedDark && oled -> SettingsIconsAndPalette.PixelNeutralDarkScheme.copy(
                    background = androidx.compose.ui.graphics.Color.Black,
                    surface = androidx.compose.ui.graphics.Color.Black,
                    surfaceContainerLowest = androidx.compose.ui.graphics.Color.Black,
                )
                resolvedDark -> SettingsIconsAndPalette.PixelNeutralDarkScheme
                else -> SettingsIconsAndPalette.PixelNeutralLightScheme
            }
        }
        MaterialTheme(colorScheme = scheme, typography = FaserfTypography, shapes = FaserfShapes) {
            AdaptiveTwoPaneSettingsContent(
                schema = schema,
                viewport = viewport,
                title = title,
                isDark = resolvedDark,
                initialSectionId = initialSectionId,
                initialEntryId = initialEntryId,
                modifier = modifier,
                customSlotRenderer = customSlotRenderer,
                interceptRootExit = interceptRootExit,
                onExit = onExit,
            )
        }
    } else {
        Pixel11ProSettingsShell(
            schema = schema,
            modifier = modifier,
            rootTitle = title,
            isDark = resolvedDark,
            oled = oled,
            useDynamicColor = followSystemTheme,
            initialSectionId = initialSectionId,
            initialEntryId = initialEntryId,
            overrideColorScheme = overrideColorScheme,
            customSlotRenderer = customSlotRenderer,
            interceptRootExit = interceptRootExit,
            onExitRoot = onExit,
        )
    }
}

@Composable
private fun AdaptiveTwoPaneSettingsContent(
    schema: SettingsSchema,
    viewport: AdaptiveViewportMetrics,
    title: String,
    isDark: Boolean,
    initialSectionId: String? = null,
    initialEntryId: String? = null,
    modifier: Modifier = Modifier,
    customSlotRenderer: @Composable (slotKey: String) -> Unit = {},
    interceptRootExit: Boolean = false,
    onExit: (() -> Unit)? = null,
) {
    val orderedSections = remember(schema) { schema.orderedForPhone() }
    val visibleCategories = remember(orderedSections) {
        orderedSections.filter { section ->
            section.groups.any { group ->
                group.entries.any { it.isVisibleOn(SettingsFormFactor.PHONE) }
            }
        }
    }
    var selectedSectionId by remember(visibleCategories, initialSectionId) {
        mutableStateOf(
            visibleCategories.firstOrNull { it.id == initialSectionId }?.id
                ?: visibleCategories.firstOrNull()?.id,
        )
    }
    var detailStack by remember(selectedSectionId, initialEntryId) {
        val section = visibleCategories.firstOrNull { it.id == selectedSectionId }
        val initial = when {
            section == null -> SettingsNavigationStack()
            !initialEntryId.isNullOrBlank() ->
                SettingsSearchEngine.resolveNavigationStackForEntry(section, initialEntryId)
                    ?: SettingsNavigationStack().pushSection(section)
            else -> SettingsNavigationStack().pushSection(section)
        }
        mutableStateOf(initial)
    }
    var activeChoice by remember { mutableStateOf<SettingsEntry.SingleChoice?>(null) }

    val canPopSubPage = detailStack.frames.size > 1
    val parentDetailFrame = remember(schema, detailStack) { SettingsBackPolicy.parentFrameFor(schema, detailStack) }
    val scrubState = rememberPredictiveBackScrubState(enabled = canPopSubPage) {
        detailStack = detailStack.pop().first
    }
    BackHandler(enabled = interceptRootExit && !canPopSubPage && onExit != null) { onExit?.invoke() }

    val hingeGapDp = when {
        viewport.foldPosture == FoldableHingePosture.BOOK_HALF_OPENED && viewport.hingeRectDp?.isSeparating == true ->
            viewport.hingeRectDp!!.widthDp.coerceAtLeast(16f)
        viewport.foldPosture == FoldableHingePosture.BOOK_HALF_OPENED -> 24f
        else -> 16f
    }

    val resolvedFrame = remember(schema, detailStack) { detailStack.resolveCurrent(schema) }

    Row(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surfaceContainerLowest)
            .statusBarsPadding()
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        // Master Pane
        Column(
            modifier = Modifier
                .weight(0.38f)
                .fillMaxHeight(),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
            ) {
                if (onExit != null) {
                    IconButton(onClick = onExit) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                    }
                }
                Text(
                    text = title,
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(SettingsSegmentedShapeSpec.ITEM_GAP_DP.dp),
                contentPadding = PaddingValues(bottom = 24.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                val switcher = schema.deviceSwitcher
                if (switcher != null && switcher.devices.size > 1) {
                    item(key = "device_switcher") {
                        SettingsDeviceSwitcherBar(
                            deviceSwitcher = switcher,
                            isTv = false,
                            modifier = Modifier.padding(bottom = 8.dp),
                        )
                    }
                }
                item(key = "master_categories") {
                    Column(verticalArrangement = Arrangement.spacedBy(SettingsSegmentedShapeSpec.ITEM_GAP_DP.dp)) {
                        visibleCategories.forEachIndexed { index, section ->
                            PixelCategoryCard(
                                section = section,
                                shape = SettingsIconsAndPalette.segmentedShape(index, visibleCategories.size),
                                isDark = isDark,
                                onClick = {
                                    selectedSectionId = section.id
                                    detailStack = SettingsNavigationStack().pushSection(section)
                                },
                            )
                        }
                    }
                }
            }
        }

        // Foldable hinge occlusion gap / pane separator
        Spacer(Modifier.width(hingeGapDp.dp))

        // Detail Pane
        val renderDetailFrame: @Composable (SettingsNavFrame?, Boolean) -> Unit = { frame, showBack ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.surfaceContainerLowest),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
                ) {
                    if (showBack) {
                        IconButton(onClick = { detailStack = detailStack.pop().first }) {
                            Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                        }
                    }
                    Text(
                        text = frame?.title ?: "",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (frame != null) {
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(SettingsSegmentedShapeSpec.GROUP_GAP_DP.dp),
                        contentPadding = PaddingValues(bottom = 28.dp),
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        frame.groups.forEach { group ->
                            val visibleEntries = group.entries.filter { it.isVisibleOn(SettingsFormFactor.PHONE) }
                            if (visibleEntries.isNotEmpty()) {
                                item(key = "detail_${frame.id}_${group.id}") {
                                    PixelSegmentedSection(
                                        title = group.title,
                                        entries = visibleEntries,
                                        isDark = isDark,
                                        isCommunityPlugin = group.isCommunityPlugin,
                                        onOpenSubPage = { page -> detailStack = detailStack.pushSubPage(page) },
                                        onOpenChoice = { activeChoice = it },
                                        customSlotRenderer = customSlotRenderer,
                                    )
                                }
                            }
                        }
                    }
                } else {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Spacer(Modifier.height(1.dp))
                    }
                }
            }
        }
        Box(modifier = Modifier.weight(0.62f).fillMaxHeight()) {
            PredictiveLayerPeekContainer(
                progress = if (canPopSubPage) scrubState.progress else 0f,
                swipeEdge = scrubState.swipeEdge,
                underneathContent = parentDetailFrame?.let { pf ->
                    { renderDetailFrame(pf, detailStack.frames.size > 2) }
                },
            ) {
                renderDetailFrame(resolvedFrame, canPopSubPage)
            }
        }
    }

    activeChoice?.let { choice ->
        val liveChoice = resolvedFrame?.groups
            ?.asSequence()
            ?.flatMap { it.entries.asSequence() }
            ?.filterIsInstance<SettingsEntry.SingleChoice>()
            ?.firstOrNull { it.id == choice.id }
            ?: choice
        PixelSingleChoiceDialog(entry = liveChoice, onDismiss = { activeChoice = null })
    }
}

fun detectIsTelevision(context: Context): Boolean {
    val uiMode = context.getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager
    return uiMode?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION
}
