// SPDX-License-Identifier: MIT
package de.faserf.settingsui

import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberTopAppBarState
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.designsystem.motion.PredictiveLayerPeekContainer
import de.faserf.designsystem.motion.rememberPredictiveBackScrubState
import de.faserf.designsystem.tokens.FaserfShapes
import de.faserf.designsystem.tokens.FaserfTypography

/**
 * Pixel Android 17 Expressive Settings shell.
 * Edge-to-edge unified dark/Monet surface, floating full-pill top search bar on root,
 * compact sub-page chrome, solid-pastel circular icons, segmented 28.dp/6.dp card groups
 * with 2.dp item gaps and 16.dp group spacing, and predictive Back gesture support.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Pixel11ProSettingsShell(
    schema: SettingsSchema,
    modifier: Modifier = Modifier,
    rootTitle: String = "Settings",
    isDark: Boolean = true,
    oled: Boolean = false,
    useDynamicColor: Boolean = true,
    initialSectionId: String? = null,
    initialEntryId: String? = null,
    overrideColorScheme: androidx.compose.material3.ColorScheme? = null,
    customSlotRenderer: @Composable (slotKey: String) -> Unit = {},
    interceptRootExit: Boolean = false,
    onExitRoot: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val useSystemDynamic = useDynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    val colorScheme = remember(overrideColorScheme, useSystemDynamic, isDark, oled, context) {
        when {
            overrideColorScheme != null -> if (isDark && oled) {
                overrideColorScheme.copy(
                    background = androidx.compose.ui.graphics.Color.Black,
                    surface = androidx.compose.ui.graphics.Color.Black,
                    surfaceContainerLowest = androidx.compose.ui.graphics.Color.Black,
                )
            } else {
                overrideColorScheme
            }
            useSystemDynamic && isDark -> dynamicDarkColorScheme(context).let {
                if (oled) it.copy(background = androidx.compose.ui.graphics.Color.Black, surface = androidx.compose.ui.graphics.Color.Black, surfaceContainerLowest = androidx.compose.ui.graphics.Color.Black) else it
            }
            useSystemDynamic -> dynamicLightColorScheme(context)
            isDark && oled -> SettingsIconsAndPalette.PixelNeutralDarkScheme.copy(
                background = androidx.compose.ui.graphics.Color.Black,
                surface = androidx.compose.ui.graphics.Color.Black,
                surfaceContainerLowest = androidx.compose.ui.graphics.Color.Black,
            )
            isDark -> SettingsIconsAndPalette.PixelNeutralDarkScheme
            else -> SettingsIconsAndPalette.PixelNeutralLightScheme
        }
    }
    MaterialTheme(
        colorScheme = colorScheme,
        typography = FaserfTypography,
        shapes = FaserfShapes,
    ) {
        Pixel11ProSettingsContent(
            schema = schema,
            modifier = modifier,
            rootTitle = rootTitle,
            isDark = isDark,
            initialSectionId = initialSectionId,
            initialEntryId = initialEntryId,
            customSlotRenderer = customSlotRenderer,
            interceptRootExit = interceptRootExit,
            onExitRoot = onExitRoot,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Pixel11ProSettingsContent(
    schema: SettingsSchema,
    modifier: Modifier = Modifier,
    rootTitle: String = "Settings",
    isDark: Boolean = true,
    initialSectionId: String? = null,
    initialEntryId: String? = null,
    customSlotRenderer: @Composable (slotKey: String) -> Unit = {},
    interceptRootExit: Boolean = false,
    onExitRoot: (() -> Unit)? = null,
) {
    var navStack by remember(initialSectionId, initialEntryId) {
        val initial = when {
            !initialSectionId.isNullOrBlank() -> {
                val section = schema.sections.firstOrNull { it.id == initialSectionId }
                when {
                    section == null -> SettingsNavigationStack()
                    !initialEntryId.isNullOrBlank() ->
                        SettingsSearchEngine.resolveNavigationStackForEntry(section, initialEntryId)
                            ?: SettingsNavigationStack().pushSection(section)
                    else -> SettingsNavigationStack().pushSection(section)
                }
            }
            !initialEntryId.isNullOrBlank() -> {
                schema.sections.firstNotNullOfOrNull { sec ->
                    SettingsSearchEngine.resolveNavigationStackForEntry(sec, initialEntryId)
                } ?: SettingsNavigationStack()
            }
            else -> SettingsNavigationStack()
        }
        mutableStateOf(initial)
    }
    var searchQuery by remember { mutableStateOf("") }
    var searchBarVisible by remember { mutableStateOf(true) }
    var subPageSearchOpen by remember(navStack.frames.size) { mutableStateOf(false) }
    var activeChoice by remember { mutableStateOf<SettingsEntry.SingleChoice?>(null) }
    var poppedByGesture by remember { mutableStateOf(false) }
    val searchScrollConnection = remember {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (searchQuery.isEmpty()) {
                    if (available.y < -10f && searchBarVisible) searchBarVisible = false
                    else if (available.y > 6f && !searchBarVisible) searchBarVisible = true
                } else if (!searchBarVisible) searchBarVisible = true
                return Offset.Zero
            }
        }
    }

    val orderedSections = remember(schema) { schema.orderedForPhone() }
    val resolvedFrame = remember(schema, navStack) { navStack.resolveCurrent(schema) }
    val activeFullBleedSlot = remember(resolvedFrame) {
        val visibleEntries = resolvedFrame?.groups
            ?.flatMap { it.entries }
            ?.filter { it.isVisibleOn(SettingsFormFactor.PHONE) }
            .orEmpty()
        (visibleEntries.singleOrNull() as? SettingsEntry.CustomSlot)?.takeIf { it.fullBleed }
    }
    val parentFrame = remember(schema, navStack) { SettingsBackPolicy.parentFrameFor(schema, navStack) }
    val searchResults = remember(schema, searchQuery) {
        SettingsSearchEngine.search(schema, searchQuery, SettingsFormFactor.PHONE)
    }
    val backAction = SettingsBackPolicy.resolveAction(searchQuery, navStack.frames.size)
    val scrubState = rememberPredictiveBackScrubState(
        enabled = backAction != SettingsBackAction.DELEGATE_EXIT,
    ) {
        when (backAction) {
            SettingsBackAction.CLEAR_SEARCH -> {
                poppedByGesture = true
                searchQuery = ""
            }
            SettingsBackAction.POP_FRAME -> {
                poppedByGesture = true
                navStack = navStack.pop().first
            }
            SettingsBackAction.DELEGATE_EXIT -> Unit
        }
    }
    BackHandler(enabled = interceptRootExit && backAction == SettingsBackAction.DELEGATE_EXIT && onExitRoot != null) {
        onExitRoot?.invoke()
    }

    val subBarBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior(rememberTopAppBarState())

    val bottomInset = de.faserf.designsystem.components.LocalBottomBarInsetDp.current
    val renderFrameBody: @Composable (SettingsNavFrame?) -> Unit = { frame ->
        val frameFullBleedSlot = remember(frame) {
            val visibleEntries = frame?.groups
                ?.flatMap { it.entries }
                ?.filter { it.isVisibleOn(SettingsFormFactor.PHONE) }
                .orEmpty()
            (visibleEntries.singleOrNull() as? SettingsEntry.CustomSlot)?.takeIf { it.fullBleed }
        }
        if (frame == null) {
            val visibleCategories = remember(orderedSections) {
                orderedSections.filter { section ->
                    section.groups.any { group ->
                        group.entries.any { it.isVisibleOn(SettingsFormFactor.PHONE) }
                    }
                }
            }
            val grouped = remember(visibleCategories) {
                visibleCategories.groupBy { SettingsIconsAndPalette.inferCategoryGroup(it) }
            }
            LazyColumn(
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 32.dp + bottomInset),
                verticalArrangement = Arrangement.spacedBy(SettingsSegmentedShapeSpec.GROUP_GAP_DP.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                grouped.forEach { (groupKey, sectionsInGroup) ->
                    item(key = "cat_group_$groupKey") {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(SettingsSegmentedShapeSpec.ITEM_GAP_DP.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            sectionsInGroup.forEachIndexed { index, section ->
                                PixelCategoryCard(
                                    section = section,
                                    shape = SettingsIconsAndPalette.segmentedShape(index, sectionsInGroup.size),
                                    isDark = isDark,
                                    onClick = {
                                        poppedByGesture = false
                                        navStack = navStack.pushSection(section)
                                    },
                                )
                            }
                        }
                    }
                }
            }
        } else if (frameFullBleedSlot != null) {
            Box(modifier = Modifier.fillMaxSize()) {
                customSlotRenderer(frameFullBleedSlot.slotKey)
            }
        } else {
            LazyColumn(
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 32.dp + bottomInset),
                verticalArrangement = Arrangement.spacedBy(SettingsSegmentedShapeSpec.GROUP_GAP_DP.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                frame.groups.forEach { group ->
                    val visibleEntries = group.entries.filter { it.isVisibleOn(SettingsFormFactor.PHONE) }
                    if (visibleEntries.isNotEmpty()) {
                        item(key = "group_${frame.id}_${group.id}") {
                            PixelSegmentedSection(
                                title = group.title,
                                entries = visibleEntries,
                                isDark = isDark,
                                isCommunityPlugin = group.isCommunityPlugin,
                                onOpenSubPage = { page ->
                                    poppedByGesture = false
                                    navStack = navStack.pushSubPage(page)
                                },
                                onOpenChoice = { activeChoice = it },
                                customSlotRenderer = customSlotRenderer,
                            )
                        }
                    }
                }
            }
        }
    }

    Scaffold(
        modifier = modifier
            .fillMaxSize()
            .then(if (navStack.isAtRoot) Modifier.nestedScroll(searchScrollConnection) else Modifier)
            .then(if (!navStack.isAtRoot && activeFullBleedSlot == null) Modifier.nestedScroll(subBarBehavior.nestedScrollConnection) else Modifier),
        containerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
        topBar = {
            Pixel11ProTopBar(
                isAtRoot = navStack.isAtRoot,
                hasFullBleedSlot = activeFullBleedSlot != null,
                rootTitle = rootTitle,
                frameTitle = resolvedFrame?.title,
                searchQuery = searchQuery,
                searchBarVisible = searchBarVisible,
                subPageSearchOpen = subPageSearchOpen,
                accountHeader = schema.accountHeader,
                isDark = isDark,
                subBarBehavior = subBarBehavior,
                onExitRoot = onExitRoot,
                onNavigateBack = {
                    poppedByGesture = false
                    subPageSearchOpen = false
                    navStack = navStack.pop().first
                },
                onToggleSubPageSearch = {
                    if (subPageSearchOpen || searchQuery.isNotEmpty()) {
                        searchQuery = ""
                        subPageSearchOpen = false
                    } else {
                        subPageSearchOpen = true
                    }
                },
                onQueryChange = { searchQuery = it },
                onDismissSubPageSearch = { subPageSearchOpen = false },
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            AnimatedContent(
                targetState = Triple(searchQuery.isNotBlank(), resolvedFrame, navStack.frames.size),
                contentKey = { (searching, frame, _) -> "$searching:${frame?.id}" },
                transitionSpec = {
                    if (poppedByGesture) {
                        poppedByGesture = false
                        EnterTransition.None togetherWith ExitTransition.None
                    } else if (SettingsBackPolicy.isForwardTransition(initialState.third, targetState.third)) {
                        (fadeIn() + slideInHorizontally { it / 5 }) togetherWith
                            (fadeOut() + slideOutHorizontally { -it / 5 })
                    } else {
                        (fadeIn() + slideInHorizontally { -it / 5 }) togetherWith
                            (fadeOut() + slideOutHorizontally { it / 5 })
                    }
                },
                label = "pixel_settings_content",
                modifier = Modifier.weight(1f),
            ) { (searching, activeFrame, _) ->
                val activePeekProgress = if (backAction != SettingsBackAction.DELEGATE_EXIT) scrubState.progress else 0f
                val peekUnderneath: (@Composable () -> Unit)? = when (backAction) {
                    SettingsBackAction.CLEAR_SEARCH -> ({
                        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainerLowest)) {
                            renderFrameBody(resolvedFrame)
                        }
                    })
                    SettingsBackAction.POP_FRAME -> ({
                        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainerLowest)) {
                            renderFrameBody(parentFrame)
                        }
                    })
                    SettingsBackAction.DELEGATE_EXIT -> null
                }
                PredictiveLayerPeekContainer(
                    progress = activePeekProgress,
                    swipeEdge = scrubState.swipeEdge,
                    underneathContent = peekUnderneath,
                ) {
                    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainerLowest)) {
                        if (searching) {
                            PixelSearchResultsList(
                                results = searchResults,
                                isDark = isDark,
                                onOpenSubPage = { page ->
                                    poppedByGesture = false
                                    searchQuery = ""
                                    navStack = navStack.pushSubPage(page)
                                },
                                onOpenChoice = { activeChoice = it },
                                customSlotRenderer = customSlotRenderer,
                            )
                        } else {
                            renderFrameBody(activeFrame)
                        }
                    }
                }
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
        PixelSingleChoiceDialog(
            entry = liveChoice,
            onDismiss = { activeChoice = null },
        )
    }
}
