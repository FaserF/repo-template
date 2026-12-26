// SPDX-License-Identifier: MIT
package de.faserf.settingsui

import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.designsystem.tokens.FaserfEco
import de.faserf.designsystem.tokens.FaserfShapes
import de.faserf.designsystem.tokens.FaserfTheme
import de.faserf.designsystem.tokens.FaserfTypography
import kotlinx.coroutines.CancellationException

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
    eco: FaserfEco = FaserfEco.APP,
    useDynamicColor: Boolean = false,
    initialSectionId: String? = null,
    initialEntryId: String? = null,
    onExitRoot: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val useSystemDynamic = useDynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    if (useSystemDynamic) {
        val dynamicScheme = remember(isDark, context) {
            if (isDark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        MaterialTheme(
            colorScheme = dynamicScheme,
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
                onExitRoot = onExitRoot,
            )
        }
    } else {
        FaserfTheme(eco = eco, darkTheme = isDark, oled = oled) {
            Pixel11ProSettingsContent(
                schema = schema,
                modifier = modifier,
                rootTitle = rootTitle,
                isDark = isDark,
                initialSectionId = initialSectionId,
                initialEntryId = initialEntryId,
                onExitRoot = onExitRoot,
            )
        }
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
    var activeChoice by remember { mutableStateOf<SettingsEntry.SingleChoice?>(null) }
    var backProgress by remember { mutableFloatStateOf(0f) }

    val orderedSections = remember(schema) { schema.orderedForPhone() }
    val resolvedFrame = remember(schema, navStack) { navStack.resolveCurrent(schema) }
    val searchResults = remember(schema, searchQuery) {
        SettingsSearchEngine.search(schema, searchQuery, SettingsFormFactor.PHONE)
    }

    PredictiveBackHandler(enabled = !navStack.isAtRoot) { progressFlow ->
        try {
            progressFlow.collect { event -> backProgress = event.progress }
            navStack = navStack.pop().first
        } catch (e: CancellationException) {
            backProgress = 0f
            throw e
        } finally {
            backProgress = 0f
        }
    }
    BackHandler(enabled = navStack.isAtRoot && onExitRoot != null) { onExitRoot?.invoke() }

    Scaffold(
        modifier = modifier
            .fillMaxSize()
            .graphicsLayer {
                val scale = 1f - (backProgress * 0.05f)
                scaleX = scale
                scaleY = scale
            },
        containerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
        topBar = {
            if (navStack.isAtRoot) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(
                            start = if (onExitRoot != null) 8.dp else 16.dp,
                            end = 16.dp,
                            top = 10.dp,
                            bottom = 8.dp,
                        ),
                ) {
                    if (onExitRoot != null) {
                        IconButton(onClick = onExitRoot) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                contentDescription = "Back",
                                tint = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                    PixelSearchPill(
                        query = searchQuery,
                        onQueryChange = { searchQuery = it },
                        modifier = Modifier.weight(1f),
                    )
                }
            } else {
                TopAppBar(
                    title = {
                        Text(
                            text = resolvedFrame?.title ?: rootTitle,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            fontWeight = FontWeight.Medium,
                        )
                    },
                    navigationIcon = {
                        IconButton(onClick = { navStack = navStack.pop().first }) {
                            Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
                        scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                    ),
                )
            }
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            AnimatedContent(
                targetState = Pair(searchQuery.isNotBlank(), resolvedFrame),
                contentKey = { (searching, frame) -> "$searching:${frame?.id}" },
                transitionSpec = {
                    (fadeIn() + slideInHorizontally { it / 6 }) togetherWith
                        (fadeOut() + slideOutHorizontally { -it / 6 })
                },
                label = "pixel_settings_content",
                modifier = Modifier.weight(1f),
            ) { (searching, activeFrame) ->
                if (searching) {
                    PixelSearchResultsList(
                        results = searchResults,
                        isDark = isDark,
                        onOpenSubPage = { page ->
                            searchQuery = ""
                            navStack = navStack.pushSubPage(page)
                        },
                        onOpenChoice = { activeChoice = it },
                    )
                } else if (activeFrame == null) {
                    LazyColumn(
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 32.dp),
                        verticalArrangement = Arrangement.spacedBy(SettingsSegmentedShapeSpec.GROUP_GAP_DP.dp),
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        val header = schema.accountHeader
                        if (header != null) {
                            item(key = "account_header") {
                                PixelAccountHeaderChip(header = header, isDark = isDark)
                            }
                        }
                        val switcher = schema.deviceSwitcher
                        if (switcher != null && switcher.devices.size > 1) {
                            item(key = "device_switcher") {
                                SettingsDeviceSwitcherBar(deviceSwitcher = switcher, isTv = false)
                            }
                        }
                        val visibleCategories = orderedSections.filter { section ->
                            section.groups.any { group ->
                                group.entries.any { it.isVisibleOn(SettingsFormFactor.PHONE) }
                            }
                        }
                        item(key = "categories_group") {
                            Column(
                                verticalArrangement = Arrangement.spacedBy(SettingsSegmentedShapeSpec.ITEM_GAP_DP.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                visibleCategories.forEachIndexed { index, section ->
                                    PixelCategoryCard(
                                        section = section,
                                        shape = SettingsIconsAndPalette.segmentedShape(index, visibleCategories.size),
                                        isDark = isDark,
                                        onClick = { navStack = navStack.pushSection(section) },
                                    )
                                }
                            }
                        }
                    }
                } else {
                    LazyColumn(
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 32.dp),
                        verticalArrangement = Arrangement.spacedBy(SettingsSegmentedShapeSpec.GROUP_GAP_DP.dp),
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        activeFrame.groups.forEach { group ->
                            val visibleEntries = group.entries.filter { it.isVisibleOn(SettingsFormFactor.PHONE) }
                            if (visibleEntries.isNotEmpty()) {
                                item(key = "group_${activeFrame.id}_${group.id}") {
                                    PixelSegmentedSection(
                                        title = group.title,
                                        entries = visibleEntries,
                                        isDark = isDark,
                                        onOpenSubPage = { page -> navStack = navStack.pushSubPage(page) },
                                        onOpenChoice = { activeChoice = it },
                                    )
                                }
                            }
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

@Composable
private fun PixelSearchPill(
    query: String,
    onQueryChange: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
        modifier = modifier.fillMaxWidth().height(54.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 18.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.Search,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.width(12.dp))
            Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                if (query.isEmpty()) {
                    Text(
                        text = stringResource(R.string.settings_search_hint),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 16.sp,
                    )
                }
                BasicTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(
                        color = MaterialTheme.colorScheme.onSurface,
                        fontSize = 16.sp,
                    ),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (query.isNotEmpty()) {
                IconButton(onClick = { onQueryChange("") }, modifier = Modifier.size(32.dp)) {
                    Icon(Icons.Rounded.Close, contentDescription = "Clear search")
                }
            }
        }
    }
}

@Composable
private fun PixelAccountHeaderChip(
    header: SettingsAccountHeader,
    isDark: Boolean,
) {
    val (bg, tint) = SettingsIconsAndPalette.tintPair(SettingsTone.PRIMARY, isDark)
    val resolvedName = header.displayName.takeIf {
        it.isNotBlank() && !it.equals("Android TV", ignoreCase = true)
    } ?: Build.MODEL?.takeIf { it.isNotBlank() } ?: "Phone"
    val resolvedInitials = if (
        header.displayName.equals("Android TV", ignoreCase = true) || header.initials.isBlank()
    ) {
        resolvedName.take(2).uppercase()
    } else {
        header.initials.take(2).uppercase()
    }
    Surface(
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(28.dp))
            .then(if (header.onClick != null) Modifier.clickable(onClick = header.onClick) else Modifier),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.size(40.dp).clip(CircleShape).background(bg),
            ) {
                Text(resolvedInitials, color = tint, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
            }
            Spacer(Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(resolvedName, fontSize = 16.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                Text(
                    text = "${header.subtitle} · ${header.deviceLabel}",
                    fontSize = 13.5.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            header.badge?.let { badge ->
                Spacer(Modifier.width(10.dp))
                val (badgeBg, badgeTint) = SettingsIconsAndPalette.tintPair(badge.tone, isDark)
                Surface(shape = RoundedCornerShape(999.dp), color = badgeBg) {
                    Text(
                        text = badge.label,
                        color = badgeTint,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    )
                }
            }
        }
    }
}
