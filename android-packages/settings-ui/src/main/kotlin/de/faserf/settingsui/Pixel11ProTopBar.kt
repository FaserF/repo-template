// SPDX-License-Identifier: MIT
package de.faserf.settingsui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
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
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun Pixel11ProTopBar(
    isAtRoot: Boolean,
    hasFullBleedSlot: Boolean,
    rootTitle: String,
    frameTitle: String?,
    searchQuery: String,
    searchBarVisible: Boolean,
    subPageSearchOpen: Boolean,
    accountHeader: SettingsAccountHeader?,
    isDark: Boolean,
    subBarBehavior: TopAppBarScrollBehavior,
    onExitRoot: (() -> Unit)?,
    onNavigateBack: () -> Unit,
    onToggleSubPageSearch: () -> Unit,
    onQueryChange: (String) -> Unit,
    onDismissSubPageSearch: () -> Unit,
) {
    val barColors = TopAppBarDefaults.topAppBarColors(
        containerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
        scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    )
    val showSearchPill = if (isAtRoot) {
        searchQuery.isNotEmpty() || searchBarVisible
    } else {
        subPageSearchOpen || searchQuery.isNotEmpty()
    }
    Column(modifier = Modifier.fillMaxWidth()) {
        when {
            isAtRoot -> {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 4.dp),
                ) {
                    if (searchQuery.isEmpty()) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                        ) {
                            if (onExitRoot != null) {
                                IconButton(onClick = onExitRoot, modifier = Modifier.size(36.dp)) {
                                    Icon(
                                        Icons.AutoMirrored.Rounded.ArrowBack,
                                        contentDescription = "Back",
                                        tint = MaterialTheme.colorScheme.onSurface,
                                    )
                                }
                                Spacer(Modifier.width(4.dp))
                            }
                            Text(
                                text = rootTitle,
                                fontSize = 32.sp,
                                lineHeight = 38.sp,
                                fontWeight = FontWeight.Normal,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
            hasFullBleedSlot -> {
                TopAppBar(
                    title = {
                        Text(
                            text = frameTitle ?: rootTitle,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            fontWeight = FontWeight.Normal,
                        )
                    },
                    navigationIcon = {
                        IconButton(onClick = onNavigateBack) {
                            Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                        }
                    },
                    actions = {
                        IconButton(onClick = onToggleSubPageSearch) {
                            Icon(
                                imageVector = if (subPageSearchOpen || searchQuery.isNotEmpty()) Icons.Rounded.Close else Icons.Rounded.Search,
                                contentDescription = if (subPageSearchOpen || searchQuery.isNotEmpty()) "Close search" else "Search settings",
                            )
                        }
                    },
                    colors = barColors,
                )
            }
            else -> {
                LargeTopAppBar(
                    title = {
                        Text(
                            text = frameTitle ?: rootTitle,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            fontWeight = FontWeight.Normal,
                        )
                    },
                    navigationIcon = {
                        IconButton(onClick = onNavigateBack) {
                            Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                        }
                    },
                    actions = {
                        IconButton(onClick = onToggleSubPageSearch) {
                            Icon(
                                imageVector = if (subPageSearchOpen || searchQuery.isNotEmpty()) Icons.Rounded.Close else Icons.Rounded.Search,
                                contentDescription = if (subPageSearchOpen || searchQuery.isNotEmpty()) "Close search" else "Search settings",
                            )
                        }
                    },
                    scrollBehavior = subBarBehavior,
                    colors = barColors,
                )
            }
        }
        AnimatedVisibility(
            visible = showSearchPill,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut(),
        ) {
            PixelSearchPill(
                query = searchQuery,
                onQueryChange = onQueryChange,
                accountHeader = if (isAtRoot) accountHeader else null,
                showDismissWhenEmpty = !isAtRoot,
                onDismiss = onDismissSubPageSearch,
                isDark = isDark,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
            )
        }
    }
}

@Composable
internal fun PixelSearchPill(
    query: String,
    onQueryChange: (String) -> Unit,
    accountHeader: SettingsAccountHeader?,
    isDark: Boolean,
    modifier: Modifier = Modifier,
    showDismissWhenEmpty: Boolean = false,
    onDismiss: (() -> Unit)? = null,
) {
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = modifier.fillMaxWidth().height(52.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(start = 16.dp, end = 8.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.Search,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
            Spacer(Modifier.width(12.dp))
            Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                if (query.isEmpty()) {
                    Text(
                        text = stringResource(R.string.settings_search_hint),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 15.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                BasicTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(
                        color = MaterialTheme.colorScheme.onSurface,
                        fontSize = 15.5.sp,
                    ),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (query.isNotEmpty() || showDismissWhenEmpty) {
                IconButton(
                    onClick = {
                        if (query.isNotEmpty()) onQueryChange("") else onDismiss?.invoke()
                    },
                    modifier = Modifier.size(34.dp),
                ) {
                    Icon(Icons.Rounded.Close, contentDescription = "Clear search", modifier = Modifier.size(18.dp))
                }
            } else if (accountHeader != null) {
                val (bg, tint) = SettingsIconsAndPalette.tintPair(SettingsTone.PRIMARY, isDark)
                val initials = accountHeader.initials.takeIf { it.isNotBlank() }?.take(2)?.uppercase()
                    ?: accountHeader.displayName.take(2).uppercase().ifBlank { "FX" }
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(bg)
                        .then(if (accountHeader.onClick != null) Modifier.clickable(onClick = accountHeader.onClick) else Modifier),
                ) {
                    Text(initials, color = tint, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                }
            }
        }
    }
}
