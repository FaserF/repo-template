// SPDX-License-Identifier: MIT
package de.faserf.tvui

import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** Right-side sliding TV drawer matching `docs/screenshots/settings.png` (320.dp, dark surface). */
@Composable
fun TvPanel(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    focusKey: Any = title,
    preferredFocus: FocusRequester? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val scroll = rememberScrollState()
    LaunchedEffect(title) { scroll.scrollTo(0) }
    TvPanelShell(title, onBack, focusKey, preferredFocus, modifier) {
        Column(
            modifier = Modifier.fillMaxWidth().weight(1f).verticalScroll(scroll).padding(TvLayout.PanelContentPadding),
            verticalArrangement = Arrangement.spacedBy(4.dp),
            content = content,
        )
    }
}

@Composable
fun TvLazyPanel(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    focusKey: Any = title,
    content: LazyListScope.() -> Unit,
) {
    val scroll = rememberLazyListState()
    LaunchedEffect(title) { scroll.scrollToItem(0) }
    TvPanelShell(title, onBack, focusKey, modifier = modifier) {
        LazyColumn(
            modifier = Modifier.fillMaxWidth().weight(1f),
            state = scroll,
            contentPadding = PaddingValues(TvLayout.PanelContentPadding),
            verticalArrangement = Arrangement.spacedBy(4.dp),
            content = content,
        )
    }
}

@Composable
private fun TvPanelShell(
    title: String,
    onBack: () -> Unit,
    focusKey: Any,
    preferredFocus: FocusRequester? = null,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val bridge = LocalTvPlatformBridge.current
    val initialFocus = remember { FocusRequester() }
    var focusPending by remember(title, focusKey) { mutableStateOf(true) }
    LaunchedEffect(title, focusKey, focusPending) {
        if (focusPending) {
            withFrameNanos { }
            val ok = preferredFocus != null && runCatching { preferredFocus.requestFocus() }.isSuccess
            if (!ok) runCatching { initialFocus.requestFocus() }
            focusPending = false
        }
    }
    bridge.BackHandler(enabled = true, onBack = onBack)
    Column(
        modifier = modifier
            .width(TvLayout.PanelWidth)
            .fillMaxHeight()
            .background(TvColors.Background.copy(alpha = 0.96f))
            .padding(horizontal = TvLayout.PanelPadding, vertical = TvLayout.SafeVertical)
            .focusRequester(initialFocus)
            .focusGroup(),
        verticalArrangement = Arrangement.spacedBy(TvLayout.SectionGap),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            color = TvColors.Foreground,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = TvLayout.PanelHeadingInset),
        )
        content()
    }
}

/** Pill-white focused settings row matching `docs/screenshots/settings.png` 1:1. */
@Composable
fun TvSettingRow(
    title: String,
    subtitle: String? = null,
    icon: ImageVector? = null,
    trailingText: String? = null,
    showChevron: Boolean = false,
    selected: Boolean = false,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val minH = if (subtitle.isNullOrBlank()) TvLayout.RowHeight else TvLayout.TwoLineRowHeight
    TvFocusSurface(
        onClick = onClick,
        shape = RoundedCornerShape(TvLayout.RowRadius),
        containerColor = Color.Transparent,
        focusedScale = 1.02f,
        focusedBorderWidth = 0.dp,
        modifier = modifier.fillMaxWidth().heightIn(min = minH),
    ) { isFocused ->
        val fg = LocalContentColor.current
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = TvLayout.RowHorizontalPadding, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(TvLayout.Gap),
        ) {
            if (icon != null) {
                Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(TvLayout.RowIconSize))
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyLarge.copy(fontWeight = if (isFocused) FontWeight.SemiBold else FontWeight.Medium),
                    color = fg,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = fg.copy(alpha = if (isFocused) 0.78f else 0.65f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (!trailingText.isNullOrBlank()) {
                Text(trailingText, style = MaterialTheme.typography.labelMedium, color = fg.copy(alpha = 0.8f))
            }
            if (selected) {
                Icon(Icons.Default.Check, contentDescription = null, tint = fg, modifier = Modifier.size(16.dp))
            } else if (showChevron) {
                Icon(Icons.Default.ChevronRight, contentDescription = null, tint = fg.copy(alpha = 0.7f), modifier = Modifier.size(18.dp))
            }
        }
    }
}

@Composable
fun TvToggleRow(
    title: String,
    subtitle: String? = null,
    checked: Boolean,
    icon: ImageVector? = null,
    onCheckedChange: (Boolean) -> Unit,
) {
    val minH = if (subtitle.isNullOrBlank()) TvLayout.RowHeight else TvLayout.TwoLineRowHeight
    TvFocusSurface(
        onClick = { onCheckedChange(!checked) },
        shape = RoundedCornerShape(TvLayout.RowRadius),
        containerColor = Color.Transparent,
        focusedScale = 1.02f,
        focusedBorderWidth = 0.dp,
        modifier = Modifier.fillMaxWidth().heightIn(min = minH),
    ) { isFocused ->
        val fg = LocalContentColor.current
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = TvLayout.RowHorizontalPadding, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(TvLayout.Gap),
        ) {
            if (icon != null) {
                Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(TvLayout.RowIconSize))
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.bodyLarge, color = fg, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = fg.copy(alpha = if (isFocused) 0.78f else 0.65f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Switch(checked = checked, onCheckedChange = null)
        }
    }
}

@Composable
fun TvSectionHeader(text: String, modifier: Modifier = Modifier) {
    Box(modifier = modifier.padding(start = TvLayout.PanelHeadingInset, top = 8.dp, bottom = 2.dp)) {
        Text(
            text = text.uppercase(),
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
            color = TvColors.Secondary,
        )
    }
    Spacer(Modifier.size(2.dp))
}
