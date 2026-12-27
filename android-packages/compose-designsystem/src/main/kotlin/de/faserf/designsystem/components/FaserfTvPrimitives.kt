// SPDX-License-Identifier: MIT
package de.faserf.designsystem.components

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import de.faserf.designsystem.tokens.FaserfEcoAccents

/** Brand-clean v12.3 TV ambient backdrop wrapper preserving binary compatibility. */
@Composable
fun FaserfTvAmbientBackdrop(
    accentColor: Color = FaserfEcoAccents.App.accent,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) = TvStreamerAmbientBackdrop(
    accentColor = accentColor,
    modifier = modifier,
    content = content,
)

/** Brand-clean v12.3 TV category header wrapper preserving binary compatibility. */
@Composable
fun FaserfTvCategoryHeader(
    title: String,
    subtitle: String = "",
    statusPill: String? = null,
    accentColor: Color = FaserfEcoAccents.App.accentTextDark,
    modifier: Modifier = Modifier,
    trailingContent: (@Composable () -> Unit)? = null,
) = TvStreamerCategoryHeader(
    title = title,
    subtitle = subtitle,
    statusPill = statusPill,
    accentColor = accentColor,
    modifier = modifier,
    trailingContent = trailingContent,
)

/** Brand-clean v12.3 TV pill tab bar wrapper preserving binary compatibility. */
@Composable
fun FaserfTvPillTabBar(
    tabs: List<TvStreamerTabItem>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    firstTabFocusRequester: FocusRequester? = null,
) = TvStreamerPillTabBar(
    tabs = tabs,
    selectedIndex = selectedIndex,
    onSelect = onSelect,
    modifier = modifier,
    firstTabFocusRequester = firstTabFocusRequester,
)

/** Brand-clean v12.3 TV hero card wrapper preserving binary compatibility. */
@Composable
fun FaserfTvHeroCard(
    eyebrow: String,
    title: String,
    subtitle: String,
    accentColor: Color = FaserfEcoAccents.App.accent,
    primaryLabel: String,
    onPrimary: () -> Unit,
    secondaryLabel: String? = null,
    onSecondary: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) = TvStreamerHeroCard(
    eyebrow = eyebrow,
    title = title,
    subtitle = subtitle,
    accentColor = accentColor,
    primaryLabel = primaryLabel,
    onPrimary = onPrimary,
    secondaryLabel = secondaryLabel,
    onSecondary = onSecondary,
    modifier = modifier,
)
