// SPDX-License-Identifier: MIT
package de.faserf.desktop.shell

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ContextMenuArea
import androidx.compose.foundation.ContextMenuItem
import androidx.compose.foundation.DarkDefaultContextMenuRepresentation
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.LightDefaultContextMenuRepresentation
import androidx.compose.foundation.LocalContextMenuRepresentation
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.ScrollbarStyle
import androidx.compose.foundation.TooltipArea
import androidx.compose.foundation.TooltipPlacement
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp

/**
 * Resolves a theme-aware [ScrollbarStyle] with subtle unhover visibility and a hover-brightened thumb.
 */
fun faserfScrollbarStyle(
    palette: FaserfDesktopPalette,
    thickness: Dp = 6.dp,
    minimalHeight: Dp = 28.dp,
): ScrollbarStyle = ScrollbarStyle(
    minimalHeight = minimalHeight,
    thickness = thickness,
    shape = RoundedCornerShape(thickness / 2),
    hoverDurationMillis = 200,
    unhoverColor = palette.text.copy(alpha = if (palette.isDark) 0.24f else 0.22f),
    hoverColor = palette.text.copy(alpha = if (palette.isDark) 0.56f else 0.48f),
)

/** Composable shortcut using [LocalFaserfPalette] to resolve [ScrollbarStyle]. */
@Composable
fun faserfScrollbarStyle(
    thickness: Dp = 6.dp,
    minimalHeight: Dp = 28.dp,
): ScrollbarStyle = faserfScrollbarStyle(
    palette = LocalFaserfPalette.current,
    thickness = thickness,
    minimalHeight = minimalHeight,
)

/** Resolves high-contrast `(containerColor, contentColor)` for desktop tooltip surfaces. */
internal fun faserfTooltipSurfaceColors(palette: FaserfDesktopPalette): Pair<Color, Color> =
    if (palette.isDark) {
        palette.surfaceElevated.copy(alpha = 0.96f) to palette.text
    } else {
        Color(0xEB1B2029) to Color(0xFFF3F6FA)
    }

/**
 * Vertically scrollable [Column] paired with a visible, theme-aware desktop [VerticalScrollbar].
 * Supports smooth mouse-wheel scrolling via Compose Desktop's native `verticalScroll`.
 */
@Composable
fun FaserfScrollableColumn(
    modifier: Modifier = Modifier,
    scrollState: ScrollState = rememberScrollState(),
    contentPadding: PaddingValues = PaddingValues(0.dp),
    verticalArrangement: Arrangement.Vertical = Arrangement.Top,
    horizontalAlignment: Alignment.Horizontal = Alignment.Start,
    showScrollbar: Boolean = true,
    scrollbarPadding: PaddingValues = PaddingValues(top = 4.dp, bottom = 4.dp, end = 2.dp),
    scrollbarStyle: ScrollbarStyle = faserfScrollbarStyle(),
    content: @Composable ColumnScope.() -> Unit,
) {
    Box(modifier = modifier) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(scrollState)
                .padding(contentPadding),
            verticalArrangement = verticalArrangement,
            horizontalAlignment = horizontalAlignment,
            content = content,
        )
        if (showScrollbar) {
            VerticalScrollbar(
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .fillMaxHeight()
                    .padding(scrollbarPadding),
                adapter = rememberScrollbarAdapter(scrollState),
                style = scrollbarStyle,
            )
        }
    }
}

/**
 * [LazyColumn] paired with a visible, theme-aware desktop [VerticalScrollbar].
 */
