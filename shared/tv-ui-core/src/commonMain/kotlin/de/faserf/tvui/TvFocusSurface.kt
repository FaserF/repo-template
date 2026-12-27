// SPDX-License-Identifier: MIT
package de.faserf.tvui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex

/**
 * Zero-FBO 10-ft focus surface matching Android TV `TvFocusSurface`:
 * unfocused cards carry zero `graphicsLayer`/`zIndex`/`border`; only the focused
 * item scales cleanly to `1.06f` with a crisp white ring and elevated zIndex.
 */
@Composable
fun TvFocusSurface(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    onFocusChanged: ((Boolean) -> Unit)? = null,
    shape: Shape = RoundedCornerShape(TvLayout.CardRadius),
    interactionSource: MutableInteractionSource? = null,
    containerColor: Color = TvColors.Surface,
    focusedContainerColor: Color = TvColors.FocusBackground,
    focusedContentColor: Color = TvColors.FocusForeground,
    unfocusedContentColor: Color = TvColors.Foreground,
    focusedScale: Float = 1.06f,
    focusedBorderColor: Color = TvColors.FocusBackground,
    focusedBorderWidth: Dp = 2.dp,
    enabled: Boolean = true,
    content: @Composable BoxScope.(Boolean) -> Unit,
) {
    val bridge = LocalTvPlatformBridge.current
    val interactions = interactionSource ?: remember { MutableInteractionSource() }
    var isFocused by remember { mutableStateOf(false) }
    val bgColor = if (isFocused) focusedContainerColor else containerColor
    val fgColor = if (isFocused) focusedContentColor else unfocusedContentColor

    val keyMod = if (enabled) {
        Modifier.onPreviewKeyEvent { ev ->
            val isConfirm = ev.key == Key.DirectionCenter || ev.key == Key.Enter || ev.key == Key.NumPadEnter
            if (!isConfirm) return@onPreviewKeyEvent false
            if (ev.type == KeyEventType.KeyUp) {
                bridge.onNavigationTick()
                onClick()
                true
            } else if (ev.type == KeyEventType.KeyDown && ev.key == Key.DirectionCenter && onLongClick != null) {
                false
            } else {
                ev.type == KeyEventType.KeyDown
            }
        }
    } else {
        Modifier
    }

    val focusMod = modifier
        .let { m ->
            if (isFocused) {
                m.zIndex(10f)
                    .graphicsLayer {
                        scaleX = focusedScale
                        scaleY = focusedScale
                    }
                    .clip(shape)
                    .background(bgColor)
                    .border(focusedBorderWidth, focusedBorderColor, shape)
            } else {
                m.clip(shape).background(bgColor)
            }
        }
        .onFocusChanged { fs ->
            val f = fs.isFocused
            if (isFocused != f) {
                isFocused = f
                if (f) bridge.onNavigationTick()
            }
            onFocusChanged?.invoke(f)
        }
        .semantics { role = Role.Button }
        .then(keyMod)
        .clickable(enabled = enabled, interactionSource = interactions, indication = null) {
            bridge.onNavigationTick()
            onClick()
        }
        .focusable(enabled = enabled, interactionSource = interactions)

    Box(modifier = focusMod) {
        CompositionLocalProvider(LocalContentColor provides fgColor) {
            content(isFocused)
        }
    }
}

/** Circular top-bar icon button matching Android TV `TvAction` (34.dp). */
@Composable
fun TvAction(
    label: String,
    icon: ImageVector,
    modifier: Modifier = Modifier,
    containerColor: Color = Color(0x66161C27),
    onLongClick: (() -> Unit)? = null,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    TvFocusSurface(
        onClick = onClick,
        onLongClick = onLongClick,
        enabled = enabled,
        containerColor = containerColor,
        focusedScale = 1.12f,
        modifier = modifier.size(TvLayout.TopActionSize).semantics { contentDescription = label },
        shape = CircleShape,
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.align(Alignment.Center).size(18.dp))
    }
}
