// SPDX-License-Identifier: MIT
package de.faserf.desktop.shell

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.unit.IntOffset
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import de.faserf.tokens.FaserfMotionMode
import de.faserf.tokens.FaserfQolMotionMath
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** User-selected QoL motion mode for Compose Desktop apps. */
val LocalFaserfDesktopMotionMode = staticCompositionLocalOf { FaserfMotionMode.FULL }

@Composable
fun rememberEffectiveDesktopMotionMode(): FaserfMotionMode =
    FaserfMotionMode.resolveEffective(
        preferred = LocalFaserfDesktopMotionMode.current,
        osReducedMotion = LocalFaserfDesktopReducedMotion.current,
    )

enum class DesktopEdgeBumpDirection(val horizontal: Boolean, val sign: Float) {
    LEFT(true, -1f),
    RIGHT(true, 1f),
    UP(false, -1f),
    DOWN(false, 1f),
}

@Stable
class DesktopRejectShakeState(private val scope: CoroutineScope) {
    val offsetDp = Animatable(0f)

    fun trigger(mode: FaserfMotionMode = FaserfMotionMode.FULL) {
        if (!FaserfMotionMode.allowsFunctionalFeedback(mode)) return
        val pattern = FaserfQolMotionMath.scaledShakeOffsetsDp(mode)
        scope.launch {
            offsetDp.stop()
            for (i in 0 until pattern.lastIndex) {
                offsetDp.animateTo(pattern[i], tween(if (i == 0) 42 else 54))
            }
            offsetDp.animateTo(0f, spring(dampingRatio = mode.shakeDampingRatio(), stiffness = 780f))
        }
    }
}

@Composable
fun rememberDesktopRejectShakeState(): DesktopRejectShakeState {
    val scope = rememberCoroutineScope()
    return remember(scope) { DesktopRejectShakeState(scope) }
}

@Composable
fun Modifier.desktopRejectShake(
    state: DesktopRejectShakeState,
    mode: FaserfMotionMode = rememberEffectiveDesktopMotionMode(),
): Modifier {
    if (!FaserfMotionMode.allowsFunctionalFeedback(mode)) return this
    val density = LocalDensity.current.density
    return graphicsLayer { translationX = state.offsetDp.value * density }
}

@Stable
class DesktopEdgeBumpState(private val scope: CoroutineScope) {
    val xDp = Animatable(0f)
    val yDp = Animatable(0f)

    fun bump(direction: DesktopEdgeBumpDirection, mode: FaserfMotionMode = FaserfMotionMode.FULL) {
        if (!FaserfMotionMode.allowsFunctionalFeedback(mode)) return
        val target = FaserfQolMotionMath.edgeBumpOffsetDp(direction.sign, mode)
        val anim = if (direction.horizontal) xDp else yDp
        scope.launch {
            anim.stop()
            anim.animateTo(target, tween(68))
            anim.animateTo(0f, spring(dampingRatio = 0.56f, stiffness = 620f))
        }
    }
}

@Composable
fun rememberDesktopEdgeBumpState(): DesktopEdgeBumpState {
    val scope = rememberCoroutineScope()
    return remember(scope) { DesktopEdgeBumpState(scope) }
}

@Composable
fun Modifier.desktopEdgeBump(
    state: DesktopEdgeBumpState,
    mode: FaserfMotionMode = rememberEffectiveDesktopMotionMode(),
): Modifier {
    if (!FaserfMotionMode.allowsFunctionalFeedback(mode)) return this
    val density = LocalDensity.current.density
    return graphicsLayer {
        translationX = state.xDp.value * density
        translationY = state.yDp.value * density
    }
}

fun Modifier.desktopEmptyBackspaceDetector(
    isEmpty: () -> Boolean,
    onEmptyBackspace: () -> Unit,
): Modifier = composed {
    val currentIsEmpty by rememberUpdatedState(isEmpty)
    val currentCallback by rememberUpdatedState(onEmptyBackspace)
    var lastFiredAt by remember { mutableLongStateOf(0L) }
    onPreviewKeyEvent { ev ->
        if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
        if (ev.key == Key.Backspace || ev.key == Key.Delete) {
            val now = System.currentTimeMillis()
            if (FaserfQolMotionMath.shouldFireEmptyBackspace(now, lastFiredAt, currentIsEmpty())) {
                lastFiredAt = now
                currentCallback()
            }
        }
        false
    }
}

/** Non-consuming press-scale feedback for Desktop clickable cards and buttons. */
fun Modifier.desktopPressScale(enabled: Boolean = true): Modifier = composed {
    val mode = rememberEffectiveDesktopMotionMode()
    if (!enabled || !FaserfMotionMode.allowsFunctionalFeedback(mode)) return@composed this
    var pressed by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(
        targetValue = if (pressed) mode.pressTargetScale() else 1f,
        animationSpec = if (mode == FaserfMotionMode.FULL) spring(dampingRatio = 0.62f, stiffness = 540f) else tween(120),
        label = "desktop_press_scale",
    )
    graphicsLayer { scaleX = scale; scaleY = scale }
        .pointerInput(Unit) {
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    pressed = event.changes.any { it.pressed }
                }
            }
        }
}

