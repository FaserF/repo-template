// SPDX-License-Identifier: MIT
package de.faserf.designsystem.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.designsystem.dpad.faserfFocus

/**
 * Horizontally scrollable single-row chip strip preventing vertical character crushing
 * on narrow phones and keeping D-Pad focus crisp on Android TV.
 */
@Composable
fun FaserfScrollableChipBar(
    isTv: Boolean = false,
    modifier: Modifier = Modifier,
    horizontalPadding: Dp = if (isTv) 44.dp else 16.dp,
    verticalPadding: Dp = 6.dp,
    spacing: Dp = 8.dp,
    content: LazyListScope.() -> Unit,
) {
    LazyRow(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = horizontalPadding, vertical = verticalPadding),
        horizontalArrangement = Arrangement.spacedBy(spacing),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

/** Single-line non-wrapping [FilterChip] with optional TV focus ring. */
@Composable
fun FaserfSingleLineFilterChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    isTv: Boolean = false,
    accentColor: Color = MaterialTheme.colorScheme.primary,
    leadingIcon: (@Composable () -> Unit)? = null,
) {
    val shape = RoundedCornerShape(999.dp)
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = {
            Text(
                text = label,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
                fontSize = if (isTv) 13.sp else 12.5.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            )
        },
        leadingIcon = leadingIcon,
        shape = shape,
        colors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = accentColor.copy(alpha = 0.24f),
            selectedLabelColor = MaterialTheme.colorScheme.onSurface,
        ),
        modifier = modifier.let {
            if (isTv) it.faserfFocus(shape, accent = accentColor, borderWidth = 2.dp, focusedScale = 1.04f) else it
        },
    )
}
