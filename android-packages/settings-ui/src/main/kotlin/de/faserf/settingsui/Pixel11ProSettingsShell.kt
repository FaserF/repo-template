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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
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
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException

/**
 * 1:1 Google Pixel 11 Pro Android 16/17 M3 Expressive Settings shell.
 * Edge-to-edge SurfaceContainerLowest, collapsible LargeTopAppBar, persistent search pill,
 * account/device header chip, segmented 28.dp/4.dp rounded card groups with 2.dp gap,
 * and sub-page drill-down with predictive Back gesture support.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Pixel11ProSettingsShell(
    schema: SettingsSchema,
    modifier: Modifier = Modifier,
    rootTitle: String = "Settings",
    isDark: Boolean = true,
    onExitRoot: (() -> Unit)? = null,
) {
    var navStack by remember { mutableStateOf(SettingsNavigationStack()) }
    var searchQuery by remember { mutableStateOf("") }
    var activeChoice by remember { mutableStateOf<SettingsEntry.SingleChoice?>(null) }
    var backProgress by remember { mutableFloatStateOf(0f) }

    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val orderedSections = remember(schema) { schema.orderedForPhone() }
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
            .nestedScroll(scrollBehavior.nestedScrollConnection)
            .graphicsLayer {
                val scale = 1f - (backProgress * 0.05f)
                scaleX = scale
                scaleY = scale
            },
        containerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
        topBar = {
            LargeTopAppBar(
                title = {
                    Text(
                        text = navStack.current?.title ?: rootTitle,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        fontWeight = FontWeight.Normal,
                    )
                },
                navigationIcon = {
                    if (!navStack.isAtRoot || onExitRoot != null) {
                        IconButton(
                            onClick = {
                                if (!navStack.isAtRoot) navStack = navStack.pop().first else onExitRoot?.invoke()
                            },
                        ) {
                            Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                        }
                    }
                },
                colors = TopAppBarDefaults.largeTopAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
                    scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                ),
                scrollBehavior = scrollBehavior,
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            PixelSearchPill(
                query = searchQuery,
                onQueryChange = { searchQuery = it },
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )

            AnimatedContent(
                targetState = Pair(searchQuery.isNotBlank(), navStack.current),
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
                        verticalArrangement = Arrangement.spacedBy(18.dp),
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
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    items(switcher.devices, key = { it.id }) { dev ->
                                        FilterChip(
                                            selected = dev.id == switcher.selectedDeviceId,
                                            onClick = { switcher.onSelectDevice(dev.id) },
                                            label = { Text(if (dev.isLocal) "${dev.name} (This)" else dev.name) },
                                        )
                                    }
                                }
                            }
                        }
                        orderedSections.forEach { section ->
                            val visibleEntries = SettingsSchema.orderEntriesByAvailability(
                                section.groups
                                    .flatMap { it.entries }
                                    .filter { it.isVisibleOn(SettingsFormFactor.PHONE) },
                            )
                            if (visibleEntries.isNotEmpty()) {
                                item(key = "section_${section.id}") {
                                    PixelSegmentedSection(
                                        title = if (section.available) section.title else "${section.title} (${section.unavailableReason ?: "Not detected"})",
                                        entries = visibleEntries,
                                        isDark = isDark,
                                        onOpenSubPage = { page -> navStack = navStack.pushSubPage(page) },
                                        onOpenChoice = { activeChoice = it },
                                    )
                                }
                            }
                        }
                    }
                } else {
                    LazyColumn(
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 32.dp),
                        verticalArrangement = Arrangement.spacedBy(18.dp),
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
        PixelSingleChoiceDialog(
            entry = choice,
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
        modifier = modifier.fillMaxWidth().height(52.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 16.dp),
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
                        text = "Search settings",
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
                modifier = Modifier.size(44.dp).clip(CircleShape).background(bg),
            ) {
                Text(resolvedInitials, color = tint, fontWeight = FontWeight.SemiBold)
            }
            Spacer(Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(resolvedName, fontSize = 16.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                Text(
                    text = "${header.subtitle} · ${header.deviceLabel}",
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            header.badge?.let { badge ->
                val (badgeBg, badgeTint) = SettingsIconsAndPalette.tintPair(badge.tone, isDark)
                Surface(shape = RoundedCornerShape(999.dp), color = badgeBg) {
                    Text(
                        text = badge.label,
                        color = badgeTint,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    )
                }
            }
        }
    }
}