/** Subtle pointer hover elevation/scale lift for Desktop cards. */
fun Modifier.desktopHoverLift(enabled: Boolean = true, hoverScale: Float = 1.018f): Modifier = composed {
    val mode = rememberEffectiveDesktopMotionMode()
    if (!enabled || !FaserfMotionMode.allowsFunctionalFeedback(mode)) return@composed this
    var hovered by remember { mutableStateOf(false) }
    val target = if (mode == FaserfMotionMode.FULL) hoverScale else 1f + (hoverScale - 1f) * 0.5f
    val scale by animateFloatAsState(
        targetValue = if (hovered) target else 1f,
        animationSpec = spring(dampingRatio = 0.78f, stiffness = 460f),
        label = "desktop_hover_lift",
    )
    graphicsLayer { scaleX = scale; scaleY = scale }
        .pointerInput(Unit) {
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    when (event.type) {
                        PointerEventType.Enter -> hovered = true
                        PointerEventType.Exit -> hovered = false
                        else -> Unit
                    }
                }
            }
        }
}

@Composable
fun DesktopRollingNumberText(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    style: TextStyle = LocalTextStyle.current,
    mode: FaserfMotionMode = rememberEffectiveDesktopMotionMode(),
) {
    var previousText by remember { mutableStateOf(text) }
    val prevSnapshot = previousText
    SideEffect { previousText = text }
    if (!FaserfMotionMode.allowsFunctionalFeedback(mode)) {
        Text(text = text, modifier = modifier, color = color, style = style, maxLines = 1)
        return
    }
    Row(modifier = modifier) {
        text.forEachIndexed { idx, ch ->
            val prevCh = prevSnapshot.getOrNull(prevSnapshot.length - (text.length - idx)) ?: ch
            val dir = FaserfQolMotionMath.digitRollDirection(prevCh, ch)
            AnimatedContent(
                targetState = ch,
                transitionSpec = {
                    val spec = if (mode == FaserfMotionMode.FULL) spring<IntOffset>(dampingRatio = 0.70f, stiffness = 560f) else tween<IntOffset>(120)
                    val sign = if (dir >= 0) 1 else -1
                    (slideInVertically(spec) { h -> sign * h } + fadeIn(tween(110))) togetherWith
                        (slideOutVertically(spec) { h -> -sign * h } + fadeOut(tween(85)))
                },
                label = "desktop_rolling_digit_$idx",
            ) { digit ->
                Text(text = digit.toString(), color = color, style = style, maxLines = 1)
            }
        }
    }
}

@Composable
fun DesktopConfirmIcon(
    confirmed: Boolean,
    defaultIcon: ImageVector,
    confirmedIcon: ImageVector,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    defaultTint: Color = Color.Unspecified,
    confirmedTint: Color = Color(0xFF34D399),
    size: Dp = 18.dp,
    mode: FaserfMotionMode = rememberEffectiveDesktopMotionMode(),
) {
    val tint by animateColorAsState(
        targetValue = if (confirmed) confirmedTint else defaultTint,
        animationSpec = if (mode == FaserfMotionMode.REDUCED) snap() else tween(140),
        label = "desktop_confirm_tint",
    )
    AnimatedContent(
        targetState = confirmed,
        transitionSpec = {
            if (!FaserfMotionMode.allowsFunctionalFeedback(mode)) {
                fadeIn(snap()) togetherWith fadeOut(snap())
            } else {
                (scaleIn(spring(dampingRatio = 0.52f, stiffness = 540f), initialScale = 0.6f) + fadeIn(tween(100))) togetherWith
                    (scaleOut(tween(80), targetScale = 0.7f) + fadeOut(tween(80)))
            }
        },
        modifier = modifier,
        label = "desktop_confirm_icon",
    ) { isConfirmed ->
        Icon(
            imageVector = if (isConfirmed) confirmedIcon else defaultIcon,
            contentDescription = contentDescription,
            tint = tint,
            modifier = Modifier.size(size),
        )
    }
}

@Composable
fun DesktopAnimatedClearButton(
    visible: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    contentDescription: String = "Clear",
    tint: Color = Color.Unspecified,
    iconSize: Dp = 16.dp,
    mode: FaserfMotionMode = rememberEffectiveDesktopMotionMode(),
) {
    val functional = FaserfMotionMode.allowsFunctionalFeedback(mode)
    AnimatedVisibility(
        visible = visible,
        enter = if (!functional) fadeIn(snap()) else scaleIn(spring(0.60f, 620f), 0.5f) + fadeIn(tween(100)),
        exit = if (!functional) fadeOut(snap()) else scaleOut(tween(90), 0.5f) + fadeOut(tween(90)),
        modifier = modifier,
    ) {
        IconButton(onClick = onClick) {
            Icon(
                imageVector = Icons.Rounded.Close,
                contentDescription = contentDescription,
                tint = tint,
                modifier = Modifier.size(iconSize),
            )
        }
    }
}
