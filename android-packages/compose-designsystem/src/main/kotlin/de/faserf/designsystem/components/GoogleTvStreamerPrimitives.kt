// SPDX-License-Identifier: MIT
package de.faserf.designsystem.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.designsystem.dpad.ProvideFaserfTvPivotScroll
import de.faserf.designsystem.dpad.faserfFocus
import de.faserf.designsystem.glass.FaserfGlass
import de.faserf.designsystem.tokens.FaserfEcoAccents
import de.faserf.designsystem.tokens.FaserfOledColors
import de.faserf.designsystem.tokens.FaserfTvTokens
import de.faserf.designsystem.tokens.LocalFaserfIsOled

data class TvStreamerTabItem(
    val id: String,
    val label: String,
)

/** Shared TV pill tab-bar metrics and colors reused by [TvStreamerPillTabBar] and `FaserfTvTopPillBar`. */
internal object FaserfTvPillDefaults {
    val Shape = CircleShape
    val Height = 44.dp
    val Spacing = 10.dp
    val HorizontalPadding = 18.dp
    val VerticalPadding = 9.dp
}

@Immutable
internal data class FaserfTvPillPalette(
    val background: Color,
    val foreground: Color,
    val border: Color,
)

internal fun resolveTvPillPalette(
    selected: Boolean,
    focused: Boolean,
    colorScheme: ColorScheme,
    isOled: Boolean,
): FaserfTvPillPalette = when {
    focused -> FaserfTvPillPalette(
        background = if (isOled) colorScheme.onSurface else colorScheme.primaryContainer,
        foreground = if (isOled) colorScheme.surface else colorScheme.onPrimaryContainer,
        border = if (isOled) colorScheme.onSurface else colorScheme.primary,
    )
    selected -> FaserfTvPillPalette(
        background = colorScheme.primaryContainer.copy(alpha = if (isOled) 0.34f else 0.78f),
        foreground = colorScheme.onPrimaryContainer,
        border = colorScheme.primary.copy(alpha = if (isOled) 0.72f else 0.60f),
    )
    else -> FaserfTvPillPalette(
        background = if (isOled) colorScheme.surfaceContainerLow else colorScheme.surfaceContainerHigh.copy(alpha = 0.56f),
        foreground = colorScheme.onSurfaceVariant,
        border = colorScheme.outlineVariant.copy(alpha = if (isOled) 0.55f else 0.35f),
    )
}

/**
 * Pure-Foundation + M3-token Google TV Streamer building blocks shared across TV media/hub screens
 * (zero `androidx.tv.material3` conflict; honors Light, Dark, and OLED Zero-Glow tokens).
 */
@Composable
fun TvStreamerAmbientBackdrop(
    accentColor: Color = FaserfEcoAccents.App.accent,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    val isOled = LocalFaserfIsOled.current
    val colorScheme = MaterialTheme.colorScheme
    val backgroundModifier = if (isOled) {
        Modifier.background(FaserfOledColors.Bg)
    } else {
        Modifier.background(
            Brush.radialGradient(
                colors = listOf(
                    accentColor.copy(alpha = 0.16f),
                    colorScheme.surfaceContainerLowest,
                    colorScheme.background,
                ),
                center = Offset(240f, 120f),
                radius = 1200f,
            ),
        )
    }
    Box(
        modifier = modifier
            .fillMaxSize()
            .then(backgroundModifier),
        content = content,
    )
}

