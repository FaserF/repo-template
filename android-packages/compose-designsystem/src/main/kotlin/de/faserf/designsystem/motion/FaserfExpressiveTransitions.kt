// SPDX-License-Identifier: MIT
package de.faserf.designsystem.motion

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier

/** Shared expressive motion constants & transitions for dialogs, lists, pills, and screens. */
object FaserfTransitions {
    const val DEFAULT_DURATION_MS = 240
    const val SHORT_DURATION_MS = 150
    const val SHARED_AXIS_DURATION_MS = 300
    const val SHARED_AXIS_FADE_OUT_MS = 90
    const val STAGGER_STEP_MS = 40
    private const val STAGGER_MAX_STEPS = 8

    fun <T> defaultTween(
        durationMs: Int = DEFAULT_DURATION_MS,
        easing: Easing = LinearOutSlowInEasing,
    ) = tween<T>(durationMillis = durationMs, easing = easing)

    val fadeInStandard: EnterTransition = fadeIn(defaultTween())
    val fadeOutStandard: ExitTransition = fadeOut(defaultTween(SHORT_DURATION_MS))

    val dialogEnter: EnterTransition = fadeInStandard + scaleIn(
        initialScale = 0.92f,
        animationSpec = defaultTween(easing = FastOutSlowInEasing),
    )
    val dialogExit: ExitTransition = fadeOutStandard + scaleOut(
        targetScale = 0.92f,
        animationSpec = defaultTween(SHORT_DURATION_MS),
    )

    val popEnter: EnterTransition = scaleIn(
        animationSpec = spring(Spring.DampingRatioMediumBouncy, Spring.StiffnessMediumLow),
        initialScale = 0f,
    ) + fadeIn(tween(SHORT_DURATION_MS))
    val popExit: ExitTransition = fadeOutStandard + scaleOut(
        animationSpec = defaultTween(SHORT_DURATION_MS),
        targetScale = 0.6f,
    )

    val pillEnter: EnterTransition = fadeInStandard +
        scaleIn(defaultTween(), initialScale = 0.6f) +
        expandHorizontally(defaultTween(), clip = false)
    val pillExit: ExitTransition = fadeOutStandard +
        scaleOut(defaultTween(SHORT_DURATION_MS), targetScale = 0.6f) +
        shrinkHorizontally(defaultTween(SHORT_DURATION_MS), clip = false)

    val headerActionEnter: EnterTransition =
        expandHorizontally(spring(stiffness = Spring.StiffnessMediumLow), clip = false) + popEnter
    val headerActionExit: ExitTransition =
        popExit + shrinkHorizontally(defaultTween(SHORT_DURATION_MS), clip = false)

    val expandTopFadeIn: EnterTransition =
        fadeInStandard + expandVertically(defaultTween(), expandFrom = Alignment.Top)
    val shrinkTopFadeOut: ExitTransition =
        fadeOutStandard + shrinkVertically(defaultTween(SHORT_DURATION_MS), shrinkTowards = Alignment.Top)

    fun <T> listSpring(dampingRatio: Float = 0.82f): SpringSpec<T> =
        spring(stiffness = 400f, dampingRatio = dampingRatio)

    /** Shared Z-axis screen transition for moving deeper ([forward] = true) or back. */
    fun sharedAxisZEnter(forward: Boolean): EnterTransition {
        val fadeInDelay = SHARED_AXIS_DURATION_MS - SHARED_AXIS_FADE_OUT_MS
        return scaleIn(
            animationSpec = tween(SHARED_AXIS_DURATION_MS, easing = FastOutSlowInEasing),
            initialScale = if (forward) 0.82f else 1.08f,
        ) + fadeIn(tween(fadeInDelay, delayMillis = SHARED_AXIS_FADE_OUT_MS, easing = LinearOutSlowInEasing))
    }

