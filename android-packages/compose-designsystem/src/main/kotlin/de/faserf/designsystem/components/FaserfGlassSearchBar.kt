// SPDX-License-Identifier: MIT
package de.faserf.designsystem.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import android.view.HapticFeedbackConstants
import androidx.compose.ui.platform.LocalView
import de.faserf.designsystem.motion.EmptyBackspaceImeInterceptor
import de.faserf.designsystem.motion.emptyBackspaceKeyDetector
import de.faserf.designsystem.motion.rejectShake
import de.faserf.designsystem.motion.rememberEffectiveMotionMode
import de.faserf.designsystem.motion.rememberRejectShakeState
import de.faserf.tokens.FaserfMotionMode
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
val FaserfSearchBarHeight = 52.dp

/**
 * Single centralized Material 3 Expressive translucent search pill for Home QSB,
 * App Drawer, Universal Search, Discover, Store, Updater, Media, and Streaming screens.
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
    onRejectFeedback: (() -> Unit)? = null,
    enableEmptyBackspaceShake: Boolean = true,
    trailingActions: @Composable RowScope.() -> Unit = {},
) {
    val view = LocalView.current
    val motionMode = rememberEffectiveMotionMode()
    val shakeState = rememberRejectShakeState()
    val triggerReject: () -> Unit = {
        shakeState.trigger(motionMode)
        if (onRejectFeedback != null) {
            onRejectFeedback()
        } else {
            view.performHapticFeedback(HapticFeedbackConstants.REJECT)
        }
    }
    val isDark = LocalFaserfIsDark.current
    val isOled = LocalFaserfIsOled.current
    val scheme = MaterialTheme.colorScheme
    val bgColor = when {
        isDark && isOled -> scheme.surfaceContainerLow
        isDark -> scheme.surfaceContainerHigh.copy(alpha = 0.90f)
        else -> scheme.surfaceContainerHigh.copy(alpha = 0.92f)
    }
    val unfocusedBorder = scheme.outlineVariant.copy(alpha = if (isDark && isOled) 0.36f else 0.24f)
    val textColor = scheme.onSurface
    val placeholderColor = scheme.onSurfaceVariant.copy(alpha = 0.80f)
    val leadingTint = scheme.onSurfaceVariant
    val clearTint = scheme.onSurfaceVariant

    var isFocused by remember { mutableStateOf(false) }
    val borderColor by animateColorAsState(
        targetValue = if (isFocused) accentColor.copy(alpha = 0.85f) else unfocusedBorder,
        animationSpec = tween(durationMillis = SEARCH_BORDER_ANIM_MS),
        label = "glass_search_border",
    )

    val containerModifier = Modifier
        .fillMaxWidth()
        .height(FaserfSearchBarHeight)
        .rejectShake(shakeState, motionMode)
        .clip(SearchPillShape)
        .background(bgColor, SearchPillShape)
        .border(width = 1.dp, color = borderColor, shape = SearchPillShape)
        .padding(start = 16.dp, end = 6.dp)

    val innerContent: @Composable (innerTextField: (@Composable () -> Unit)?) -> Unit = { innerTextField ->
        Row(
            modifier = containerModifier,
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .height(FaserfSearchBarHeight)
                    .let { m -> if (onClick != null) m.clickable(onClick = onClick) else m },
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
            }
            trailingActions()
            val showClear = query.isNotEmpty() || onClearOrClose != null
            val functional = FaserfMotionMode.allowsFunctionalFeedback(motionMode)
            AnimatedVisibility(
                visible = showClear && !isLoading,
                enter = if (!functional) fadeIn(snap()) else scaleIn(spring(dampingRatio = 0.60f, stiffness = 620f), initialScale = 0.55f) + fadeIn(tween(110)),
                exit = if (!functional) fadeOut(snap()) else scaleOut(tween(100), targetScale = 0.55f) + fadeOut(tween(100)),
            ) {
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
        val textFieldContent: @Composable () -> Unit = {
            BasicTextField(
                value = query,
                onValueChange = onQueryChange,
                singleLine = true,
                textStyle = TextStyle(color = textColor, fontSize = 15.sp),
                cursorBrush = SolidColor(accentColor),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(
                    onSearch = {
                        if (query.isBlank() && enableEmptyBackspaceShake) triggerReject()
                        else onSubmit()
                    },
                ),
                modifier = modifier
                    .fillMaxWidth()
                    .height(FaserfSearchBarHeight)
                    .let { m -> if (focusRequester != null) m.focusRequester(focusRequester) else m }
                    .let { m -> if (inputTestTag != null) m.testTag(inputTestTag) else m }
                    .let { m ->
                        if (enableEmptyBackspaceShake) {
                            m.emptyBackspaceKeyDetector(
                                isEmpty = { query.isEmpty() },
                                onEmptyBackspace = triggerReject,
                            )
                        } else m
                    }
                    .onFocusChanged { focusState -> isFocused = focusState.isFocused },
                decorationBox = { inner -> innerContent(inner) },
            )
        }
        if (enableEmptyBackspaceShake) {
            EmptyBackspaceImeInterceptor(
                isEmpty = { query.isEmpty() },
                onEmptyBackspace = triggerReject,
                content = textFieldContent,
            )
        } else {
            textFieldContent()
        }
    }
}
