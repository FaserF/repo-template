// SPDX-License-Identifier: MIT
package de.faserf.designsystem.motion

import android.view.KeyEvent
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputConnectionWrapper
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.PlatformTextInputMethodRequest
import androidx.compose.ui.unit.dp
import de.faserf.tokens.FaserfMotionMode
import de.faserf.tokens.FaserfQolMotionMath
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

enum class EdgeBumpDirection(val horizontal: Boolean, val sign: Float) {
    LEFT(horizontal = true, sign = -1f),
    RIGHT(horizontal = true, sign = 1f),
    UP(horizontal = false, sign = -1f),
    DOWN(horizontal = false, sign = 1f),
}

/** Controller for a damped horizontal reject-shake (empty delete, invalid submit, locked vault). */
@Stable
class RejectShakeState(private val scope: CoroutineScope) {
    val offsetDp = Animatable(0f)

    fun trigger(mode: FaserfMotionMode = FaserfMotionMode.FULL) {
        if (!FaserfMotionMode.allowsFunctionalFeedback(mode)) return
        val pattern = FaserfQolMotionMath.scaledShakeOffsetsDp(mode)
        val damping = mode.shakeDampingRatio()
        scope.launch {
            offsetDp.stop()
            for (i in 0 until pattern.lastIndex) {
                offsetDp.animateTo(
                    targetValue = pattern[i],
                    animationSpec = tween(durationMillis = if (i == 0) 42 else 54),
                )
            }
            offsetDp.animateTo(
                targetValue = 0f,
                animationSpec = spring(dampingRatio = damping, stiffness = 780f),
            )
        }
    }
}

@Composable
fun rememberRejectShakeState(): RejectShakeState {
    val scope = rememberCoroutineScope()
    return remember(scope) { RejectShakeState(scope) }
}

/** Applies horizontal reject-shake via `graphicsLayer` (zero layout passes). */
@Composable
fun Modifier.rejectShake(
    state: RejectShakeState,
    mode: FaserfMotionMode = rememberEffectiveMotionMode(),
): Modifier {
    if (!FaserfMotionMode.allowsFunctionalFeedback(mode)) return this
    val density = LocalDensity.current.density
    return graphicsLayer {
        translationX = state.offsetDp.value * density
    }
}

/** Controller for directional boundary nudge (`±5dp` spring bump). */
@Stable
class EdgeBumpState(private val scope: CoroutineScope) {
    val xDp = Animatable(0f)
    val yDp = Animatable(0f)

    fun bump(direction: EdgeBumpDirection, mode: FaserfMotionMode = FaserfMotionMode.FULL) {
        if (!FaserfMotionMode.allowsFunctionalFeedback(mode)) return
        val target = FaserfQolMotionMath.edgeBumpOffsetDp(direction.sign, mode)
        val anim = if (direction.horizontal) xDp else yDp
        scope.launch {
            anim.stop()
            anim.animateTo(target, animationSpec = tween(durationMillis = 68))
            anim.animateTo(0f, animationSpec = spring(dampingRatio = 0.56f, stiffness = 620f))
        }
    }
}

@Composable
fun rememberEdgeBumpState(): EdgeBumpState {
    val scope = rememberCoroutineScope()
    return remember(scope) { EdgeBumpState(scope) }
}

/** Applies directional edge-bump offset via `graphicsLayer`. */
@Composable
fun Modifier.edgeBump(
    state: EdgeBumpState,
    mode: FaserfMotionMode = rememberEffectiveMotionMode(),
): Modifier {
    if (!FaserfMotionMode.allowsFunctionalFeedback(mode)) return this
    val density = LocalDensity.current.density
    return graphicsLayer {
        translationX = state.xDp.value * density
        translationY = state.yDp.value * density
    }
}

/** Controller for expressive `1f -> peak -> 1f` confirmation pop (copy, save, score increment). */
@Stable
class ConfirmPopState(private val scope: CoroutineScope) {
    val scale = Animatable(1f)

    fun pop(mode: FaserfMotionMode = FaserfMotionMode.FULL) {
        if (!FaserfMotionMode.allowsFunctionalFeedback(mode)) return
        scope.launch {
            scale.stop()
            scale.animateTo(mode.popPeakScale(), animationSpec = tween(durationMillis = 82))
            scale.animateTo(1f, animationSpec = spring(dampingRatio = 0.50f, stiffness = 560f))
        }
    }
}

@Composable
fun rememberConfirmPopState(): ConfirmPopState {
    val scope = rememberCoroutineScope()
    return remember(scope) { ConfirmPopState(scope) }
}