@Composable
fun FaserfScrollableLazyColumn(
    modifier: Modifier = Modifier,
    state: LazyListState = rememberLazyListState(),
    contentPadding: PaddingValues = PaddingValues(0.dp),
    reverseLayout: Boolean = false,
    verticalArrangement: Arrangement.Vertical = if (!reverseLayout) Arrangement.Top else Arrangement.Bottom,
    horizontalAlignment: Alignment.Horizontal = Alignment.Start,
    userScrollEnabled: Boolean = true,
    showScrollbar: Boolean = true,
    scrollbarPadding: PaddingValues = PaddingValues(top = 4.dp, bottom = 4.dp, end = 2.dp),
    scrollbarStyle: ScrollbarStyle = faserfScrollbarStyle(),
    content: LazyListScope.() -> Unit,
) {
    Box(modifier = modifier) {
        LazyColumn(
            modifier = Modifier.fillMaxWidth(),
            state = state,
            contentPadding = contentPadding,
            reverseLayout = reverseLayout,
            verticalArrangement = verticalArrangement,
            horizontalAlignment = horizontalAlignment,
            userScrollEnabled = userScrollEnabled,
            content = content,
        )
        if (showScrollbar) {
            VerticalScrollbar(
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .fillMaxHeight()
                    .padding(scrollbarPadding),
                adapter = rememberScrollbarAdapter(state),
                reverseLayout = reverseLayout,
                style = scrollbarStyle,
            )
        }
    }
}

/** Shows the native hand cursor while hovering over interactive desktop controls. */
fun Modifier.faserfPointerHand(): Modifier = pointerHoverIcon(PointerIcon.Hand)

/** Renders a crisp 2.dp keyboard focus ring when [interactionSource] reports focus (e.g. `Tab`). */
fun Modifier.faserfDesktopFocusRing(
    interactionSource: InteractionSource,
    shape: Shape = RoundedCornerShape(10.dp),
): Modifier = composed {
    val focused by interactionSource.collectIsFocusedAsState()
    val palette = LocalFaserfPalette.current
    if (focused) {
        border(width = 2.dp, color = palette.focusRing, shape = shape)
    } else {
        this
    }
}

/**
 * Desktop hover tooltip wrapping [TooltipArea] with a subtle dark/glass surface and hover delay.
 * When [text] is blank, renders [content] directly without an empty popup.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FaserfTooltipBox(
    text: String,
    modifier: Modifier = Modifier,
    delayMillis: Int = 450,
    offset: DpOffset = DpOffset(0.dp, 16.dp),
    content: @Composable () -> Unit,
) {
    if (text.isBlank()) {
        content()
        return
    }
    val palette = LocalFaserfPalette.current
    val (containerColor, contentColor) = faserfTooltipSurfaceColors(palette)
    val borderColor = if (palette.isDark) palette.hairline else Color.White.copy(alpha = 0.14f)

    TooltipArea(
        tooltip = {
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = containerColor,
                contentColor = contentColor,
                border = BorderStroke(1.dp, borderColor),
                shadowElevation = 6.dp,
            ) {
                Text(
                    text = text,
                    style = MaterialTheme.typography.labelSmall,
                    color = contentColor,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                )
            }
        },
        modifier = modifier,
        delayMillis = delayMillis,
        tooltipPlacement = TooltipPlacement.CursorPoint(offset = offset),
        content = content,
    )
}

/**
 * Right-click context menu wrapper around [ContextMenuArea] using theme-aware menu styling.
 * Typical entries: Copy, Open, Refresh, Uninstall, etc.
 */
@Composable
fun FaserfContextMenuArea(
    items: () -> List<ContextMenuItem>,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable () -> Unit,
) {
    val palette = LocalFaserfPalette.current
    val representation = if (palette.isDark) {
        DarkDefaultContextMenuRepresentation
    } else {
        LightDefaultContextMenuRepresentation
    }
    CompositionLocalProvider(LocalContextMenuRepresentation provides representation) {
        if (modifier === Modifier) {
            ContextMenuArea(
                items = items,
                enabled = enabled,
                content = content,
            )
        } else {
            Box(modifier = modifier) {
                ContextMenuArea(
                    items = items,
                    enabled = enabled,
                    content = content,
                )
            }
        }
    }
}