    fun sharedAxisZExit(forward: Boolean): ExitTransition = scaleOut(
        animationSpec = tween(SHARED_AXIS_DURATION_MS, easing = FastOutSlowInEasing),
        targetScale = if (forward) 1.08f else 0.82f,
    ) + fadeOut(tween(SHARED_AXIS_FADE_OUT_MS, easing = FastOutLinearInEasing))

    fun chipEnterStaggered(index: Int): EnterTransition {
        val delay = index.coerceIn(0, STAGGER_MAX_STEPS) * STAGGER_STEP_MS
        return fadeIn(tween(DEFAULT_DURATION_MS, delay, LinearOutSlowInEasing)) +
            scaleIn(tween(DEFAULT_DURATION_MS, delay, LinearOutSlowInEasing), initialScale = 0.8f)
    }

    fun fadeCrossfade(): AnimatedContentTransitionScope<*>.() -> ContentTransform = {
        fadeIn(defaultTween()).togetherWith(fadeOut(defaultTween(SHORT_DURATION_MS)))
    }

    fun slideTransitionSpec(
        enterDuration: Int = 200,
        exitDuration: Int = 140,
        offset: (Int) -> Int = { -it / 2 },
    ): AnimatedContentTransitionScope<*>.() -> ContentTransform = {
        (fadeIn(tween(enterDuration)) + slideInVertically(tween(enterDuration)) { offset(it) })
            .togetherWith(fadeOut(tween(exitDuration)) + slideOutVertically(tween(exitDuration)) { -offset(it) })
    }

    val counterTransitionSpec = slideTransitionSpec(enterDuration = 200, exitDuration = 140)
    val compactCounterTransitionSpec = slideTransitionSpec(enterDuration = 150, exitDuration = 100) { -it }
}

/** Tracks active in-place row resizes so sibling lazy-list rows follow without spring lag. */
@Stable
class ListRowResizing {
    internal var count by mutableIntStateOf(0)
    val isActive: Boolean get() = count > 0
}

val LocalListRowResizing = staticCompositionLocalOf<ListRowResizing?> { null }

@Composable
fun ListRowResizes(resizing: Boolean) {
    val holder = LocalListRowResizing.current ?: return
    if (resizing) {
        DisposableEffect(holder) {
            holder.count++
            onDispose { holder.count-- }
        }
    }
}

@Composable
fun Modifier.animatedListItem(itemScope: LazyItemScope): Modifier = with(itemScope) {
    val resizing = LocalListRowResizing.current?.isActive == true
    this@animatedListItem.animateItem(
        fadeInSpec = tween(FaserfTransitions.DEFAULT_DURATION_MS),
        fadeOutSpec = tween(FaserfTransitions.SHORT_DURATION_MS),
        placementSpec = if (resizing) null else FaserfTransitions.listSpring(),
    )
}

@Composable
fun ListRowFold(
    visible: Boolean,
    modifier: Modifier = Modifier,
    enter: EnterTransition = FaserfTransitions.expandTopFadeIn,
    exit: ExitTransition = FaserfTransitions.shrinkTopFadeOut,
    content: @Composable AnimatedVisibilityScope.() -> Unit,
) {
    val state = remember { MutableTransitionState(visible) }
    state.targetState = visible
    ListRowResizes(resizing = !state.isIdle)
    AnimatedVisibility(visibleState = state, modifier = modifier, enter = enter, exit = exit, content = content)
}

/** One-shot spring scale entrance for progress rings, success badges, and status icons. */
@Composable
fun rememberEntranceScale(
    from: Float = 0.85f,
    dampingRatio: Float = Spring.DampingRatioLowBouncy,
    stiffness: Float = Spring.StiffnessMediumLow,
    label: String = "entrance_scale",
): State<Float> {
    var entered by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { entered = true }
    return animateFloatAsState(
        targetValue = if (entered) 1f else from,
        animationSpec = spring(dampingRatio = dampingRatio, stiffness = stiffness),
        label = label,
    )
}
