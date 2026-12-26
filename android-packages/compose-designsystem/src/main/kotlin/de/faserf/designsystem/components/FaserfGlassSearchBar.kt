// SPDX-License-Identifier: MIT
package de.faserf.designsystem.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.designsystem.tokens.LocalFaserfIsDark
import de.faserf.designsystem.tokens.LocalFaserfIsOled

private val SearchPillShape = RoundedCornerShape(999.dp)
private const val SEARCH_BORDER_ANIM_MS = 160
val FaserfSearchBarHeight = 48.dp

/**
 * Single centralized Liquid Glass search pill for Home QSB, App Drawer, Universal Search,
 * Discover, Store, Updater, Media, and Streaming screens.
 */
@Composable
fun FaserfGlassSearchBar(
    query: String,
    onQueryChange: (String) -> Unit,
    onSubmit: () -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    isLoading: Boolean = false,
    accentColor: Color = MaterialTheme.colorScheme.primary,
    readOnly: Boolean = false,
    onClick: (() -> Unit)? = null,
    onClearOrClose: (() -> Unit)? = null,
    focusRequester: FocusRequester? = null,
    inputTestTag: String? = null,
    clearTestTag: String? = null,
    leadingIcon: (@Composable () -> Unit)? = null,
    trailingActions: @Composable RowScope.() -> Unit = {},
) {
    val isDark = LocalFaserfIsDark.current
    val isOled = LocalFaserfIsOled.current
    val bgColor = when {
        isDark && isOled -> Color(0xFF0E131D)
        isDark -> Color(0xCC1A2233)
        else -> MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.88f)
    }
    val unfocusedBorder = if (isDark) Color.White.copy(alpha = 0.18f) else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
    val textColor = if (isDark) Color.White else MaterialTheme.colorScheme.onSurface
    val placeholderColor = if (isDark) Color.White.copy(alpha = 0.58f) else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f)
    val leadingTint = if (isDark) Color.White.copy(alpha = 0.76f) else MaterialTheme.colorScheme.onSurfaceVariant
    val clearTint = if (isDark) Color.White.copy(alpha = 0.82f) else MaterialTheme.colorScheme.onSurfaceVariant

    var isFocused by remember { mutableStateOf(false) }
    val borderColor by animateColorAsState(
        targetValue = if (isFocused) accentColor.copy(alpha = 0.85f) else unfocusedBorder,
        animationSpec = tween(durationMillis = SEARCH_BORDER_ANIM_MS),
        label = "glass_search_border",
    )

    val containerModifier = Modifier
        .fillMaxWidth()
        .height(FaserfSearchBarHeight)
        .clip(SearchPillShape)
        .background(bgColor, SearchPillShape)
        .border(width = 1.dp, color = borderColor, shape = SearchPillShape)
        .let { m -> if (onClick != null) m.clickable(onClick = onClick) else m }
        .padding(start = 16.dp, end = 6.dp)

    val innerContent: @Composable (innerTextField: (@Composable () -> Unit)?) -> Unit = { innerTextField ->
        Row(
            modifier = containerModifier,
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            when {
                isLoading -> Box(modifier = Modifier.size(20.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = accentColor)
                }
                leadingIcon != null -> leadingIcon()
                else -> Icon(
                    imageVector = Icons.Default.Search,
                    contentDescription = null,
                    tint = if (isFocused) accentColor else leadingTint,
                    modifier = Modifier.size(20.dp),
                )
            }
            Box(
                modifier = Modifier.weight(1f),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (innerTextField == null) {
                    BasicText(
                        text = if (query.isEmpty()) placeholder else query,
                        style = TextStyle(color = if (query.isEmpty()) placeholderColor else textColor, fontSize = 15.sp),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                } else {
                    if (query.isEmpty()) {
                        BasicText(
                            text = placeholder,
                            style = TextStyle(color = placeholderColor, fontSize = 15.sp),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    innerTextField()
                }
            }
            trailingActions()
            val showClear = query.isNotEmpty() || onClearOrClose != null
            if (showClear && !isLoading) {
                val clearModifier = Modifier
                    .size(36.dp)
                    .let { m -> if (clearTestTag != null) m.testTag(clearTestTag) else m }
                IconButton(
                    onClick = {
                        if (query.isNotEmpty()) onQueryChange("") else onClearOrClose?.invoke()
                    },
                    modifier = clearModifier,
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = if (query.isNotEmpty()) "Clear search" else "Close search",
                        tint = clearTint,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }
    }

    if (readOnly || onClick != null) {
        Box(modifier = modifier.fillMaxWidth()) {
            innerContent(null)
        }
    } else {
        BasicTextField(
            value = query,
            onValueChange = onQueryChange,
            singleLine = true,
            textStyle = TextStyle(color = textColor, fontSize = 15.sp),
            cursorBrush = SolidColor(accentColor),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { onSubmit() }),
            modifier = modifier
                .fillMaxWidth()
                .height(FaserfSearchBarHeight)
                .let { m -> if (focusRequester != null) m.focusRequester(focusRequester) else m }
                .let { m -> if (inputTestTag != null) m.testTag(inputTestTag) else m }
                .onFocusChanged { focusState -> isFocused = focusState.isFocused },
            decorationBox = { inner -> innerContent(inner) },
        )
    }
}