@Composable
fun Modifier.confirmPop(
    state: ConfirmPopState,
    mode: FaserfMotionMode = rememberEffectiveMotionMode(),
): Modifier {
    if (!FaserfMotionMode.allowsFunctionalFeedback(mode)) return this
    return graphicsLayer {
        val s = state.scale.value
        scaleX = s
        scaleY = s
    }
}

/**
 * Hardware/TV key detector for Backspace/Delete pressed while an input is already empty.
 * Debounced by [FaserfQolMotionMath.EMPTY_BACKSPACE_DEBOUNCE_MS].
 */
fun Modifier.emptyBackspaceKeyDetector(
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

/**
 * Wraps a Compose text input subtree so soft-keyboard (Gboard/IME) Backspace on an empty field
 * AND hardware/TV Backspace/Delete both trigger [onEmptyBackspace] without swallowing normal input.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun EmptyBackspaceImeInterceptor(
    isEmpty: () -> Boolean,
    onEmptyBackspace: () -> Unit,
    content: @Composable () -> Unit,
) {
    val currentIsEmpty by rememberUpdatedState(isEmpty)
    val currentCallback by rememberUpdatedState(onEmptyBackspace)
    var lastFiredAt by remember { mutableLongStateOf(0L) }

    fun maybeFire() {
        val now = System.currentTimeMillis()
        if (FaserfQolMotionMath.shouldFireEmptyBackspace(now, lastFiredAt, currentIsEmpty())) {
            lastFiredAt = now
            currentCallback()
        }
    }

    InterceptPlatformTextInput(
        interceptor = { request, nextHandler ->
            val wrapped = PlatformTextInputMethodRequest { outAttrs: EditorInfo ->
                val base = request.createInputConnection(outAttrs)
                object : InputConnectionWrapper(base, false) {
                    override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
                        if (beforeLength > 0 && currentIsEmpty()) maybeFire()
                        return super.deleteSurroundingText(beforeLength, afterLength)
                    }

                    override fun deleteSurroundingTextInCodePoints(beforeLength: Int, afterLength: Int): Boolean {
                        if (beforeLength > 0 && currentIsEmpty()) maybeFire()
                        return super.deleteSurroundingTextInCodePoints(beforeLength, afterLength)
                    }

                    override fun sendKeyEvent(event: KeyEvent): Boolean {
                        if (event.action == KeyEvent.ACTION_DOWN &&
                            (event.keyCode == KeyEvent.KEYCODE_DEL || event.keyCode == KeyEvent.KEYCODE_FORWARD_DEL) &&
                            currentIsEmpty()
                        ) {
                            maybeFire()
                        }
                        return super.sendKeyEvent(event)
                    }
                } as InputConnection
            }
            nextHandler.startInputMethod(wrapped)
        },
        content = content,
    )
}

/**
 * Non-consuming expressive press-scale feedback obeying [LocalFaserfMotionMode] and OS Reduced Motion.
 * Safe to stack with `clickable` / `combinedClickable` without stealing pointer events.
 */
fun Modifier.expressivePressScale(
    enabled: Boolean = true,
    pressedScale: Float? = null,
    modeOverride: FaserfMotionMode? = null,
): Modifier = composed {
    val mode = modeOverride ?: rememberEffectiveMotionMode()
    if (!enabled || !FaserfMotionMode.allowsFunctionalFeedback(mode)) return@composed this
    val target = pressedScale ?: mode.pressTargetScale()
    var pressed by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(
        targetValue = if (pressed) target else 1f,
        animationSpec = when (mode) {
            FaserfMotionMode.FULL -> spring(dampingRatio = 0.62f, stiffness = 540f)
            FaserfMotionMode.SUBTLE -> FaserfMotion.fastTween()
            FaserfMotionMode.REDUCED -> snap()
        },
        label = "expressive_press_scale",
    )
    graphicsLayer {
        scaleX = scale
        scaleY = scale
    }.pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                pressed = event.changes.any { it.pressed }
            }
        }
    }
}

/** One-shot capped staggered card entrance; no-op when ambient motion is disabled. */
fun Modifier.staggeredEntrance(
    index: Int,
    allowAmbient: Boolean,
    offsetDp: Float = 14f,
): Modifier = composed {
    val mode = rememberEffectiveMotionMode()
    if (!allowAmbient || mode != FaserfMotionMode.FULL) return@composed this
    val density = LocalDensity.current.density
    val progress = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        val waitMs = FaserfQolMotionMath.staggerDelayMs(index, mode)
        if (waitMs > 0L) delay(waitMs)
        progress.animateTo(1f, animationSpec = spring(dampingRatio = 0.78f, stiffness = 420f))
    }
    graphicsLayer {
        val p = progress.value
        alpha = p
        translationY = (1f - p) * offsetDp * density
    }
}