@Composable
fun TvStreamerCategoryHeader(
    title: String,
    subtitle: String = "",
    statusPill: String? = null,
    accentColor: Color = FaserfEcoAccents.App.accentTextDark,
    modifier: Modifier = Modifier,
    trailingContent: (@Composable () -> Unit)? = null,
) {
    val colorScheme = MaterialTheme.colorScheme
    val isOled = LocalFaserfIsOled.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                BasicText(
                    text = title,
                    style = TextStyle(color = colorScheme.onSurface, fontSize = 26.sp, fontWeight = FontWeight.SemiBold),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!statusPill.isNullOrBlank()) {
                    Box(
                        modifier = Modifier
                            .clip(FaserfTvPillDefaults.Shape)
                            .background(if (isOled) colorScheme.surfaceContainerLow else accentColor.copy(alpha = 0.20f))
                            .border(
                                width = if (isOled) 1.dp else 0.dp,
                                color = if (isOled) colorScheme.outline else Color.Transparent,
                                shape = FaserfTvPillDefaults.Shape,
                            )
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                    ) {
                        BasicText(
                            text = statusPill,
                            style = TextStyle(color = accentColor, fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
                            maxLines = 1,
                        )
                    }
                }
            }
            if (subtitle.isNotBlank()) {
                BasicText(
                    text = subtitle,
                    style = TextStyle(color = colorScheme.onSurfaceVariant, fontSize = 13.sp),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        trailingContent?.invoke()
    }
}

@Composable
fun TvStreamerPillTabBar(
    tabs: List<TvStreamerTabItem>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    firstTabFocusRequester: FocusRequester? = null,
) {
    val colorScheme = MaterialTheme.colorScheme
    val isOled = LocalFaserfIsOled.current
    ProvideFaserfTvPivotScroll {
        LazyRow(
            contentPadding = PaddingValues(horizontal = 2.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(FaserfTvPillDefaults.Spacing),
            modifier = modifier.fillMaxWidth(),
        ) {
            itemsIndexed(tabs, key = { _, t -> t.id }) { idx, tab ->
                var focused by remember { mutableStateOf(false) }
                val selected = idx == selectedIndex
                val palette = resolveTvPillPalette(
                    selected = selected,
                    focused = focused,
                    colorScheme = colorScheme,
                    isOled = isOled,
                )
                Box(
                    modifier = Modifier
                        .then(if (idx == 0 && firstTabFocusRequester != null) Modifier.focusRequester(firstTabFocusRequester) else Modifier)
                        .clip(FaserfTvPillDefaults.Shape)
                        .background(palette.background, FaserfTvPillDefaults.Shape)
                        .border(
                            width = if (focused) FaserfTvTokens.FocusBorderDp.dp else 1.dp,
                            color = palette.border,
                            shape = FaserfTvPillDefaults.Shape,
                        )
                        .faserfFocus(
                            shape = FaserfTvPillDefaults.Shape,
                            accent = colorScheme.primary,
                            borderWidth = FaserfTvTokens.FocusRingWidthDp.dp,
                            focusedScale = FaserfTvTokens.FocusScale,
                            onFocusChange = { focused = it },
                        )
                        .clickable { onSelect(idx) }
                        .padding(
                            horizontal = FaserfTvPillDefaults.HorizontalPadding,
                            vertical = FaserfTvPillDefaults.VerticalPadding,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    BasicText(
                        text = tab.label,
                        style = TextStyle(
                            color = palette.foreground,
                            fontSize = 13.sp,
                            fontWeight = if (selected || focused) FontWeight.SemiBold else FontWeight.Medium,
                        ),
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
fun TvStreamerHeroCard(
    eyebrow: String,
    title: String,
    subtitle: String,
    accentColor: Color = FaserfEcoAccents.App.accent,
    primaryLabel: String,
    onPrimary: () -> Unit,
    secondaryLabel: String? = null,
    onSecondary: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val colorScheme = MaterialTheme.colorScheme
    val isOled = LocalFaserfIsOled.current
    val shape = RoundedCornerShape(FaserfGlass.RadiusXl)
    val bgModifier = if (isOled) {
        Modifier.background(FaserfOledColors.Surface)
    } else {
        Modifier.background(
            Brush.horizontalGradient(
                listOf(accentColor.copy(alpha = 0.22f), colorScheme.surfaceContainerHigh.copy(alpha = 0.90f)),
            ),
        )
    }
    Column(
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .then(bgModifier)
            .border(1.dp, colorScheme.outlineVariant, shape)
            .padding(horizontal = 24.dp, vertical = 20.dp),
    ) {
        if (eyebrow.isNotBlank()) {
            BasicText(
                text = eyebrow.uppercase(),
                style = TextStyle(color = accentColor, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp),
            )
        }
        BasicText(
            text = title,
            style = TextStyle(color = colorScheme.onSurface, fontSize = 24.sp, fontWeight = FontWeight.SemiBold),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (subtitle.isNotBlank()) {
            BasicText(
                text = subtitle,
                style = TextStyle(color = colorScheme.onSurfaceVariant, fontSize = 14.sp),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.height(4.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            TvHeroButton(primaryLabel, primary = true, onClick = onPrimary)
            if (!secondaryLabel.isNullOrBlank() && onSecondary != null) {
                TvHeroButton(secondaryLabel, primary = false, onClick = onSecondary)
            }
        }
    }
}

@Composable
private fun TvHeroButton(label: String, primary: Boolean, onClick: () -> Unit) {
    val colorScheme = MaterialTheme.colorScheme
    val isOled = LocalFaserfIsOled.current
    var focused by remember { mutableStateOf(false) }
    val palette = resolveTvPillPalette(
        selected = primary,
        focused = focused,
        colorScheme = colorScheme,
        isOled = isOled,
    )
    Box(
        modifier = Modifier
            .clip(FaserfTvPillDefaults.Shape)
            .background(palette.background, FaserfTvPillDefaults.Shape)
            .border(
                width = if (focused) FaserfTvTokens.FocusBorderDp.dp else 1.dp,
                color = palette.border,
                shape = FaserfTvPillDefaults.Shape,
            )
            .faserfFocus(
                shape = FaserfTvPillDefaults.Shape,
                accent = colorScheme.primary,
                borderWidth = FaserfTvTokens.FocusRingWidthDp.dp,
                focusedScale = FaserfTvTokens.FocusScale,
                onFocusChange = { focused = it },
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 10.dp),
    ) {
        BasicText(
            text = label,
            style = TextStyle(color = palette.foreground, fontSize = 13.sp, fontWeight = FontWeight.SemiBold),
            maxLines = 1,
        )
    }
}
